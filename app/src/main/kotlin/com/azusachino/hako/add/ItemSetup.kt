package com.azusachino.hako.add

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.CandidateFacts
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.TokenStore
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
 * AC-5 to AC-8's domain half: the searches, the search the other side gets, and the one write that
 * creates the item and its links. It holds no state of its own — the presenter keeps the screen's
 * state and this class answers each step from a tracker call or the [HakoRepository].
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

  /** AC-6 and AC-7: the one tracker the confirmed pick has on the other side. */
  fun counterpartOf(kind: Kind, source: TrackerId): TrackerId? =
    sourcesOf(kind).firstOrNull { it != source }

  /** AC-5 and AC-7: one tracker's candidates for a query. */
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
   * AC-7: what only a picked candidate's detail endpoint knows. A failed read is not a failure of
   * the pick: the search then goes by title, which is what the spec asks for when no ISBN is known.
   */
  suspend fun factsOf(tracker: TrackerId, remoteId: String): CandidateFacts {
    val client = trackers[tracker] ?: return CandidateFacts()
    val token = tokenStore.token(tracker) ?: return CandidateFacts()
    return when (val facts = client.facts(token, remoteId)) {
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
   * AC-5 to AC-8: the item and every confirmed pick as one write. The status is the first picked
   * tracker's existing remote status, read back, or `planning` when no pick was there yet; each
   * link starts confirmed with that read, so the next pull sees no change to fan out (rule 9).
   * AC-9's title is the first pick's own name.
   */
  suspend fun create(kind: Kind, picks: List<Pick>, total: Int?): Item? {
    val confirmed =
      picks
        .filter { kind.allows(it.tracker) }
        .map { pick ->
          pick to entryOf(pick.tracker, pick.remoteId)
        }
    if (confirmed.isEmpty()) return null
    val status = confirmed.firstNotNullOfOrNull { (_, entry) -> entry?.status } ?: Status.PLANNING
    val links = confirmed.map { (pick, entry) ->
      Link(tracker = pick.tracker, remoteId = pick.remoteId, confirmed = entry)
    }
    return repository.addItem(
      itemId = newId(),
      title = confirmed.first().first.title,
      kind = kind,
      status = status,
      total = total,
      links = links,
      now = clock(),
    )
  }

  private suspend fun entryOf(tracker: TrackerId, remoteId: String): RemoteEntry? {
    val client = trackers[tracker] ?: return null
    val token = tokenStore.token(tracker) ?: return null
    return when (val read = client.read(token, remoteId)) {
      is TrackerResult.Ok -> read.value
      is TrackerResult.Failed -> null
    }
  }

  /** AC-8: one link replaced on an existing item, from a re-search. */
  suspend fun relink(itemId: String, pick: Pick): Item? =
    repository.addLink(
      itemId = itemId,
      link =
        Link(
          tracker = pick.tracker,
          remoteId = pick.remoteId,
          confirmed = entryOf(pick.tracker, pick.remoteId),
        ),
    )

  /** Rule 11: removing a link changes no tracker. */
  suspend fun unlink(itemId: String, tracker: TrackerId): Item? =
    repository.removeLink(itemId, tracker)

  /** AC-8: an anime link's episode offset, clamped at zero. */
  suspend fun offset(itemId: String, tracker: TrackerId, offset: Int): Item? =
    repository.setOffset(itemId, tracker, offset)

  /** The item an AC-8 screen was opened for, or `null` when it is gone. */
  suspend fun item(itemId: String): Item? = repository.state().item(itemId)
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
    is com.azusachino.hako.core.model.TrackerFailure.RateLimited ->
      "${tracker.label()} asked to wait; try again shortly."
    com.azusachino.hako.core.model.TrackerFailure.Unauthorized ->
      "${tracker.label()} rejected the stored token; sign in again."
    is com.azusachino.hako.core.model.TrackerFailure.Rejected ->
      "${tracker.label()} refused the search: $reason"
  }
