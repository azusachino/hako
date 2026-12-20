package com.azusachino.hako.core.sync

import com.azusachino.hako.core.mapping.ProgressMapping
import com.azusachino.hako.core.model.Item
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
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Rule 10's schedule: 30 s, 2 min, 10 min, 1 h, then the failure is visible and the next pull
 * retries it.
 */
private val BACKOFF: List<Duration> = listOf(30.seconds, 2.minutes, 10.minutes, 1.hours)

/** The only part of the engine that talks to a tracker: reads before writes, then rules 3 and 4. */
class SyncDriver(private val trackers: Map<TrackerId, Tracker>) {
  /** Rules 3, 4 and 10: drain every owed write that is due. */
  suspend fun drain(state: SyncState, tokens: Map<TrackerId, String>, now: Instant): SyncState {
    var next = state
    for (item in state.items) {
      for (pending in item.links) {
        val current = next.item(item.id) ?: break
        val link = current.link(pending.tracker) ?: continue
        val owed = link.owed ?: continue
        if (link.tracker in next.signedOut) continue
        if (owed.dueAt?.isAfter(now) == true) continue
        // A rejected write is never retried; only a new log action replaces it.
        if (owed.failure is TrackerFailure.Rejected) continue
        val tracker = trackers[link.tracker] ?: continue
        val token = tokens[link.tracker] ?: continue
        val drained = drainLink(current, link, owed, tracker, token, now)
        next = next.withLink(item.id, drained)
        if (drained.owed?.failure == TrackerFailure.Unauthorized) {
          next = next.copy(signedOut = next.signedOut + link.tracker)
        }
      }
    }
    return next
  }

  /** A pull reads each linked entry; rule 7's merge is in [SyncEngine.mergePull]. */
  suspend fun pull(state: SyncState, tokens: Map<TrackerId, String>, now: Instant): SyncState {
    val (next, readings) = readAll(state, tokens)
    return SyncEngine.mergePull(next, readings, now)
  }

  /**
   * The pull's readings, with the state carrying whatever rule 10's 401 marked on the way — one
   * tracker read per link, so the caller keeps it outside any database transaction: held inside
   * one, the reads (minutes under the phone's 429s) hold the write lock the screens read behind
   * (the pullstall report of 2026-12-20). What the readings decide is merged later, onto the state
   * as it stands at commit time ([SyncEngine.mergePull] is pure).
   */
  suspend fun readAll(
    state: SyncState,
    tokens: Map<TrackerId, String>,
  ): Pair<SyncState, List<PullReading>> {
    var next = state
    val readings = mutableListOf<PullReading>()
    for (item in state.items) {
      for (link in item.links) {
        if (link.tracker in next.signedOut) continue
        val tracker = trackers[link.tracker] ?: continue
        val token = tokens[link.tracker] ?: continue
        when (val read = tracker.read(token, link.remoteId)) {
          is TrackerResult.Failed ->
            if (read.failure is TrackerFailure.Unauthorized) {
              next = next.copy(signedOut = next.signedOut + link.tracker)
            }
          is TrackerResult.Ok -> readings += PullReading(item.id, link.tracker, read.value)
        }
      }
    }
    return next to readings
  }

  private suspend fun drainLink(
    item: Item,
    link: Link,
    owed: OwedWrite,
    tracker: Tracker,
    token: String,
    now: Instant,
  ): Link =
    when (val read = tracker.read(token, link.remoteId)) {
      is TrackerResult.Failed -> link.copy(owed = failed(owed, read.failure, now))
      is TrackerResult.Ok -> {
        val entry = read.value
        // Rule 2: an owed write is meant to make the remote entry match the item, so an entry the
        // read cannot find is created by the write (AniList's SaveMediaListEntry and Bangumi's
        // collection POST create it); on success the write confirms and the missing flag clears.
        // Rule 11 keeps holding where nothing is owed: a drain never reaches a link without an
        // owed write, and a pull marks such a link missing, writing nothing.
        if (entry == null) create(item, link, owed, tracker, token, now)
        else write(item, link, owed, entry, tracker, token, now)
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
  ): Link {
    val status = owed.status ?: item.status
    val progress =
      ProgressMapping.toRemote(link.tracker, item.kind, owed.progress ?: item.progress, link.offset)
    return when (val written = tracker.write(token, link.remoteId, item.kind, status, progress)) {
      is TrackerResult.Failed ->
        // The entry is still absent remotely; rule 10 books the attempt and its next due time.
        link.copy(missing = true, owed = failed(owed, written.failure, now))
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
      if (owed.exact) it != entry.progress else entry.progress == null || it > entry.progress
    }
    if (status == null && progress == null) {
      return link.copy(owed = null, confirmed = entry, missing = false)
    }
    return when (val written = tracker.write(token, link.remoteId, item.kind, status, progress)) {
      is TrackerResult.Failed -> link.copy(owed = failed(owed, written.failure, now))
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

  private fun failed(owed: OwedWrite, failure: TrackerFailure, now: Instant): OwedWrite {
    val attempts = owed.attempts + 1
    val dueAt =
      when (failure) {
        is TrackerFailure.RateLimited -> now.plusMillis(failure.retryAfter.inWholeMilliseconds)
        TrackerFailure.Transient ->
          BACKOFF.getOrNull(attempts - 1)?.let { now.plusMillis(it.inWholeMilliseconds) }
        // 401 keeps the owed write for after a sign-in; a 4xx is never retried.
        TrackerFailure.Unauthorized,
        is TrackerFailure.Rejected -> null
      }
    return owed.copy(attempts = attempts, failure = failure, dueAt = dueAt)
  }
}
