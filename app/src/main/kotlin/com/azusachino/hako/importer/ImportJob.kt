package com.azusachino.hako.importer

import com.azusachino.hako.accounts.label
import com.azusachino.hako.add.bestMatch
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.problem
import com.azusachino.hako.trackers.BangumiKinds
import com.azusachino.hako.trackers.Collected
import java.time.Instant
import java.util.UUID
import kotlin.time.Duration
import kotlinx.coroutines.delay

/**
 * AC-19: the one read Bangumi's collection needs beyond [Tracker] — each entry's two names and its
 * wiki type — plus the subject `platform` the manga-or-book rule reads. It is an interface here so
 * the job can be tested without a network; `BangumiTracker` is the adapter. AniList's collection
 * needs none of this: [Tracker.collection] already carries each entry's names, so an AniList run
 * reads it through the tracker map the pull uses.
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
  /** The one counterpart candidate offered for confirmation; `null` for a book or no match. */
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
 * AC-19 to AC-21's domain half. One run reads one tracker's collection — the one the caller names,
 * which is the tracker whose sign-in offered it (AC-50) or whose row ran it (AC-51) — turns each
 * entry into an item through [HakoRepository.importItem] (that is the one write path, and the merge
 * rules stay in `:core`, ADR 0002), and offers one counterpart per anime or manga from the other
 * tracker of the pair: AniList for a Bangumi run, Bangumi for an AniList run.
 *
 * Two properties the brief names directly:
 * - **No duplicates and no overwriting (AC-21).** An entry whose id on the run's own tracker is
 *   already linked is skipped, so a second run adds nothing; an item the owner advanced locally is
 *   never touched, because a skipped entry is never written at all.
 * - **Rate-limit aware.** Every read goes through [retrying], which waits out a 429's `Retry-After`
 *   and continues instead of failing the run (rule 10's 429 handling, applied to reads).
 */
class ImportJob(
  private val bangumi: ImportSource,
  private val trackers: Map<TrackerId, Tracker>,
  private val tokens: TokenStore,
  private val repository: HakoRepository,
  private val sleep: suspend (Duration) -> Unit = { delay(it) },
  private val newId: () -> String = { UUID.randomUUID().toString() },
  private val clock: () -> Instant = Instant::now,
) {
  /**
   * AC-50: whether a run on [source] can start — the tracker whose collection it reads is still
   * signed in. The offer's answer is recorded only when this is true, so a sign-out between the
   * question and the answer leaves the question coming back rather than an import that never ran.
   */
  fun ready(source: TrackerId): Boolean =
    ImportEntry.importsCollection(source) && tokens.token(source) != null

  /**
   * One import of [source]'s collection. [onProgress] is called before each entry is read, so a
   * screen can show how much of a large collection is left; the count is the collection's own size,
   * not the work remaining.
   */
  suspend fun run(
    source: TrackerId = TrackerId.BANGUMI,
    onProgress: suspend (done: Int, total: Int) -> Unit = { _, _ -> },
  ): ImportResult {
    val name = source.label()
    if (!ImportEntry.importsCollection(source)) {
      return ImportResult(message = "$name has no collection to import.")
    }
    val token =
      tokens.token(source) ?: return ImportResult(message = "Sign in to $name before importing.")
    val entries =
      when (val read = collectionOf(source, token)) {
        is Read.Failed -> return ImportResult(message = read.failure.describe(name))
        is Read.Ok -> read.entries
      }
    val known =
      repository.state().items.flatMap { item ->
        item.links.filter { it.tracker == source }.map { it.remoteId }
      }
    val created = mutableListOf<ImportedItem>()
    var skipped = 0
    entries.forEachIndexed { index, entry ->
      onProgress(index, entries.size)
      // AC-21: an entry already linked on the run's own tracker adds nothing.
      if (entry.entry.remoteId in known) {
        skipped++
        return@forEachIndexed
      }
      // A book-wiki entry whose platform could not be read is not guessed at (AC-19).
      val kind =
        kindOf(token, entry)
          ?: run {
            skipped++
            return@forEachIndexed
          }
      val item =
        repository.importItem(
          itemId = newId(),
          title = entry.title,
          kind = kind,
          status = entry.entry.status,
          progress = progressOf(kind, entry.entry),
          total = null,
          links =
            listOf(
              Link(
                tracker = source,
                remoteId = entry.entry.remoteId,
                confirmed = entry.entry,
              ),
            ),
          now = clock(),
        )
      val suggestion = suggest(entry, kind)
      created +=
        ImportedItem(
          itemId = item.id,
          title = entry.title,
          kind = kind,
          suggestion = suggestion?.candidate,
          matched = suggestion?.matched == true,
        )
    }
    onProgress(entries.size, entries.size)
    return ImportResult(
      created = created,
      message =
        when {
          entries.isEmpty() -> "$name has no collection to import."
          created.isEmpty() && skipped > 0 -> "Everything in $name is already in hako."
          created.isEmpty() -> "$name has no collection to import."
          else -> null
        },
    )
  }

  /**
   * AC-50: the size of that tracker's own collection, which is the N in the first sign-in's *Bring
   * in your N titles from <tracker>?*
   *
   * It is read the way [run] reads it — Bangumi's anime and book wiki together, AniList's anime and
   * manga lists — so the offer's number is what accepting it would bring in. `null` when the
   * tracker has no stored token or the read failed: an offer with no number behind it is worse than
   * no offer, and nothing is recorded, so the next sign-in can offer it properly.
   */
  suspend fun count(tracker: TrackerId): Int? {
    if (!ImportEntry.importsCollection(tracker)) return null
    return when (val read = collectionOf(tracker, tokens.token(tracker) ?: return null)) {
      is Read.Failed -> null
      is Read.Ok -> read.entries.size
    }
  }

  /**
   * AC-19, AC-50: one tracker's collection, read the way that tracker keeps it. Bangumi's anime and
   * book wiki come whole from [ImportSource.collected], and a book-wiki entry's kind waits on its
   * own subject, so nothing here reads a platform; AniList's two lists come from
   * [Tracker.collection], the read the pull already makes, and the list an entry came from is its
   * kind.
   */
  private suspend fun collectionOf(source: TrackerId, token: String): Read =
    when (source) {
      TrackerId.BANGUMI ->
        when (val read = retrying { bangumi.collected(token) }) {
          is TrackerResult.Failed -> Read.Failed(read.failure)
          is TrackerResult.Ok -> Read.Ok(read.value.map { it.asEntry() })
        }
      TrackerId.ANILIST -> {
        val aniList = trackers[TrackerId.ANILIST]
        if (aniList == null) {
          Read.Failed(TrackerFailure.Rejected("${source.label()} is not wired"))
        } else {
          val entries = mutableListOf<SourceEntry>()
          var failure: TrackerFailure? = null
          for (kind in COLLECTION_KINDS) {
            when (val read = retrying { aniList.collection(token, kind) }) {
              is TrackerResult.Failed -> {
                failure = read.failure
                break
              }
              is TrackerResult.Ok -> entries += read.value.map { entry -> entry.asEntry(kind) }
            }
          }
          if (failure == null) Read.Ok(entries) else Read.Failed(failure)
        }
      }
      TrackerId.HARDCOVER ->
        Read.Failed(TrackerFailure.Rejected("${source.label()} has no collection to import"))
    }

  /**
   * One collection's read either way: the entries it brought, or the failure that stopped it. A
   * failed read is never partially imported, so a run reads one tracker whole or not at all.
   */
  private sealed interface Read {
    data class Ok(val entries: List<SourceEntry>) : Read

    data class Failed(val failure: TrackerFailure) : Read
  }

  /**
   * One entry a run reads, wherever it came from: the tracker it is linked on, what the collection
   * already knows of its kind, the app's title for the item, and the pick AC-20's suggestion
   * compares against.
   */
  private data class SourceEntry(
    val tracker: TrackerId,
    /** The kind the collection settles on its own: Bangumi's anime type or AniList's list. */
    val kind: Kind?,
    /** AC-19: a Bangumi book-wiki subject whose `platform` is the only way to its kind. */
    val bookWiki: String?,
    val entry: RemoteEntry,
    /** AC-9: the app's title for the item, the name the app shows (AC-5). */
    val title: String,
    /** AC-20: the pick the counterpart is searched from and [bestMatch] compares. */
    val pick: Candidate,
  ) {
    /**
     * AC-20: the name the counterpart is searched by, the same one the add flow searches it by — a
     * Bangumi entry's original name, or the name an AniList entry shows, which is its own title.
     */
    val query: String
      get() =
        when (tracker) {
          TrackerId.BANGUMI -> pick.alternateTitle?.takeIf { it.isNotBlank() } ?: pick.title
          TrackerId.ANILIST,
          TrackerId.HARDCOVER -> pick.title
        }
  }

  /**
   * AC-19: a Bangumi entry. Its title is the Chinese name, falling back to the original one when
   * the wiki has no Chinese name; the counterpart is searched by the original name (AC-20, as slice
   * 8 searches a Bangumi pick). An anime subject's type settles its kind; the book wiki holds manga
   * and novels together, so those ask their subject's platform in [kindOf].
   */
  private fun Collected.asEntry(): SourceEntry {
    val title = nameCn.ifBlank { name.ifBlank { entry.remoteId } }
    val anime = subjectType == ANIME_SUBJECT_TYPE
    return SourceEntry(
      tracker = TrackerId.BANGUMI,
      kind = if (anime) Kind.ANIME else null,
      bookWiki = if (anime) null else entry.remoteId,
      entry = entry,
      title = title,
      pick =
        Candidate(
          remoteId = entry.remoteId,
          title = title,
          alternateTitle = name.takeIf { it.isNotBlank() && it != title },
          coverUrl = entry.coverUrl,
          titles =
            Titles(
              original = name.takeIf { it.isNotBlank() },
              localized = nameCn.takeIf { it.isNotBlank() },
            ),
        ),
    )
  }

  /**
   * AC-19: an AniList entry, whose kind is the list it came from — AniList keeps anime and manga
   * apart and has no book list — and whose title is the one the tracker sent for it, which is the
   * name an AniList pick shows in the add flow (AC-5).
   */
  private fun RemoteEntry.asEntry(kind: Kind): SourceEntry {
    val title = title ?: titles.display(preferLocalized = false) ?: remoteId
    return SourceEntry(
      tracker = TrackerId.ANILIST,
      kind = kind,
      bookWiki = null,
      entry = this,
      title = title,
      pick =
        Candidate(
          remoteId = remoteId,
          title = title,
          alternateTitle = titles.original?.takeIf { it.isNotBlank() && it != title },
          coverUrl = coverUrl,
          titles = titles,
        ),
    )
  }

  /**
   * AC-20 and AC-36: the counterpart answer the import offers — the best match when there is one,
   * so a matched row starts ticked, otherwise the first candidate, offered but unselected. `null`
   * when the counterpart matched nothing at all, or when nothing can be asked: a book is never
   * offered one (only AniList holds books, and it keeps none), and a counterpart that is signed out
   * has no token to search with.
   */
  private data class Suggestion(val candidate: Candidate, val matched: Boolean)

  /**
   * AC-20: the one counterpart candidate the owner may confirm. The search is the counterpart
   * tracker's own, and a rate-limited one waits and continues; AC-36: [bestMatch] chooses among the
   * answers, with the entry itself as the pick, so the import and the add flow pre-select by the
   * same rule. Nothing here links: the link is created only by [confirm].
   */
  private suspend fun suggest(entry: SourceEntry, kind: Kind): Suggestion? {
    if (kind == Kind.BOOK) return null
    val counterpart = ImportEntry.counterpart(entry.tracker) ?: return null
    val client = trackers[counterpart] ?: return null
    val token = tokens.token(counterpart) ?: return null
    val query = entry.query
    if (query.isBlank()) return null
    return when (val found = retrying { client.search(token, kind, query) }) {
      is TrackerResult.Failed -> null
      is TrackerResult.Ok -> {
        val best = bestMatch(entry.pick, found.value, kind)
        val offered = best ?: found.value.firstOrNull() ?: return null
        Suggestion(offered, matched = best != null)
      }
    }
  }

  /**
   * AC-20: the owner's confirmed picks, and only those. Each becomes one link on [counterpart] —
   * AniList for a Bangumi run, Bangumi for an AniList run — confirmed from the entry that tracker
   * reports (rule 9), so a confirmed import owes it no write.
   */
  suspend fun confirm(
    picked: List<Pair<String, Candidate>>,
    counterpart: TrackerId = TrackerId.ANILIST,
  ): Int {
    val client = trackers[counterpart] ?: return 0
    val token = tokens.token(counterpart) ?: return 0
    var linked = 0
    for ((itemId, candidate) in picked) {
      val confirmed =
        when (val read = retrying { client.read(token, candidate.remoteId) }) {
          is TrackerResult.Failed -> null
          is TrackerResult.Ok -> read.value
        }
      repository.addLink(
        itemId = itemId,
        link =
          Link(
            tracker = counterpart,
            remoteId = candidate.remoteId,
            confirmed = confirmed,
          ),
      )
      linked++
    }
    return linked
  }

  /**
   * AC-19's kind: what the collection settled on its own, or — for a Bangumi book-wiki subject —
   * the platform its subject reports, which is the only thing that tells a manga from a novel.
   */
  private suspend fun kindOf(token: String, entry: SourceEntry): Kind? =
    entry.kind
      ?: entry.bookWiki?.let { subject ->
        when (val platform = retrying { bangumi.platform(token, subject) }) {
          is TrackerResult.Failed -> null
          is TrackerResult.Ok -> BangumiKinds.kindOf(platform.value)
        }
      }

  /**
   * AC-19's progress, in the kind's own unit. Bangumi's `ep_status` is an anime's episodes and a
   * manga's chapters (the API documents `eps` for a book subject as 话数), which are the local units;
   * a book's local unit is pages and Bangumi has no page count for it, so a book starts at zero
   * rather than at a chapter count dressed as pages. AniList's list entry carries its count in the
   * same `progress` field for both of the kinds it keeps.
   */
  private fun progressOf(kind: Kind, entry: RemoteEntry): Int =
    when (kind) {
      Kind.ANIME,
      Kind.MANGA -> entry.progress ?: 0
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

    /** AC-50: the kinds AniList keeps a collection for; it has no book list. */
    val COLLECTION_KINDS: List<Kind> = listOf(Kind.ANIME, Kind.MANGA)
  }
}

private fun TrackerFailure.describe(tracker: String): String =
  when (this) {
    TrackerFailure.Transient -> "$tracker could not be reached."
    is TrackerFailure.BadAnswer -> "$tracker ${problem()}."
    is TrackerFailure.RateLimited -> "$tracker asked to wait; try the import again shortly."
    TrackerFailure.Unauthorized -> "$tracker rejected the stored token; sign in again."
    is TrackerFailure.Rejected -> "$tracker refused the read: $reason"
  }
