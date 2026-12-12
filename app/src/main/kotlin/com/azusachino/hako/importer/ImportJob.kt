package com.azusachino.hako.importer

import com.azusachino.hako.add.bestMatch
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.trackers.BangumiKinds
import com.azusachino.hako.trackers.Collected
import java.time.Instant
import java.util.UUID
import kotlin.time.Duration
import kotlinx.coroutines.delay

/**
 * AC-19: the one read the import needs beyond [Tracker] — Bangumi's collection with each entry's
 * two names and wiki type — plus the subject `platform` the manga-or-book rule reads. It is an
 * interface here so the job can be tested without a network; `BangumiTracker` is the adapter.
 */
interface ImportSource {
  suspend fun collected(token: String): TrackerResult<List<Collected>>

  suspend fun platform(token: String, remoteId: String): TrackerResult<String>
}

/** One item the import created: the entry it came from, its kind, and AC-20's suggestion. */
data class ImportedItem(
  val itemId: String,
  val title: String,
  val kind: Kind,
  /** The one AniList candidate offered for confirmation; `null` for a book or no match. */
  val suggestion: Candidate?,
  /**
   * AC-36: whether [suggestion] is the best match, which is what makes the row start ticked. An
   * unmatched row is offered unselected, so the owner can still tick it deliberately.
   */
  val matched: Boolean = false,
)

/** What one run did; [message] explains an early stop in the owner's words. */
data class ImportResult(val created: List<ImportedItem> = emptyList(), val message: String? = null)

/**
 * AC-19 to AC-21's domain half. One run reads Bangumi's anime and book-wiki collections, turns each
 * entry into an item through [HakoRepository.importItem] — that is the one write path, and the
 * merge rules stay in `:core` (ADR 0002) — and offers one AniList counterpart per anime or manga.
 *
 * Two properties the brief names directly:
 * - **No duplicates and no overwriting (AC-21).** An entry whose Bangumi id is already linked is
 *   skipped, so a second run adds nothing; an item the owner advanced locally is never touched,
 *   because a skipped entry is never written at all.
 * - **Rate-limit aware.** Every read goes through [retrying], which waits out a 429's `Retry-After`
 *   and continues instead of failing the run (rule 10's 429 handling, applied to reads).
 */
class ImportJob(
  private val source: ImportSource,
  private val trackers: Map<TrackerId, Tracker>,
  private val tokens: TokenStore,
  private val repository: HakoRepository,
  private val sleep: suspend (Duration) -> Unit = { delay(it) },
  private val newId: () -> String = { UUID.randomUUID().toString() },
  private val clock: () -> Instant = Instant::now,
) {
  /**
   * One import. [onProgress] is called before each entry is read, so a screen can show how much of
   * a large collection is left; the count is the collection's own size, not the work remaining.
   */
  suspend fun run(
    onProgress: suspend (done: Int, total: Int) -> Unit = { _, _ -> },
  ): ImportResult {
    val token =
      tokens.token(TrackerId.BANGUMI)
        ?: return ImportResult(message = "Sign in to Bangumi before importing.")
    val collected =
      when (val read = retrying { source.collected(token) }) {
        is TrackerResult.Failed -> return ImportResult(message = read.failure.describe("Bangumi"))
        is TrackerResult.Ok -> read.value
      }
    val known =
      repository.state().items.flatMap { item ->
        item.links.filter { it.tracker == TrackerId.BANGUMI }.map { it.remoteId }
      }
    val created = mutableListOf<ImportedItem>()
    var skipped = 0
    collected.forEachIndexed { index, entry ->
      onProgress(index, collected.size)
      if (entry.entry.remoteId in known) {
        skipped++
        return@forEachIndexed
      }
      val kind =
        kindOf(token, entry)
          ?: run {
            // A book-wiki entry whose platform could not be read is not guessed at (AC-19).
            skipped++
            return@forEachIndexed
          }
      val item =
        repository.importItem(
          itemId = newId(),
          title = titleOf(entry),
          kind = kind,
          status = entry.entry.status,
          progress = progressOf(kind, entry),
          total = null,
          links =
            listOf(
              Link(
                tracker = TrackerId.BANGUMI,
                remoteId = entry.entry.remoteId,
                confirmed = entry.entry,
              ),
            ),
          now = clock(),
        )
      val suggestion = if (kind == Kind.BOOK) null else suggest(token, kind, entry)
      created +=
        ImportedItem(
          itemId = item.id,
          title = titleOf(entry),
          kind = kind,
          suggestion = suggestion?.candidate,
          matched = suggestion?.matched == true,
        )
    }
    onProgress(collected.size, collected.size)
    return ImportResult(
      created = created,
      message =
        when {
          collected.isEmpty() -> "Bangumi has no collection to import."
          created.isEmpty() && skipped > 0 -> "Everything in Bangumi is already in hako."
          created.isEmpty() -> "Bangumi has no collection to import."
          else -> null
        },
    )
  }

  /**
   * AC-50: the size of that tracker's own collection, which is the N in the first sign-in's *Bring
   * in your N titles from <tracker>?*
   *
   * It is read the way [run] would read it — Bangumi's anime and book wiki together, AniList's
   * anime and manga lists — so the offer's number is what accepting it would bring in. `null` when
   * the tracker has no stored token or the read failed: an offer with no number behind it is worse
   * than no offer, and nothing is recorded, so the next sign-in can offer it properly.
   */
  suspend fun count(tracker: TrackerId): Int? {
    if (!ImportEntry.offersAfterSignIn(tracker)) return null
    val token = tokens.token(tracker) ?: return null
    return when (tracker) {
      TrackerId.BANGUMI ->
        when (val read = retrying { source.collected(token) }) {
          is TrackerResult.Failed -> null
          is TrackerResult.Ok -> read.value.size
        }
      TrackerId.ANILIST -> {
        val aniList = trackers[TrackerId.ANILIST] ?: return null
        var total = 0
        for (kind in COLLECTION_KINDS) {
          when (val read = retrying { aniList.collection(token, kind) }) {
            is TrackerResult.Failed -> return null
            is TrackerResult.Ok -> total += read.value.size
          }
        }
        total
      }
      TrackerId.HARDCOVER -> null
    }
  }

  /**
   * AC-20 and AC-36: the AniList answer the import offers — the best match when there is one, so a
   * matched row starts ticked, otherwise the first candidate, offered but unselected. `null` when
   * AniList matched nothing at all.
   */
  private data class Suggestion(val candidate: Candidate, val matched: Boolean)

  /**
   * AC-20: the one AniList candidate the owner may confirm. The query is the entry's *original*
   * name, as slice 8 searches a Bangumi pick (AC-6); a rate-limited search waits and continues.
   * AC-36: [bestMatch] chooses among the answers, with the entry itself as the pick, so the import
   * and the add flow pre-select by the same rule. Nothing here links: the link is created only by
   * [confirm].
   */
  private suspend fun suggest(token: String, kind: Kind, entry: Collected): Suggestion? {
    val aniList = trackers[TrackerId.ANILIST] ?: return null
    val aniListToken = tokens.token(TrackerId.ANILIST) ?: return null
    val query = entry.searchName
    if (query.isBlank()) return null
    return when (val found = retrying { aniList.search(aniListToken, kind, query) }) {
      is TrackerResult.Failed -> null
      is TrackerResult.Ok -> {
        val best = bestMatch(pickOf(entry), found.value, kind)
        val offered = best ?: found.value.firstOrNull() ?: return null
        Suggestion(offered, matched = best != null)
      }
    }
  }

  /**
   * The entry as the pick AC-36 compares against: its own names both ways, which is what a picked
   * Bangumi candidate carries (AC-26).
   */
  private fun pickOf(entry: Collected): Candidate =
    Candidate(
      remoteId = entry.entry.remoteId,
      title = titleOf(entry),
      alternateTitle = entry.name.takeIf { it.isNotBlank() },
      titles =
        Titles(
          original = entry.name.takeIf { it.isNotBlank() },
          localized = entry.nameCn.takeIf { it.isNotBlank() },
        ),
    )

  /**
   * AC-20: the owner's confirmed picks, and only those. Each becomes one AniList link, confirmed
   * from the entry AniList reports (rule 9), so a confirmed import owes AniList no write.
   */
  suspend fun confirm(picked: List<Pair<String, Candidate>>): Int {
    val aniList = trackers[TrackerId.ANILIST] ?: return 0
    val aniListToken = tokens.token(TrackerId.ANILIST) ?: return 0
    var linked = 0
    for ((itemId, candidate) in picked) {
      val confirmed =
        when (val read = retrying { aniList.read(aniListToken, candidate.remoteId) }) {
          is TrackerResult.Failed -> null
          is TrackerResult.Ok -> read.value
        }
      repository.addLink(
        itemId = itemId,
        link =
          Link(
            tracker = TrackerId.ANILIST,
            remoteId = candidate.remoteId,
            confirmed = confirmed,
          ),
      )
      linked++
    }
    return linked
  }

  /**
   * AC-19's kind: an anime entry is an anime; a book-wiki entry asks its subject for its platform.
   */
  private suspend fun kindOf(token: String, entry: Collected): Kind? =
    if (entry.subjectType == ANIME_SUBJECT_TYPE) {
      Kind.ANIME
    } else {
      when (val platform = retrying { source.platform(token, entry.entry.remoteId) }) {
        is TrackerResult.Failed -> null
        is TrackerResult.Ok -> BangumiKinds.kindOf(platform.value)
      }
    }

  /**
   * AC-19's title: the Chinese name, which is the name the app shows (AC-5), falling back to the
   * original one when the wiki has no Chinese name.
   */
  private fun titleOf(entry: Collected): String =
    entry.nameCn.ifBlank { entry.name.ifBlank { entry.entry.remoteId } }

  /**
   * AC-19's progress, in the kind's own unit. Bangumi's `ep_status` is an anime's episodes and a
   * manga's chapters (the API documents `eps` for a book subject as 话数), which are the local units;
   * a book's local unit is pages and Bangumi has no page count for it, so a book starts at zero
   * rather than at a chapter count dressed as pages.
   */
  private fun progressOf(kind: Kind, entry: Collected): Int =
    when (kind) {
      Kind.ANIME,
      Kind.MANGA -> entry.entry.progress ?: 0
      Kind.BOOK -> 0
    }

  /** Rule 10's 429 applied to a read: wait what the tracker asked for, then ask again. */
  private suspend fun <T> retrying(block: suspend () -> TrackerResult<T>): TrackerResult<T> {
    var attempts = 0
    while (true) {
      when (val result = block()) {
        is TrackerResult.Ok -> return result
        is TrackerResult.Failed -> {
          val failure = result.failure
          if (failure !is TrackerFailure.RateLimited || attempts >= MAX_RATE_LIMIT_WAITS) {
            return result
          }
          attempts++
          sleep(failure.retryAfter)
        }
      }
    }
  }

  private companion object {
    /** `SubjectType`: 2 is anime; the book wiki is 1 and holds manga and novels together. */
    const val ANIME_SUBJECT_TYPE: Int = 2

    /** A tracker that keeps asking to wait is not a wait the owner should sit through. */
    const val MAX_RATE_LIMIT_WAITS: Int = 3

    /** AC-50: the kinds AniList keeps a collection for; its books live nowhere in the import. */
    val COLLECTION_KINDS: List<Kind> = listOf(Kind.ANIME, Kind.MANGA)
  }
}

private fun TrackerFailure.describe(tracker: String): String =
  when (this) {
    TrackerFailure.Transient -> "$tracker could not be reached."
    is TrackerFailure.RateLimited -> "$tracker asked to wait; try the import again shortly."
    TrackerFailure.Unauthorized -> "$tracker rejected the stored token; sign in again."
    is TrackerFailure.Rejected -> "$tracker refused the read: $reason"
  }
