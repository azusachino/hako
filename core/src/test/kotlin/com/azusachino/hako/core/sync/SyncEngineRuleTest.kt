package com.azusachino.hako.core.sync

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The merge engine's rules, one named test per rule, on a controllable clock. */
class SyncEngineRuleTest {

  @Test
  fun rule01_localLogLandsAtOnceAndWaitsOnNoTracker() {
    val before = state(anime(progress = 3))

    val after = SyncEngine.increment(before, "a1", T0.plusSeconds(60))

    assertEquals(4, after.item("a1")!!.progress)
    assertEquals(before.item("a1")!!.links, after.item("a1")!!.links.map { it.copy(owed = null) })
  }

  @Test
  fun rule02_logReplacesEveryLinksOwedWrite() {
    val stale =
      OwedWrite(
        status = Status.PLANNING,
        progress = 1,
        attempts = 3,
        dueAt = T0.plusSeconds(3600),
        failure = TrackerFailure.Transient,
      )
    val before =
      state(
        anime(
          links =
            listOf(
              link(TrackerId.BANGUMI, owed = stale),
              link(TrackerId.ANILIST, owed = stale),
            ),
        ),
      )

    val after = SyncEngine.increment(before, "a1", T0.plusSeconds(60))

    for (tracker in listOf(TrackerId.BANGUMI, TrackerId.ANILIST)) {
      val owed = after.item("a1")!!.link(tracker)!!.owed!!
      assertEquals(Status.CURRENT, owed.status)
      assertEquals(4, owed.progress)
      assertEquals(0, owed.attempts)
      assertNull(owed.dueAt)
      assertNull(owed.failure)
    }
  }

  @Test
  fun rule05_reachingAKnownTotalMarksTheItemCompleted() {
    val after = SyncEngine.increment(state(anime(progress = 11, total = 12)), "a1", T1)

    assertEquals(12, after.item("a1")!!.progress)
    assertEquals(Status.COMPLETED, after.item("a1")!!.status)
    assertEquals(T1, after.item("a1")!!.statusChangedAt)
    assertEquals(Status.COMPLETED, after.item("a1")!!.link(TrackerId.ANILIST)!!.owed!!.status)
  }

  @Test
  fun rule05_anUnknownTotalNeverCompletes() {
    val after = SyncEngine.increment(state(anime(progress = 11, total = null)), "a1", T1)

    assertEquals(Status.CURRENT, after.item("a1")!!.status)
  }

  @Test
  fun rule06_pullTakesTheHighestRemoteProgress() {
    val before = state(anime(progress = 3))

    val after =
      SyncEngine.mergePull(
        before,
        listOf(
          PullReading(
            "a1",
            TrackerId.BANGUMI,
            remote(TrackerId.BANGUMI, progress = 7, updatedAt = T1),
          ),
          PullReading(
            "a1",
            TrackerId.ANILIST,
            remote(TrackerId.ANILIST, progress = 2, updatedAt = T1),
          ),
        ),
        now = T1,
      )

    assertEquals(7, after.item("a1")!!.progress)
  }

  @Test
  fun rule06_pullKeepsPendingCorrectProgress() {
    val corrected =
      SyncEngine.correctProgress(
        state(
          anime(
            progress = 9,
            links =
              listOf(
                link(
                  TrackerId.BANGUMI,
                  confirmed = remote(TrackerId.BANGUMI, progress = 9, updatedAt = T0),
                ),
              ),
          ),
        ),
        "a1",
        5,
        T1,
      )

    val after =
      SyncEngine.mergePull(
        corrected,
        listOf(
          PullReading(
            "a1",
            TrackerId.BANGUMI,
            remote(TrackerId.BANGUMI, progress = 9, updatedAt = T1),
          ),
        ),
        now = T1,
      )

    val owed = after.item("a1")!!.link(TrackerId.BANGUMI)!!.owed!!
    assertTrue(owed.exact)
    assertEquals(5, owed.progress)
    assertEquals(5, after.item("a1")!!.progress)
  }

  /**
   * Rule 6 keeps the exact progress on a pending *correct progress* write; rule 7 still owns the
   * status, so the drain never writes back the status the pull just replaced.
   */
  @Test
  fun rule06_pullUpdatesStatusOfPendingCorrectProgress() {
    val corrected =
      SyncEngine.correctProgress(
        state(
          anime(
            progress = 9,
            statusChangedAt = T0,
            links =
              listOf(
                link(
                  TrackerId.BANGUMI,
                  confirmed = remote(TrackerId.BANGUMI, progress = 9, updatedAt = T0),
                ),
              ),
          ),
        ),
        "a1",
        5,
        T1,
      )
    assertTrue(corrected.item("a1")!!.link(TrackerId.BANGUMI)!!.owed!!.exact)

    val after =
      SyncEngine.mergePull(
        corrected,
        listOf(
          PullReading(
            "a1",
            TrackerId.BANGUMI,
            remote(
              TrackerId.BANGUMI,
              status = Status.COMPLETED,
              progress = 9,
              updatedAt = T0.plusSeconds(120),
            ),
          ),
        ),
        now = T1,
      )

    val item = after.item("a1")!!
    assertEquals(Status.COMPLETED, item.status)
    assertEquals(5, item.progress)
    val owed = item.link(TrackerId.BANGUMI)!!.owed!!
    assertTrue(owed.exact)
    assertEquals(5, owed.progress)
    assertEquals(Status.COMPLETED, owed.status)
  }

  @Test
  fun rule06_remoteProgressMapsBackThroughTheLinksOffset() {
    val before = state(anime(links = listOf(link(TrackerId.BANGUMI, offset = 2))))

    val after =
      SyncEngine.mergePull(
        before,
        listOf(
          PullReading(
            "a1",
            TrackerId.BANGUMI,
            remote(TrackerId.BANGUMI, progress = 7, updatedAt = T1),
          ),
        ),
        now = T1,
      )

    assertEquals(5, after.item("a1")!!.progress)
  }

  @Test
  fun rule07_aNewerRemoteStatusReplacesTheLocalOne() {
    val before =
      state(
        anime(
          status = Status.CURRENT,
          statusChangedAt = T0,
          links =
            listOf(
              link(
                TrackerId.BANGUMI,
                confirmed = remote(TrackerId.BANGUMI, Status.PLANNING, updatedAt = T0),
              ),
            ),
        ),
      )

    val after =
      SyncEngine.mergePull(
        before,
        listOf(
          PullReading(
            "a1",
            TrackerId.BANGUMI,
            remote(TrackerId.BANGUMI, Status.COMPLETED, updatedAt = T1),
          ),
        ),
        now = T1,
      )

    assertEquals(Status.COMPLETED, after.item("a1")!!.status)
    assertEquals(T1, after.item("a1")!!.statusChangedAt)
  }

  @Test
  fun rule07_anOlderRemoteStatusLeavesTheLocalOne() {
    val before = state(anime(status = Status.CURRENT, statusChangedAt = T1))

    val after =
      SyncEngine.mergePull(
        before,
        listOf(
          PullReading(
            "a1",
            TrackerId.BANGUMI,
            remote(TrackerId.BANGUMI, Status.PAUSED, updatedAt = T0),
          ),
        ),
        now = T1,
      )

    assertEquals(Status.CURRENT, after.item("a1")!!.status)
    assertEquals(T1, after.item("a1")!!.statusChangedAt)
  }

  @Test
  fun rule07_aRemoteStatusEqualToConfirmedIsNoChange() {
    val confirmed = remote(TrackerId.BANGUMI, Status.PLANNING, updatedAt = T0)
    val before =
      state(
        anime(
          status = Status.CURRENT,
          statusChangedAt = T0,
          links = listOf(link(TrackerId.BANGUMI, confirmed = confirmed)),
        ),
      )

    val after =
      SyncEngine.mergePull(
        before,
        listOf(
          PullReading(
            "a1",
            TrackerId.BANGUMI,
            remote(TrackerId.BANGUMI, Status.PLANNING, updatedAt = T1),
          ),
        ),
        now = T1,
      )

    assertEquals(Status.CURRENT, after.item("a1")!!.status)
  }

  @Test
  fun rule08_pullFansTheMergedStateOutToTheOtherTracker() {
    val before = state(anime(progress = 3))

    val after =
      SyncEngine.mergePull(
        before,
        listOf(
          PullReading(
            "a1",
            TrackerId.BANGUMI,
            remote(TrackerId.BANGUMI, progress = 7, updatedAt = T1),
          ),
          PullReading(
            "a1",
            TrackerId.ANILIST,
            remote(TrackerId.ANILIST, progress = 3, updatedAt = T1),
          ),
        ),
        now = T1,
      )

    val owed = after.item("a1")!!.link(TrackerId.ANILIST)!!.owed!!
    assertEquals(Status.CURRENT, owed.status)
    assertEquals(7, owed.progress)
    assertFalse(owed.exact)
  }

  @Test
  fun rule09_aTrackerThatAlreadyMatchesGetsNoWriteAndItsConfirmationMoves() {
    val bangumi = remote(TrackerId.BANGUMI, progress = 7, updatedAt = T1)
    val anilist = remote(TrackerId.ANILIST, progress = 7, updatedAt = T1)
    val before = state(anime(progress = 7))

    val after =
      SyncEngine.mergePull(
        before,
        listOf(
          PullReading("a1", TrackerId.BANGUMI, bangumi),
          PullReading("a1", TrackerId.ANILIST, anilist),
        ),
        now = T1,
      )

    for (tracker in listOf(TrackerId.BANGUMI, TrackerId.ANILIST)) {
      val link = after.item("a1")!!.link(tracker)!!
      assertNull(link.owed)
      assertEquals(remote(tracker, progress = 7, updatedAt = T1), link.confirmed)
    }
  }

  /** The owner's library, 2026-12-26: one pull owed "page 0" to every book with no page logged. */
  @Test
  fun rule09_aBookWithNoPagesOnTheTrackerIsOwedNoPageZero() {
    val entry = remote(TrackerId.HARDCOVER, progress = null, updatedAt = T1)
    val book =
      Item(
        "a1",
        Kind.BOOK,
        Status.CURRENT,
        statusChangedAt = T0,
        links = listOf(Link(TrackerId.HARDCOVER, entry.remoteId, confirmed = entry)),
      )
    fun pulled(item: Item) =
      SyncEngine.mergePull(state(item), listOf(PullReading("a1", TrackerId.HARDCOVER, entry)), T1)
        .item("a1")!!
        .link(TrackerId.HARDCOVER)!!
        .owed

    assertNull(pulled(book))
    assertEquals(40, pulled(book.copy(progress = 40))!!.progress)
  }

  @Test
  fun ac58_anEntryRepeatsWhatWasConfirmedWhenOnlyItsTimeOrANoneForZeroDiffers() {
    val none = remote(TrackerId.HARDCOVER, progress = null, updatedAt = T0)
    val zero = remote(TrackerId.HARDCOVER, progress = 0, updatedAt = T1)
    val one = remote(TrackerId.HARDCOVER, progress = 1, updatedAt = T1)

    assertTrue(zero.repeats(none))
    assertTrue(none.repeats(zero))
    assertTrue(one.copy(updatedAt = T0).repeats(one))
    assertFalse(one.repeats(none))
    assertFalse(none.repeats(one))
    assertFalse(one.repeats(one.copy(status = Status.PAUSED)))
    assertFalse(one.repeats(null))
  }

  @Test
  fun rule09_aLinkWithoutAReadingIsLeftAlone() {
    val before = state(anime(links = listOf(link(TrackerId.BANGUMI), link(TrackerId.ANILIST))))

    val after =
      SyncEngine.mergePull(
        before,
        listOf(
          PullReading(
            "a1",
            TrackerId.BANGUMI,
            remote(TrackerId.BANGUMI, progress = 7, updatedAt = T1),
          ),
        ),
        now = T1,
      )

    assertEquals(
      before.item("a1")!!.link(TrackerId.ANILIST),
      after.item("a1")!!.link(TrackerId.ANILIST),
    )
  }

  @Test
  fun rule11_aMissingRemoteEntryIsMarkedAndNotDeleted() {
    val before = state(anime(links = listOf(link(TrackerId.BANGUMI))))

    val after =
      SyncEngine.mergePull(before, listOf(PullReading("a1", TrackerId.BANGUMI, null)), now = T1)

    val item = after.item("a1")
    assertNotNull(item)
    assertNull(item!!.link(TrackerId.BANGUMI)!!.owed)
    assertTrue(item.link(TrackerId.BANGUMI)!!.missing)
  }

  @Test
  fun rule11_removingALinkLeavesTheOtherLinksAlone() {
    val before = state(anime(links = listOf(link(TrackerId.BANGUMI), link(TrackerId.ANILIST))))

    val after = SyncEngine.removeLink(before, "a1", TrackerId.ANILIST)

    assertEquals(listOf(TrackerId.BANGUMI), after.item("a1")!!.links.map { it.tracker })
    assertEquals(
      before.item("a1")!!.link(TrackerId.BANGUMI),
      after.item("a1")!!.link(TrackerId.BANGUMI),
    )
  }

  @Test
  fun rule11_removingAnItemWritesNothing() {
    val after = SyncEngine.removeItem(state(anime()), "a1")

    assertTrue(after.items.isEmpty())
    assertEquals(emptySet<TrackerId>(), after.signedOut)
  }

  @Test
  fun linkingRefusesATrackerTheKindDoesNotReach() {
    val before = state(anime())

    val after = SyncEngine.addLink(before, "a1", link(TrackerId.HARDCOVER))

    assertEquals(before, after)
  }
}
