package com.azusachino.hako.core.sync

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-79: a pull reads each tracker's collections instead of one request per linked title. */
class PullCollectionTest {
  @Test
  fun nLinkedTitlesAllPresentCauseZeroReadsAndOneCollectionPerKind() = runTest {
    val bangumiEntries =
      (1..5).associate { n ->
        "b$n" to RemoteEntry("b$n", Status.CURRENT, progress = n + 1, updatedAt = T1)
      }
    val anilistEntries =
      (1..2).associate { n ->
        "a$n" to RemoteEntry("a$n", Status.CURRENT, progress = n + 3, updatedAt = T1)
      }
    val bangumi = FakeTracker(TrackerId.BANGUMI, bangumiEntries)
    val anilist = FakeTracker(TrackerId.ANILIST, anilistEntries)
    val items =
      (1..5).map { n ->
        Item(
          "anime-$n",
          Kind.ANIME,
          Status.CURRENT,
          1,
          12,
          T0,
          listOf(Link(TrackerId.BANGUMI, "b$n")),
        )
      } +
        (1..2).map { n ->
          Item(
            "manga-$n",
            Kind.MANGA,
            Status.CURRENT,
            1,
            50,
            T0,
            listOf(Link(TrackerId.ANILIST, "a$n")),
          )
        }
    val driver = SyncDriver(mapOf(TrackerId.BANGUMI to bangumi, TrackerId.ANILIST to anilist))

    val after = driver.pull(SyncState(items = items), tokens, T1)

    assertEquals(0, bangumi.calls.count { it.startsWith("read ") })
    assertEquals(0, anilist.calls.count { it.startsWith("read ") })
    assertEquals(
      listOf("collection ANIME", "collection MANGA", "collection BOOK"),
      bangumi.calls.filter { it.startsWith("collection ") },
    )
    assertEquals(
      listOf("collection ANIME", "collection MANGA"),
      anilist.calls.filter { it.startsWith("collection ") },
    )
    for (n in 1..5) assertEquals(n + 1, after.item("anime-$n")!!.progress)
    for (n in 1..2) assertEquals(n + 3, after.item("manga-$n")!!.progress)
  }

  @Test
  fun oneAbsentLinkOnCompleteCollectionsCausesExactlyOneReadAndMarksMissing() = runTest {
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        mapOf("b1" to RemoteEntry("b1", Status.CURRENT, progress = 5, updatedAt = T1)),
      )
    val before =
      SyncState(
        items =
          listOf(
            Item(
              "present",
              Kind.ANIME,
              Status.CURRENT,
              1,
              12,
              T0,
              listOf(Link(TrackerId.BANGUMI, "b1")),
            ),
            Item(
              "absent",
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

    assertEquals(listOf("read b2"), bangumi.calls.filter { it.startsWith("read ") })
    assertEquals(5, after.item("present")!!.progress)
    assertFalse(after.item("present")!!.link(TrackerId.BANGUMI)!!.missing)
    assertTrue(after.item("absent")!!.link(TrackerId.BANGUMI)!!.missing)
  }

  @Test
  fun aFailedCollectionMarksNothingMissingCausesNoFallbackReadsAndCostsOnlyItsLinks() = runTest {
    val anilist =
      FakeTracker(TrackerId.ANILIST).apply {
        collectionFailures[Kind.ANIME] = TrackerFailure.Transient
        collectionByKind =
          mapOf(
            Kind.MANGA to listOf(RemoteEntry("m1", Status.CURRENT, progress = 9, updatedAt = T1)),
          )
      }
    val before =
      SyncState(
        items =
          listOf(
            Item(
              "anime-1",
              Kind.ANIME,
              Status.CURRENT,
              1,
              12,
              T0,
              listOf(Link(TrackerId.ANILIST, "a1")),
            ),
            Item(
              "manga-present",
              Kind.MANGA,
              Status.CURRENT,
              1,
              50,
              T0,
              listOf(Link(TrackerId.ANILIST, "m1")),
            ),
            Item(
              "manga-absent",
              Kind.MANGA,
              Status.CURRENT,
              1,
              50,
              T0,
              listOf(Link(TrackerId.ANILIST, "m2")),
            ),
          ),
      )
    val driver = SyncDriver(mapOf(TrackerId.ANILIST to anilist))

    val after = driver.pull(before, mapOf(TrackerId.ANILIST to "token-anilist"), T1)

    assertEquals(0, anilist.calls.count { it.startsWith("read ") })
    assertFalse(after.item("anime-1")!!.link(TrackerId.ANILIST)!!.missing)
    assertFalse(after.item("manga-absent")!!.link(TrackerId.ANILIST)!!.missing)
    assertEquals(1, after.item("anime-1")!!.progress)
    assertEquals(9, after.item("manga-present")!!.progress)
  }

  @Test
  fun aCollectionUnauthorizedMarksTrackerSignedOutAndStopsReadingIt() = runTest {
    val bangumi =
      FakeTracker(TrackerId.BANGUMI).apply {
        collectionFailures[Kind.ANIME] = TrackerFailure.Unauthorized
      }
    val before =
      SyncState(
        items =
          listOf(
            Item(
              "a1",
              Kind.ANIME,
              Status.CURRENT,
              1,
              12,
              T0,
              listOf(Link(TrackerId.BANGUMI, "b1")),
            ),
          ),
      )
    val driver = SyncDriver(mapOf(TrackerId.BANGUMI to bangumi))

    val after = driver.pull(before, mapOf(TrackerId.BANGUMI to "token-bangumi"), T1)

    assertTrue(TrackerId.BANGUMI in after.signedOut)
    assertEquals(listOf("collection ANIME"), bangumi.calls)
  }

  @Test
  fun anAlreadyMissingLinkIsNotReadAgainUntilItReappearsInCollection() = runTest {
    val bangumi = FakeTracker(TrackerId.BANGUMI)
    val before =
      SyncState(
        items =
          listOf(
            Item(
              "a1",
              Kind.ANIME,
              Status.CURRENT,
              1,
              12,
              T0,
              listOf(Link(TrackerId.BANGUMI, "b1", missing = true)),
            ),
          ),
      )
    val driver = SyncDriver(mapOf(TrackerId.BANGUMI to bangumi))

    val stillMissing = driver.pull(before, mapOf(TrackerId.BANGUMI to "token-bangumi"), T1)
    assertEquals(0, bangumi.calls.count { it.startsWith("read ") })
    assertTrue(stillMissing.item("a1")!!.link(TrackerId.BANGUMI)!!.missing)

    bangumi.calls.clear()
    bangumi.entries = mapOf("b1" to RemoteEntry("b1", Status.CURRENT, progress = 6, updatedAt = T2))
    val restored = driver.pull(stillMissing, mapOf(TrackerId.BANGUMI to "token-bangumi"), T2)
    assertEquals(0, bangumi.calls.count { it.startsWith("read ") })
    assertFalse(restored.item("a1")!!.link(TrackerId.BANGUMI)!!.missing)
    assertEquals(6, restored.item("a1")!!.progress)
  }
}
