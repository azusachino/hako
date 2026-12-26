package com.azusachino.hako.core.sync

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import java.time.Instant
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rules 3, 4 and 10, against a fake tracker that records its calls. */
class SyncDriverRuleTest {
  private val remoteId = "remote-BANGUMI"

  private fun item(
    progress: Int = 3,
    kind: Kind = Kind.ANIME,
    total: Int? = 12,
    links: List<Link>,
  ): Item = Item("a1", kind, Status.CURRENT, progress, total, T0, links)

  private fun pending(state: SyncState, progress: Int): SyncState =
    SyncEngine.log(state, "a1", T1, progress = progress)

  private fun driver(bangumi: FakeTracker) =
    SyncDriver(
      mapOf(TrackerId.BANGUMI to bangumi, TrackerId.ANILIST to FakeTracker(TrackerId.ANILIST)),
    )

  private fun bangumiWith(progress: Int?, status: Status = Status.CURRENT) =
    FakeTracker(TrackerId.BANGUMI, mapOf(remoteId to remote(TrackerId.BANGUMI, status, progress)))

  private fun owedOf(state: SyncState) = state.item("a1")!!.link(TrackerId.BANGUMI)!!.owed

  @Test
  fun rule03_drainReadsBeforeItWritesAndOnlyTheDifferingFields() = runTest {
    val bangumi = bangumiWith(progress = 2)
    val before = pending(state(item(links = listOf(link(TrackerId.BANGUMI)))), progress = 4)

    val after = driver(bangumi).drain(before, tokens, T1)

    assertEquals(listOf("read $remoteId", "write $remoteId"), bangumi.calls)
    assertEquals(FakeTracker.Write(remoteId, Kind.ANIME, null, 4), bangumi.writes.single())
    assertNull(owedOf(after))
    assertEquals(4, after.item("a1")!!.link(TrackerId.BANGUMI)!!.confirmed!!.progress)
  }

  /**
   * A write of zero that is already queued ends without reaching a tracker that has no progress.
   */
  @Test
  fun rule03_noProgressAlreadyMeansZero() = runTest {
    val bangumi = bangumiWith(progress = null)
    val before = pending(state(item(links = listOf(link(TrackerId.BANGUMI)))), progress = 0)

    val after = driver(bangumi).drain(before, tokens, T1)

    assertTrue(bangumi.writes.isEmpty())
    assertNull(owedOf(after))
  }

  @Test
  fun rule02_aCreatedEntryIsNotSentAZero() = runTest {
    val bangumi = FakeTracker(TrackerId.BANGUMI)
    val before = pending(state(item(links = listOf(link(TrackerId.BANGUMI)))), progress = 0)

    driver(bangumi).drain(before, tokens, T1)

    assertEquals(
      FakeTracker.Write(remoteId, Kind.ANIME, Status.CURRENT, null),
      bangumi.writes.single(),
    )
  }

  @Test
  fun rule03_statusOnlyDifferenceWritesStatusOnly() = runTest {
    val bangumi = bangumiWith(progress = 4)
    val before = pending(state(item(links = listOf(link(TrackerId.BANGUMI)))), progress = 4)
    val completed = SyncEngine.setStatus(before, "a1", Status.COMPLETED, T1)

    driver(bangumi).drain(completed, tokens, T1)

    assertEquals(
      FakeTracker.Write(remoteId, Kind.ANIME, Status.COMPLETED, null),
      bangumi.writes.single(),
    )
  }

  @Test
  fun rule03_aBookSendsNoProgressToBangumi() = runTest {
    val bangumi = bangumiWith(progress = null, status = Status.PLANNING)
    val book =
      state(
        item(
          progress = 120,
          kind = Kind.BOOK,
          total = 300,
          links = listOf(link(TrackerId.BANGUMI)),
        ),
      )

    driver(bangumi).drain(SyncEngine.log(book, "a1", T1, progress = 150), tokens, T1)

    assertEquals(
      FakeTracker.Write(remoteId, Kind.BOOK, Status.CURRENT, null),
      bangumi.writes.single(),
    )
  }

  /** The engine knows the item's kind; a tracker's own type cannot always tell manga from book. */
  @Test
  fun rule03_aWriteCarriesTheItemsKind() = runTest {
    for (kind in Kind.entries) {
      val bangumi = bangumiWith(progress = 2, status = Status.PLANNING)
      val before =
        pending(state(item(kind = kind, links = listOf(link(TrackerId.BANGUMI)))), progress = 6)

      driver(bangumi).drain(before, tokens, T1)

      assertEquals(kind, bangumi.writes.single().kind)
    }
  }

  @Test
  fun rule04_drainNeverLowersRemoteProgress() = runTest {
    val bangumi = bangumiWith(progress = 9)
    val before = pending(state(item(links = listOf(link(TrackerId.BANGUMI)))), progress = 4)

    val after = driver(bangumi).drain(before, tokens, T1)

    assertEquals(listOf("read $remoteId"), bangumi.calls)
    assertNull(owedOf(after))
  }

  @Test
  fun rule04_correctProgressWritesTheExactLowerValue() = runTest {
    val bangumi = bangumiWith(progress = 9)
    val before =
      SyncEngine.correctProgress(state(item(links = listOf(link(TrackerId.BANGUMI)))), "a1", 4, T1)

    driver(bangumi).drain(before, tokens, T1)

    assertEquals(FakeTracker.Write(remoteId, Kind.ANIME, null, 4), bangumi.writes.single())
  }

  @Test
  fun rule10_transientFailuresBackOffThenShowAVisibleFailure() = runTest {
    val bangumi = bangumiWith(progress = 2)
    repeat(5) { bangumi.writeResults += TrackerResult.Failed(TrackerFailure.Transient) }
    val driver = driver(bangumi)
    var now = Instant.ofEpochSecond(T1.epochSecond)
    var state = pending(state(item(links = listOf(link(TrackerId.BANGUMI)))), progress = 4)

    val schedule = listOf(30.seconds, 2.minutes, 10.minutes, 1.hours)
    for ((index, delay) in schedule.withIndex()) {
      state = driver.drain(state, tokens, now)
      val owed = owedOf(state)!!
      assertEquals(index + 1, owed.attempts)
      assertEquals(now.plusMillis(delay.inWholeMilliseconds), owed.dueAt)

      val early = driver.drain(state, tokens, now.plusMillis(delay.inWholeMilliseconds - 1))
      assertEquals(index + 1, owedOf(early)!!.attempts)
      assertEquals(index + 1, bangumi.writes.size)
      now = owed.dueAt!!
    }

    state = driver.drain(state, tokens, now)
    val owed = owedOf(state)!!
    assertEquals(5, owed.attempts)
    assertNull(owed.dueAt)
    assertEquals(TrackerFailure.Transient, owed.failure)
  }

  @Test
  fun rule10_aBadAnswerBacksOffLikeAnUnreachableTracker() = runTest {
    val bangumi = bangumiWith(progress = 2)
    bangumi.writeResults += TrackerResult.Failed(TrackerFailure.BadAnswer(500))
    val before = pending(state(item(links = listOf(link(TrackerId.BANGUMI)))), progress = 4)

    val owed = owedOf(driver(bangumi).drain(before, tokens, T1))!!

    assertEquals(TrackerFailure.BadAnswer(500), owed.failure)
    assertEquals(1, owed.attempts)
    assertEquals(T1.plusSeconds(30), owed.dueAt)
  }

  @Test
  fun rule10_rateLimitedWaitsForItsRetryAfter() = runTest {
    val bangumi = bangumiWith(progress = 2)
    bangumi.writeResults += TrackerResult.Failed(TrackerFailure.RateLimited(90.seconds))
    val driver = driver(bangumi)
    val before = pending(state(item(links = listOf(link(TrackerId.BANGUMI)))), progress = 4)

    val after = driver.drain(before, tokens, T1)

    val owed = owedOf(after)!!
    assertEquals(T1.plusMillis(90_000), owed.dueAt)
    assertTrue(owed.failure is TrackerFailure.RateLimited)
  }

  @Test
  fun rule10_unauthorizedSignsTheTrackerOutAndKeepsTheOwedWrite() = runTest {
    val bangumi = bangumiWith(progress = 2)
    bangumi.writeResults += TrackerResult.Failed(TrackerFailure.Unauthorized)
    val driver = driver(bangumi)
    val before = pending(state(item(links = listOf(link(TrackerId.BANGUMI)))), progress = 4)

    val after = driver.drain(before, tokens, T1)

    assertTrue(after.signedOut.contains(TrackerId.BANGUMI))
    assertEquals(4, owedOf(after)!!.progress)
    assertEquals(TrackerFailure.Unauthorized, owedOf(after)!!.failure)

    val calls = bangumi.calls.size
    driver.drain(after, tokens, T1.plusMillis(1.hours.inWholeMilliseconds))
    assertEquals(calls, bangumi.calls.size)
  }

  @Test
  fun rule10_aRejectedWriteIsVisibleAndNeverRetried() = runTest {
    val bangumi = bangumiWith(progress = 2)
    bangumi.writeResults += TrackerResult.Failed(TrackerFailure.Rejected("400"))
    val driver = driver(bangumi)
    val before = pending(state(item(links = listOf(link(TrackerId.BANGUMI)))), progress = 4)

    val after = driver.drain(before, tokens, T1)
    assertEquals(TrackerFailure.Rejected("400"), owedOf(after)!!.failure)
    assertNull(owedOf(after)!!.dueAt)

    val writes = bangumi.writes.size
    val again = driver.drain(after, tokens, T1.plusMillis(1.hours.inWholeMilliseconds))
    assertEquals(writes, bangumi.writes.size)
    assertNull(owedOf(again)!!.dueAt)
  }

  /**
   * Rule 2: an owed write whose remote entry is absent *creates* it (AniList's SaveMediaListEntry
   * and Bangumi's collection POST create what their read could not find) — the whole target goes
   * out, the write confirms what it sent, and the link is neither owed nor missing. The old
   * expectation here (marked missing, no write sent) encoded the pre-fix behavior that kept the
   * write unresolved and spun the drain (MissingEntryDrainLoopTest).
   */
  @Test
  fun rule02_anOwedWriteCreatesAMissingRemoteEntry() = runTest {
    val bangumi = FakeTracker(TrackerId.BANGUMI)
    val before = pending(state(item(links = listOf(link(TrackerId.BANGUMI)))), progress = 4)

    val after = driver(bangumi).drain(before, tokens, T1)

    assertEquals(listOf("read $remoteId", "write $remoteId"), bangumi.calls)
    assertEquals(
      FakeTracker.Write(remoteId, Kind.ANIME, Status.CURRENT, 4),
      bangumi.writes.single(),
    )
    val created = after.item("a1")!!.link(TrackerId.BANGUMI)!!
    assertNull(created.owed)
    assertFalse(created.missing)
    assertEquals(Status.CURRENT, created.confirmed!!.status)
    assertEquals(4, created.confirmed!!.progress)
  }

  /** Rule 11: a link with nothing owed is never drained — no read, no write, nothing scheduled. */
  @Test
  fun rule11_aLinkWithNothingOwedIsNotDrained() = runTest {
    val bangumi = FakeTracker(TrackerId.BANGUMI)
    val before = state(item(links = listOf(link(TrackerId.BANGUMI).copy(missing = true))))

    val after = driver(bangumi).drain(before, tokens, T1)

    assertTrue(bangumi.calls.isEmpty())
    assertTrue(after.item("a1")!!.link(TrackerId.BANGUMI)!!.missing)
  }

  @Test
  fun rule06_afterTheCorrectProgressDrainsAPullMergesAgain() = runTest {
    val bangumi = bangumiWith(progress = 9)
    val before =
      SyncEngine.correctProgress(
        state(item(progress = 9, links = listOf(link(TrackerId.BANGUMI)))),
        "a1",
        5,
        T1,
      )
    val driver = driver(bangumi)

    val drained = driver.drain(before, tokens, T1)
    assertEquals(FakeTracker.Write(remoteId, Kind.ANIME, null, 5), bangumi.writes.single())
    assertNull(owedOf(drained))
    assertEquals(5, drained.item("a1")!!.progress)

    bangumi.entries = mapOf(remoteId to remote(TrackerId.BANGUMI, progress = 7))
    val pulled = driver.pull(drained, tokens, T1)

    assertEquals(7, pulled.item("a1")!!.progress)
    assertNull(owedOf(pulled))
  }

  @Test
  fun rule06_pullAdoptsAHigherRemoteProgressAndFansItOut() = runTest {
    val bangumi = bangumiWith(progress = 7)
    val anilist =
      FakeTracker(
        TrackerId.ANILIST,
        mapOf("remote-ANILIST" to remote(TrackerId.ANILIST, progress = 3)),
      )
    val before = state(item(links = listOf(link(TrackerId.BANGUMI), link(TrackerId.ANILIST))))

    val after =
      SyncDriver(mapOf(TrackerId.BANGUMI to bangumi, TrackerId.ANILIST to anilist))
        .pull(before, tokens, T1)

    assertEquals(7, after.item("a1")!!.progress)
    assertNull(after.item("a1")!!.link(TrackerId.BANGUMI)!!.owed)
    assertEquals(7, after.item("a1")!!.link(TrackerId.ANILIST)!!.owed!!.progress)
  }
}
