package com.azusachino.hako.core.sync

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-80 (:core): the first 429 stops that tracker for the rest of the run while others finish. */
class RateLimitTest {
  @Test
  fun a429InACollectionReadStopsThatTrackerMarksNothingMissingAndLetsOtherTrackersFinish() =
    runTest {
      val bangumi =
        FakeTracker(TrackerId.BANGUMI).apply {
          collectionFailures[Kind.ANIME] = TrackerFailure.RateLimited(60.seconds)
        }
      val anilist =
        FakeTracker(
          TrackerId.ANILIST,
          mapOf("a1" to RemoteEntry("a1", Status.CURRENT, progress = 8, updatedAt = T1)),
        )
      val before =
        SyncState(
          items =
            listOf(
              Item(
                "item-1",
                Kind.ANIME,
                Status.CURRENT,
                1,
                12,
                T0,
                listOf(Link(TrackerId.BANGUMI, "b1"), Link(TrackerId.ANILIST, "a1")),
              ),
              Item(
                "item-2",
                Kind.MANGA,
                Status.CURRENT,
                1,
                50,
                T0,
                listOf(Link(TrackerId.BANGUMI, "b2")),
              ),
            ),
        )
      val driver = SyncDriver(mapOf(TrackerId.BANGUMI to bangumi, TrackerId.ANILIST to anilist))

      val after = driver.pull(before, tokens, T1)

      assertEquals(listOf("collection ANIME"), bangumi.calls)
      assertFalse(after.item("item-1")!!.link(TrackerId.BANGUMI)!!.missing)
      assertFalse(after.item("item-2")!!.link(TrackerId.BANGUMI)!!.missing)
      assertEquals(8, after.item("item-1")!!.progress)
      assertEquals(listOf("collection ANIME", "collection MANGA"), anilist.calls)
    }

  @Test
  fun a429InASingleConfirmationReadStopsThatTrackerAndMarksNothingMissing() = runTest {
    val bangumi =
      FakeTracker(TrackerId.BANGUMI).apply {
        readFailures += TrackerFailure.RateLimited(45.seconds)
      }
    val before =
      SyncState(
        items =
          listOf(
            Item(
              "item-1",
              Kind.ANIME,
              Status.CURRENT,
              1,
              12,
              T0,
              listOf(Link(TrackerId.BANGUMI, "b1")),
            ),
            Item(
              "item-2",
              Kind.ANIME,
              Status.CURRENT,
              1,
              12,
              T0,
              listOf(Link(TrackerId.BANGUMI, "b2")),
            ),
          ),
      )
    val driver = SyncDriver(mapOf(TrackerId.BANGUMI to bangumi))

    val after = driver.pull(before, mapOf(TrackerId.BANGUMI to "token-bangumi"), T1)

    assertEquals(listOf("read b1"), bangumi.calls.filter { it.startsWith("read ") })
    assertFalse(after.item("item-1")!!.link(TrackerId.BANGUMI)!!.missing)
    assertFalse(after.item("item-2")!!.link(TrackerId.BANGUMI)!!.missing)
  }

  @Test
  fun a429DuringDrainStopsThatTrackerKeepsUnattemptedAttemptsAndLetsOtherTrackerFinish() = runTest {
    val bangumi =
      FakeTracker(
          TrackerId.BANGUMI,
          mapOf(
            "b1" to RemoteEntry("b1", Status.CURRENT, progress = 1, updatedAt = T0),
            "b2" to RemoteEntry("b2", Status.CURRENT, progress = 1, updatedAt = T0),
          ),
        )
        .apply { writeResults += TrackerResult.Failed(TrackerFailure.RateLimited(90.seconds)) }
    val anilist =
      FakeTracker(
        TrackerId.ANILIST,
        mapOf("a1" to RemoteEntry("a1", Status.CURRENT, progress = 1, updatedAt = T0)),
      )
    val before =
      SyncState(
        items =
          listOf(
            Item(
              "item-1",
              Kind.ANIME,
              Status.CURRENT,
              4,
              12,
              T1,
              listOf(
                Link(TrackerId.BANGUMI, "b1", owed = OwedWrite(Status.CURRENT, 4)),
                Link(TrackerId.ANILIST, "a1", owed = OwedWrite(Status.CURRENT, 4)),
              ),
            ),
            Item(
              "item-2",
              Kind.ANIME,
              Status.CURRENT,
              5,
              12,
              T1,
              listOf(
                Link(TrackerId.BANGUMI, "b2", owed = OwedWrite(Status.CURRENT, 5, attempts = 2)),
              ),
            ),
          ),
      )
    val driver = SyncDriver(mapOf(TrackerId.BANGUMI to bangumi, TrackerId.ANILIST to anilist))

    val after = driver.drain(before, tokens, T1)

    // Bangumi stopped after the first 429; b2 was never read or written.
    assertEquals(listOf("read b1", "write b1"), bangumi.calls)
    val owed1 = after.item("item-1")!!.link(TrackerId.BANGUMI)!!.owed!!
    assertEquals(1, owed1.attempts)
    assertEquals(T1.plusSeconds(90), owed1.dueAt)
    val owed2 = after.item("item-2")!!.link(TrackerId.BANGUMI)!!.owed!!
    assertEquals("unattempted write keeps its attempts count", 2, owed2.attempts)
    assertEquals(T1.plusSeconds(90), owed2.dueAt)
    assertTrue(owed2.failure is TrackerFailure.RateLimited)
    // AniList finished normally.
    assertNull(after.item("item-1")!!.link(TrackerId.ANILIST)!!.owed)
    assertEquals(1, anilist.writes.size)
  }

  @Test
  fun a429DuringDrainReadStopsThatTrackerAndKeepsUnattemptedAttempts() = runTest {
    val bangumi =
      FakeTracker(TrackerId.BANGUMI).apply {
        readFailures += TrackerFailure.RateLimited(60.seconds)
      }
    val before =
      SyncState(
        items =
          listOf(
            Item(
              "item-1",
              Kind.ANIME,
              Status.CURRENT,
              4,
              12,
              T1,
              listOf(Link(TrackerId.BANGUMI, "b1", owed = OwedWrite(Status.CURRENT, 4))),
            ),
            Item(
              "item-2",
              Kind.ANIME,
              Status.CURRENT,
              5,
              12,
              T1,
              listOf(Link(TrackerId.BANGUMI, "b2", owed = OwedWrite(Status.CURRENT, 5))),
            ),
          ),
      )
    val driver = SyncDriver(mapOf(TrackerId.BANGUMI to bangumi))

    val after = driver.drain(before, mapOf(TrackerId.BANGUMI to "token-bangumi"), T1)

    assertEquals(listOf("read b1"), bangumi.calls)
    assertEquals(1, after.item("item-1")!!.link(TrackerId.BANGUMI)!!.owed!!.attempts)
    val owed2 = after.item("item-2")!!.link(TrackerId.BANGUMI)!!.owed!!
    assertEquals(0, owed2.attempts)
    assertEquals(T1.plusSeconds(60), owed2.dueAt)
  }

  @Test
  fun retryAfterCountsFromWhenThe429ArrivedAcrossCollectionAndDrain() = runTest {
    var clock = T1
    val inner = FakeTracker(TrackerId.BANGUMI)
    val bangumi =
      object : Tracker by inner {
        override suspend fun collection(
          token: String,
          kind: Kind,
        ): TrackerResult<List<RemoteEntry>> {
          clock = T1.plusSeconds(180)
          return TrackerResult.Failed(TrackerFailure.RateLimited(60.seconds))
        }

        override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> {
          clock = T1.plusSeconds(180)
          return TrackerResult.Failed(TrackerFailure.RateLimited(60.seconds))
        }
      }
    val driver = SyncDriver(mapOf(TrackerId.BANGUMI to bangumi))
    val state =
      SyncState(
        items =
          listOf(
            Item(
              "item-1",
              Kind.ANIME,
              Status.CURRENT,
              4,
              12,
              T1,
              listOf(Link(TrackerId.BANGUMI, "b1", owed = OwedWrite(Status.CURRENT, 4))),
            ),
          ),
      )

    val fetch =
      driver.readAll(state, mapOf(TrackerId.BANGUMI to "token-bangumi"), T1, clock = { clock })
    assertEquals(T1.plusSeconds(240), fetch.rateLimitedUntil[TrackerId.BANGUMI])
    assertTrue(TrackerId.BANGUMI in fetch.stopped)

    clock = T1
    val drained =
      driver.drainResult(state, mapOf(TrackerId.BANGUMI to "token-bangumi"), T1, clock = { clock })
    assertEquals(T1.plusSeconds(240), drained.rateLimitedUntil[TrackerId.BANGUMI])
    assertEquals(
      T1.plusSeconds(240),
      drained.state.item("item-1")!!.link(TrackerId.BANGUMI)!!.owed!!.dueAt,
    )
  }
}
