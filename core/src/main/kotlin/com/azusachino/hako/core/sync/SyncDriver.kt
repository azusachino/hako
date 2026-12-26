package com.azusachino.hako.core.sync

import com.azusachino.hako.core.mapping.ProgressMapping
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Rule 10's schedule: 30 s, 2 min, 10 min, 1 h, then the failure is visible and the next pull
 * retries it.
 */
private val BACKOFF: List<Duration> = listOf(30.seconds, 2.minutes, 10.minutes, 1.hours)

/**
 * Everything one pull reads from the trackers before any database transaction opens:
 * - [state]: the input state with whatever rule-10 401s were discovered on the way;
 * - [readings]: one [PullReading] per resolved link, from the collection snapshot or, for an absent
 *   non-missing link on a tracker whose collections all completed, its single confirmation read;
 * - [collections]: the succeeded collections per tracker and kind, reused by Rule 14 so one pull
 *   never downloads a collection twice;
 * - [rateLimitedUntil]: any tracker that answered 429 during this fetch, with the instant its
 *   `Retry-After` expires.
 */
data class PullFetch(
  val state: SyncState,
  val readings: List<PullReading>,
  val collections: Map<TrackerId, Map<Kind, List<RemoteEntry>>>,
  val rateLimitedUntil: Map<TrackerId, Instant> = emptyMap(),
  val stopped: Set<TrackerId> = emptySet(),
)

/** A drain's resulting state plus any tracker rate-limit deadlines learned during the run. */
data class DrainResult(
  val state: SyncState,
  val rateLimitedUntil: Map<TrackerId, Instant> = emptyMap(),
  val stopped: Set<TrackerId> = emptySet(),
)

/** The only part of the engine that talks to a tracker: reads before writes, then rules 3 and 4. */
class SyncDriver(private val trackers: Map<TrackerId, Tracker>) {
  /** Rules 3, 4 and 10: drain every owed write that is due. */
  suspend fun drain(
    state: SyncState,
    tokens: Map<TrackerId, String>,
    now: Instant,
    rateLimitedUntil: Map<TrackerId, Instant> = emptyMap(),
    clock: () -> Instant = { now },
  ): SyncState = drainResult(state, tokens, now, rateLimitedUntil, clock = clock).state

  /**
   * Rules 3, 4 and 10: drain every owed write that is due, stopping any tracker on its first
   * [TrackerFailure.RateLimited] answer and returning every rate-limit deadline learned. Rate-limit
   * deadlines are counted from when each 429 answer arrived ([clock]), while transient backoff
   * keeps using the run's [now]. Any tracker in [stopped] stays stopped for the whole run
   * regardless of how long the run takes.
   */
  suspend fun drainResult(
    state: SyncState,
    tokens: Map<TrackerId, String>,
    now: Instant,
    rateLimitedUntil: Map<TrackerId, Instant> = emptyMap(),
    stopped: Set<TrackerId> = emptySet(),
    clock: () -> Instant = { now },
  ): DrainResult {
    var next = state
    val limited = rateLimitedUntil.toMutableMap()
    val stoppedTrackers =
      (stopped + limited.filterValues { it.isAfter(maxOf(now, clock())) }.keys).toMutableSet()
    for (item in state.items) {
      for (pending in item.links) {
        val current = next.item(item.id) ?: break
        val link = current.link(pending.tracker) ?: continue
        val owed = link.owed ?: continue
        if (link.tracker in next.signedOut) continue
        // A rejected write is never retried; only a new log action replaces it.
        if (owed.failure is TrackerFailure.Rejected) continue
        val tracker = trackers[link.tracker] ?: continue
        val token = tokens[link.tracker] ?: continue
        if (link.tracker in stoppedTrackers) {
          val currentNow = maxOf(now, clock())
          val until = limited[link.tracker] ?: currentNow
          next = next.withLink(item.id, link.copy(owed = deferRateLimited(owed, until, currentNow)))
          continue
        }
        if (owed.dueAt?.isAfter(now) == true) continue
        val drained = drainLink(current, link, owed, tracker, token, now, clock)
        next = next.withLink(item.id, drained)
        if (drained.owed?.failure == TrackerFailure.Unauthorized) {
          next = next.copy(signedOut = next.signedOut + link.tracker)
        }
        val rateLimited = drained.owed?.failure as? TrackerFailure.RateLimited
        if (rateLimited != null) {
          stoppedTrackers += link.tracker
          val until =
            drained.owed.dueAt
              ?: maxOf(now, clock()).plusMillis(rateLimited.retryAfter.inWholeMilliseconds)
          limited[link.tracker] = maxOf(limited[link.tracker] ?: until, until)
        }
      }
    }
    return DrainResult(next, limited, stoppedTrackers)
  }

  /** A pull reads each tracker's collections; rule 7's merge is in [SyncEngine.mergePull]. */
  suspend fun pull(
    state: SyncState,
    tokens: Map<TrackerId, String>,
    now: Instant,
    clock: () -> Instant = { now },
  ): SyncState {
    val fetch = readAll(state, tokens, now, clock = clock)
    return SyncEngine.mergePull(fetch.state, fetch.readings, now)
  }

  /**
   * The pull's readings and collection snapshot, with the state carrying whatever rule 10's 401
   * marked on the way. Reads each signed-in tracker's collection at most once per kind so both the
   * merge and Rule 14 share one snapshot; a link absent from the snapshot is read on its own only
   * when every collection that tracker has for its kinds was read completely and the link is not
   * already marked missing (rule 11). The first [TrackerFailure.RateLimited] stops that tracker for
   * the rest of the run while other trackers finish normally, counting its `Retry-After` from when
   * the answer arrived ([clock]). Runs outside any database transaction (the pullstall report of
   * 2026-12-20); what the readings decide is merged later onto commit-time state.
   */
  suspend fun readAll(
    state: SyncState,
    tokens: Map<TrackerId, String>,
    now: Instant,
    rateLimitedUntil: Map<TrackerId, Instant> = emptyMap(),
    clock: () -> Instant = { now },
  ): PullFetch {
    var next = state
    val limited = rateLimitedUntil.toMutableMap()
    val stopped = limited.filterValues { it.isAfter(maxOf(now, clock())) }.keys.toMutableSet()
    val collections = mutableMapOf<TrackerId, Map<Kind, List<RemoteEntry>>>()
    val completeTrackers = mutableSetOf<TrackerId>()

    for (trackerId in TrackerId.entries) {
      if (trackerId in next.signedOut || trackerId in stopped) continue
      val tracker = trackers[trackerId] ?: continue
      val token = tokens[trackerId] ?: continue
      val expectedKinds = Kind.entries.filter { trackerId in it.trackers }
      val perKind = mutableMapOf<Kind, List<RemoteEntry>>()
      var allComplete = true
      for (kind in expectedKinds) {
        when (val read = tracker.collection(token, kind)) {
          is TrackerResult.Failed -> {
            allComplete = false
            when (val failure = read.failure) {
              is TrackerFailure.Unauthorized -> {
                next = next.copy(signedOut = next.signedOut + trackerId)
                break
              }
              is TrackerFailure.RateLimited -> {
                stopped += trackerId
                val receivedAt = maxOf(now, clock())
                val until = receivedAt.plusMillis(failure.retryAfter.inWholeMilliseconds)
                limited[trackerId] = maxOf(limited[trackerId] ?: until, until)
                break
              }
              else -> {}
            }
          }
          is TrackerResult.Ok -> perKind[kind] = read.value
        }
      }
      if (trackerId !in next.signedOut && perKind.isNotEmpty()) {
        collections[trackerId] = perKind
      }
      if (allComplete && trackerId !in next.signedOut && trackerId !in stopped) {
        completeTrackers += trackerId
      }
    }

    val readings = mutableListOf<PullReading>()
    for (item in state.items) {
      for (link in item.links) {
        if (link.tracker in next.signedOut || link.tracker in stopped) continue
        val tracker = trackers[link.tracker] ?: continue
        val token = tokens[link.tracker] ?: continue
        val fromSnapshot =
          collections[link.tracker]?.get(item.kind)?.firstOrNull { it.remoteId == link.remoteId }
        if (fromSnapshot != null) {
          readings += PullReading(item.id, link.tracker, fromSnapshot)
          continue
        }
        if (link.tracker !in completeTrackers || link.missing) continue
        when (val read = tracker.read(token, link.remoteId)) {
          is TrackerResult.Failed ->
            when (val failure = read.failure) {
              is TrackerFailure.Unauthorized -> {
                next = next.copy(signedOut = next.signedOut + link.tracker)
                collections.remove(link.tracker)
              }
              is TrackerFailure.RateLimited -> {
                stopped += link.tracker
                val receivedAt = maxOf(now, clock())
                val until = receivedAt.plusMillis(failure.retryAfter.inWholeMilliseconds)
                limited[link.tracker] = maxOf(limited[link.tracker] ?: until, until)
              }
              else -> {}
            }
          is TrackerResult.Ok -> readings += PullReading(item.id, link.tracker, read.value)
        }
      }
    }
    return PullFetch(next, readings, collections, limited, stopped)
  }

  private suspend fun drainLink(
    item: Item,
    link: Link,
    owed: OwedWrite,
    tracker: Tracker,
    token: String,
    now: Instant,
    clock: () -> Instant,
  ): Link =
    when (val read = tracker.read(token, link.remoteId)) {
      is TrackerResult.Failed ->
        link.copy(owed = failed(owed, read.failure, now, maxOf(now, clock())))
      is TrackerResult.Ok -> {
        val entry = read.value
        // Rule 2: an owed write is meant to make the remote entry match the item, so an entry the
        // read cannot find is created by the write (AniList's SaveMediaListEntry and Bangumi's
        // collection POST create it); on success the write confirms and the missing flag clears.
        // Rule 11 keeps holding where nothing is owed: a drain never reaches a link without an
        // owed write, and a pull marks such a link missing, writing nothing.
        if (entry == null) create(item, link, owed, tracker, token, now, clock)
        else write(item, link, owed, entry, tracker, token, now, clock)
      }
    }

  /**
   * Rule 2's create: with no entry to compare against (rules 3 and 4), the whole target is written.
   */
  private suspend fun create(
    item: Item,
    link: Link,
    owed: OwedWrite,
    tracker: Tracker,
    token: String,
    now: Instant,
    clock: () -> Instant,
  ): Link {
    val status = owed.status ?: item.status
    val progress =
      ProgressMapping.toRemote(link.tracker, item.kind, owed.progress ?: item.progress, link.offset)
    // A new entry already stands at zero; sending it would open an empty read on Hardcover.
    val sent = progress?.takeIf { it > 0 }
    return when (val written = tracker.write(token, link.remoteId, item.kind, status, sent)) {
      is TrackerResult.Failed ->
        // The entry is still absent remotely; rule 10 books the attempt and its next due time.
        link.copy(missing = true, owed = failed(owed, written.failure, now, maxOf(now, clock())))
      is TrackerResult.Ok ->
        link.copy(
          owed = null,
          missing = false,
          confirmed =
            RemoteEntry(
              remoteId = link.remoteId,
              status = status,
              progress = progress,
              updatedAt = now,
            ),
        )
    }
  }

  private suspend fun write(
    item: Item,
    link: Link,
    owed: OwedWrite,
    entry: RemoteEntry,
    tracker: Tracker,
    token: String,
    now: Instant,
    clock: () -> Instant,
  ): Link {
    val status = (owed.status ?: item.status).takeIf { it != entry.status }
    val target =
      ProgressMapping.toRemote(
        link.tracker,
        item.kind,
        owed.progress ?: item.progress,
        link.offset,
      )
    // Rules 3 and 4: write only what differs, and never lower progress unless it is exact.
    val progress = target?.takeIf {
      if (owed.exact) !entry.standsAt(it) else it > (entry.progress ?: 0)
    }
    if (status == null && progress == null) {
      return link.copy(owed = null, confirmed = entry, missing = false)
    }
    return when (val written = tracker.write(token, link.remoteId, item.kind, status, progress)) {
      is TrackerResult.Failed ->
        link.copy(owed = failed(owed, written.failure, now, maxOf(now, clock())))
      is TrackerResult.Ok ->
        link.copy(
          owed = null,
          missing = false,
          confirmed =
            entry.copy(
              status = status ?: entry.status,
              progress = progress ?: entry.progress,
              updatedAt = now,
            ),
        )
    }
  }

  /**
   * An owed write skipped because its tracker is already rate-limited keeps its `attempts` count
   * and gets a due time no earlier than [until], so the existing drain rescheduling picks it up.
   */
  private fun deferRateLimited(owed: OwedWrite, until: Instant, now: Instant): OwedWrite {
    if (owed.dueAt?.isAfter(until) == true) return owed
    val remaining = java.time.Duration.between(now, until).toMillis().coerceAtLeast(0L).milliseconds
    return owed.copy(dueAt = until, failure = TrackerFailure.RateLimited(remaining))
  }

  private fun failed(
    owed: OwedWrite,
    failure: TrackerFailure,
    now: Instant,
    receivedAt: Instant,
  ): OwedWrite {
    val attempts = owed.attempts + 1
    val dueAt =
      when (failure) {
        is TrackerFailure.RateLimited ->
          receivedAt.plusMillis(failure.retryAfter.inWholeMilliseconds)
        TrackerFailure.Transient,
        is TrackerFailure.BadAnswer ->
          BACKOFF.getOrNull(attempts - 1)?.let { now.plusMillis(it.inWholeMilliseconds) }
        // 401 keeps the owed write for after a sign-in; a 4xx is never retried.
        TrackerFailure.Unauthorized,
        is TrackerFailure.Rejected -> null
      }
    return owed.copy(attempts = attempts, failure = failure, dueAt = dueAt)
  }
}
