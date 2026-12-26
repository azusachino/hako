package com.azusachino.hako.add

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.CandidateFacts
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.problem
import java.time.Instant
import java.util.UUID

/** One tracker the owner picked a candidate on; the search's title travels with it for the row. */
data class Pick(val tracker: TrackerId, val remoteId: String, val title: String)

/** What one search answered, in the screen's terms: candidates, or why there are none. */
sealed interface SearchOutcome {
  data class Found(val candidates: List<Candidate>) : SearchOutcome

  data class Failed(val message: String) : SearchOutcome
}

/**
 * AC-59 to AC-61's domain half: the searches, the query a counterpart side gets, the facts a pick
 * hydrates, and the one write that creates the item and its links — plus *Create local item*'s. It
 * holds no state of its own — the presenter keeps the screen's state and this class answers each
 * step from a tracker call or the [HakoRepository].
 *
 * The item is written through [HakoRepository.addItem], which is the same Room transaction and the
 * same `:core` `SyncEngine` a log goes through; there is no second write path (ADR 0002).
 */
class ItemSetup(
  private val trackers: Map<TrackerId, Tracker>,
  private val tokenStore: TokenStore,
  private val repository: HakoRepository,
  private val newId: () -> String = { UUID.randomUUID().toString() },
  private val clock: () -> Instant = Instant::now,
) {
  /**
   * AC-8: the trackers a kind may be linked to, in the order the catalog names them, so a
   * disallowed tracker is never offered — `Kind.trackers` is intent's table, not a copy of it.
   */
  fun sourcesOf(kind: Kind): List<TrackerId> = TrackerId.entries.filter { kind.allows(it) }

  /** AC-59 and AC-60: one tracker's candidates for a query. */
  suspend fun search(kind: Kind, tracker: TrackerId, query: String): SearchOutcome {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return SearchOutcome.Failed("Type a name or an ISBN to search for.")
    val client =
      trackers[tracker] ?: return SearchOutcome.Failed("${tracker.label()} is not wired.")
    val token = tokenStore.token(tracker)
    return when (val found = client.search(token.orEmpty(), kind, trimmed)) {
      is TrackerResult.Failed -> SearchOutcome.Failed(found.failure.describe(tracker))
      is TrackerResult.Ok -> SearchOutcome.Found(found.value)
    }
  }

  /**
   * AC-59: what only a picked candidate's detail endpoint knows, read with the token the plugin
   * expects — the blank one for a public-search plugin signed out (`token.orEmpty()`, no
   * short-circuit, so a 0-tracker user's facts and metadata still hydrate). A failed read is not a
   * failure of the pick: the counterpart search then goes by title, which is what the spec asks for
   * when no ISBN is known.
   */
  suspend fun factsOf(tracker: TrackerId, remoteId: String): CandidateFacts {
    val client = trackers[tracker] ?: return CandidateFacts()
    return when (val facts = client.facts(tokenStore.token(tracker).orEmpty(), remoteId)) {
      is TrackerResult.Ok -> facts.value
      is TrackerResult.Failed -> CandidateFacts()
    }
  }

  /**
   * AC-6: the query the other side is searched by. An ISBN wins when the pick knows one (AC-7);
   * otherwise it is the pick's own title, and a Bangumi pick's *original* name, because that is the
   * name AniList and Hardcover hold — a Bangumi candidate's Chinese name is the row, not the key.
   */
  fun queryFor(source: TrackerId, picked: Candidate, facts: CandidateFacts): String =
    facts.isbn?.takeIf { it.isNotBlank() }
      ?: when (source) {
        TrackerId.BANGUMI -> picked.alternateTitle?.takeIf { it.isNotBlank() } ?: picked.title
        TrackerId.ANILIST,
        TrackerId.HARDCOVER -> picked.title
      }

  /**
   * AC-60 and AC-61: the Add & Track sheet's one write — the source pick and every counterpart the
   * owner confirmed, saved in one step through [HakoRepository.addItem], the same Room transaction
   * and `:core` `SyncEngine` a log goes through (ADR 0002). [status] is the sheet's choice:
   * `CURRENT` for *Add to Collection*, `COMPLETED` for *Mark Finished*; `null` keeps the old answer
   * — the first pick's own remote status, read back, else `planning`. AC-61's idempotence: an
   * already-tracked work — any pick's (tracker, remote id) already linked — is updated in place,
   * because the existing item's id is the one this write carries. [isbn] is the pick's facts' ISBN
   * (AC-58), app-owned on the item; Rule 14's guard 4 reads it on a later pull. [coverUrl] and
   * [titles] are the pick's own cover and names (AC-58), the item's display data beside the
   * engine's state — each counterpart's cover lives on its link's confirmed entry, as AC-26 stores
   * it.
   */
  suspend fun create(
    kind: Kind,
    picks: List<Pick>,
    total: Int?,
    status: Status? = null,
    progress: Int? = null,
    isbn: String? = null,
    coverUrl: String? = null,
    titles: Titles? = null,
  ): Item? {
    val confirmed =
      picks
        .filter { kind.allows(it.tracker) }
        .map { pick ->
          pick to entryOf(pick.tracker, pick.remoteId)
        }
    if (confirmed.isEmpty()) return null
    val chosen =
      status ?: confirmed.firstNotNullOfOrNull { (_, entry) -> entry?.status } ?: Status.PLANNING
    val links = confirmed.map { (pick, entry) ->
      Link(tracker = pick.tracker, remoteId = pick.remoteId, confirmed = entry)
    }
    // AC-61: the item an already-tracked pick belongs to is found by its own link, so a repeat
    // add reuses its id and the repository updates it in place instead of inserting again.
    val existing =
      repository.state().items.firstOrNull { item ->
        picks.any { item.link(it.tracker)?.remoteId == it.remoteId }
      }
    return repository.addItem(
      itemId = existing?.id ?: newId(),
      title = confirmed.first().first.title,
      kind = kind,
      status = chosen,
      total = total,
      links = links,
      isbn = isbn,
      coverUrl = coverUrl,
      titles = titles,
      progress = progress,
      now = clock(),
    )
  }

  /**
   * AC-59: *Create local item* — one 0-link item the owner named by hand, written at once (rule 1):
   * it logs offline, stores its own cover, titles and `updatedAt`, and appears in Home, Collection
   * and Stats with zero owed writes. The typed title is the item's localized — display — title
   * (AC-58): it is the one name the owner chose.
   */
  suspend fun createLocal(
    title: String,
    kind: Kind,
    status: Status = Status.PLANNING,
    total: Int? = null,
  ): Item =
    repository.addItem(
      itemId = newId(),
      title = title.trim(),
      kind = kind,
      status = status,
      total = total,
      links = emptyList(),
      titles = Titles(localized = title.trim()),
      now = clock(),
    )

  private suspend fun entryOf(tracker: TrackerId, remoteId: String): RemoteEntry? {
    val client = trackers[tracker] ?: return null
    val token = tokenStore.token(tracker) ?: return null
    return when (val read = client.read(token, remoteId)) {
      is TrackerResult.Ok -> read.value
      is TrackerResult.Failed -> null
    }
  }
}

/** AC-8's "a disallowed tracker cannot be offered" is a type fact, not a UI rule. */
internal fun TrackerId.label(): String =
  when (this) {
    TrackerId.BANGUMI -> "Bangumi"
    TrackerId.ANILIST -> "AniList"
    TrackerId.HARDCOVER -> "Hardcover"
  }

private fun com.azusachino.hako.core.model.TrackerFailure.describe(tracker: TrackerId): String =
  when (this) {
    com.azusachino.hako.core.model.TrackerFailure.Transient ->
      "${tracker.label()} could not be reached."
    is com.azusachino.hako.core.model.TrackerFailure.BadAnswer -> "${tracker.label()} ${problem()}."
    is com.azusachino.hako.core.model.TrackerFailure.RateLimited ->
      "${tracker.label()} asked to wait; try again shortly."
    com.azusachino.hako.core.model.TrackerFailure.Unauthorized ->
      "${tracker.label()} rejected the stored token; sign in again."
    is com.azusachino.hako.core.model.TrackerFailure.Rejected ->
      "${tracker.label()} refused the search: $reason"
  }
