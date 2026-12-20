package com.azusachino.hako.sync

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The timer's contract after a drain run, the guard behind MissingEntryDrainLoopTest: a delay of
 * zero re-enqueues the drain immediately, so [SyncScheduler.nextRetryDelay] answers either `null`
 * or a real rule-10 wait for every state a drain can leave behind — no owed write a run did not
 * resolve is ever read as due *now*.
 */
class SyncSchedulerTest {
  private val now: Instant = Instant.parse("2026-12-12T00:00:00Z")

  /** One item carrying one owed write per tracker, in whatever state a drain may leave them. */
  private fun state(vararg owed: Pair<TrackerId, OwedWrite?>): SyncState =
    SyncState(
      items =
        listOf(
          Item(
            id = "a1",
            kind = Kind.ANIME,
            status = Status.CURRENT,
            progress = 4,
            total = 12,
            statusChangedAt = now,
            links = owed.map { (tracker, write) -> Link(tracker, "remote-$tracker", owed = write) },
          ),
        ),
    )

  /** Every unresolved shape a drain leaves, together: only the real rule-10 due times answer. */
  @Test
  fun noShapeADrainLeavesBehindIsDueNow() {
    val state =
      state(
        TrackerId.BANGUMI to
          OwedWrite(failure = TrackerFailure.Transient, dueAt = now.plusSeconds(30)),
        TrackerId.ANILIST to
          OwedWrite(failure = TrackerFailure.RateLimited(90.seconds), dueAt = now.plusSeconds(90)),
        // Never attempted, backoff exhausted, waiting for sign-in, rejected: none is on a timer.
        TrackerId.HARDCOVER to OwedWrite(),
      )

    assertEquals(30.seconds, SyncScheduler.nextRetryDelay(state, now, TrackerId.entries.toSet()))
  }

  /**
   * The loop's exact shape: an owed write with neither a failure nor a due time waits for the log
   * action's own immediate drain or the next pull, never for a timer at delay zero.
   */
  @Test
  fun anOwedWriteWithNoFailureAndNoDueTimeSchedulesNoRetry() {
    val state = state(TrackerId.ANILIST to OwedWrite(status = Status.COMPLETED, progress = 11))

    assertNull(SyncScheduler.nextRetryDelay(state, now, TrackerId.entries.toSet()))
  }
}
