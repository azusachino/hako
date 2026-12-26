package com.azusachino.hako.core.sync

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * AC-64's `:core` half: rule 2's initial write on `bindLink` and on an anime episode-offset change,
 * plus AC-37's 1-tap retry that clears rule 10's backoff. The caller reads the remote entry
 * best-effort before binding (rule 2), so [SyncEngine.bindLink] takes it as an argument.
 */
class BindLinkTest {

  @Test
  fun ac64_bindingWithTheRemoteAlreadyEqualToTheTargetOwesNothing() {
    val before = state(anime(progress = 3, updatedAt = T0))
    val remote = remote(TrackerId.ANILIST, status = Status.CURRENT, progress = 3, updatedAt = T0)

    val after = SyncEngine.bindLink(before, "a1", link(TrackerId.ANILIST), remote, T1)

    val bound = after.item("a1")!!.link(TrackerId.ANILIST)!!
    assertNull(bound.owed)
    assertEquals(remote, bound.confirmed)
  }

  @Test
  fun ac64_bindingWhenTheRemoteDiffersQueuesTheInitialOwedWrite() {
    val before = state(anime(progress = 3, updatedAt = T0))
    val remote = remote(TrackerId.ANILIST, status = Status.PLANNING, progress = 1, updatedAt = T0)

    val after = SyncEngine.bindLink(before, "a1", link(TrackerId.ANILIST), remote, T1)

    val owed = after.item("a1")!!.link(TrackerId.ANILIST)!!.owed
    assertNotNull(owed)
    assertEquals(Status.CURRENT, owed!!.status)
    assertEquals(3, owed.progress)
  }

  @Test
  fun ac64_bindingOfflineStillQueuesTheInitialOwedWrite() {
    val before = state(anime(progress = 3, updatedAt = T0))

    val after = SyncEngine.bindLink(before, "a1", link(TrackerId.ANILIST), remote = null, now = T1)

    val owed = after.item("a1")!!.link(TrackerId.ANILIST)!!.owed
    assertNotNull(owed)
    assertEquals(Status.CURRENT, owed!!.status)
    assertEquals(3, owed.progress)
    assertNull(after.item("a1")!!.link(TrackerId.ANILIST)!!.confirmed)
  }

  @Test
  fun ac64_bindingWithTheRemoteAheadMergesViaRules6To8AndFansOut() {
    val before =
      state(
        anime(
          progress = 3,
          updatedAt = T0,
          links = listOf(link(TrackerId.BANGUMI), link(TrackerId.ANILIST)),
        ),
      )
    // The tracker already confirmed more than the local item has: rule 6 adopts it.
    val ahead = remote(TrackerId.ANILIST, status = Status.CURRENT, progress = 9, updatedAt = T1)

    val after =
      SyncEngine.bindLink(
        before,
        "a1",
        link(TrackerId.ANILIST),
        ahead,
        T1,
      )

    assertEquals(9, after.item("a1")!!.progress)
    // Rule 8: the other tracker now differs from the merge, so it owes a write too.
    assertEquals(9, after.item("a1")!!.link(TrackerId.BANGUMI)!!.owed!!.progress)
    // Rule 9: the tracker that was just read confirmed the merged state, so it owes nothing.
    assertNull(after.item("a1")!!.link(TrackerId.ANILIST)!!.owed)
  }

  @Test
  fun ac64_bindingAdoptsARemoteStatusNewerThanTheLocalChangeAndOwesNothingToIt() {
    // Rule 7 on a bind: the entry the tracker confirmed counts as changed against what the link
    // confirmed *before* the bind, so a COMPLETED/12 stamped 00:01 replaces the local CURRENT of
    // 00:00 — the same input SyncEngine.hydrate adopts COMPLETED on.
    val before = state(anime(progress = 3, updatedAt = T0))
    val newer = remote(TrackerId.ANILIST, status = Status.COMPLETED, progress = 12, updatedAt = T1)

    val after = SyncEngine.bindLink(before, "a1", link(TrackerId.ANILIST), newer, T2)

    val item = after.item("a1")!!
    assertEquals(Status.COMPLETED, item.status)
    assertEquals(12, item.progress)
    // Rule 9: the tracker was just read and already holds the merged state, so it owes nothing —
    // a queued write here would overwrite its COMPLETED with the stale local CURRENT.
    assertNull(item.link(TrackerId.ANILIST)!!.owed)
    assertEquals(newer, item.link(TrackerId.ANILIST)!!.confirmed)
  }

  @Test
  fun bindLinkSBindMergeMovesTheOtherLinkSPendingOwedWriteToTheMergedTarget() {
    // The verifier's probe: BANGUMI already owes the stale local target when the ANILIST bind
    // merges COMPLETED/12 in. Rule 8: the pending write's target must move to the merged state,
    // or the drain keeps writing CURRENT/3 over the merged COMPLETED/12.
    val bangumi =
      link(
        TrackerId.BANGUMI,
        confirmed = remote(TrackerId.BANGUMI, Status.CURRENT, 3, updatedAt = T0),
        owed = OwedWrite(status = Status.CURRENT, progress = 3),
      )
    val before = state(anime(progress = 3, updatedAt = T0, links = listOf(bangumi)))
    val newer = remote(TrackerId.ANILIST, Status.COMPLETED, 12, updatedAt = T1)

    val after = SyncEngine.bindLink(before, "a1", link(TrackerId.ANILIST), newer, T2)

    val item = after.item("a1")!!
    assertEquals(Status.COMPLETED, item.status)
    assertEquals(12, item.progress)
    assertEquals(OwedWrite(Status.COMPLETED, 12), item.link(TrackerId.BANGUMI)!!.owed)
    // Rule 9: the tracker that was just read already holds the merged state.
    assertNull(item.link(TrackerId.ANILIST)!!.owed)
  }

  @Test
  fun bindLinkSBindMergeMovesAnExactOwedWriteSStatusToTheMergedStatus() {
    // Rule 6 on a bind: a pending *correct progress* write keeps its exact progress — the merge
    // must not adopt the remote 12 over the corrected 2 — while its status follows the merge
    // (rule 7), the way a pull merge moves it.
    val bangumi =
      link(
        TrackerId.BANGUMI,
        confirmed = remote(TrackerId.BANGUMI, Status.CURRENT, 3, updatedAt = T0),
        owed = OwedWrite(status = Status.CURRENT, progress = 2, exact = true),
      )
    val before = state(anime(progress = 2, updatedAt = T0, links = listOf(bangumi)))
    val newer = remote(TrackerId.ANILIST, Status.COMPLETED, 12, updatedAt = T1)

    val after = SyncEngine.bindLink(before, "a1", link(TrackerId.ANILIST), newer, T2)

    val item = after.item("a1")!!
    assertEquals(Status.COMPLETED, item.status)
    assertEquals(2, item.progress)
    assertEquals(
      OwedWrite(status = Status.COMPLETED, progress = 2, exact = true),
      item.link(TrackerId.BANGUMI)!!.owed,
    )
  }

  @Test
  fun ac64_bindingKeepsTheLocalStatusWhenTheRemoteStatusIsOlder() {
    val before =
      state(
        anime(status = Status.PAUSED, progress = 3, statusChangedAt = T1, updatedAt = T1),
      )
    val stale = remote(TrackerId.ANILIST, status = Status.CURRENT, progress = 3, updatedAt = T0)

    val after = SyncEngine.bindLink(before, "a1", link(TrackerId.ANILIST), stale, T1)

    // Rule 7: the local status stands; the write carries it (rule 2's target).
    assertEquals(Status.PAUSED, after.item("a1")!!.status)
    assertEquals(Status.PAUSED, after.item("a1")!!.link(TrackerId.ANILIST)!!.owed!!.status)
  }

  @Test
  fun ac64_rebindingReplacesTheLinkForThatTracker() {
    val before =
      state(
        anime(
          progress = 3,
          updatedAt = T0,
          links =
            listOf(
              link(TrackerId.ANILIST, owed = OwedWrite(status = Status.CURRENT, progress = 1)),
            ),
        ),
      )

    val after =
      SyncEngine.bindLink(
        before,
        "a1",
        link(
          TrackerId.ANILIST,
          confirmed = remote(TrackerId.ANILIST, progress = 3, updatedAt = T0),
        ),
        remote(TrackerId.ANILIST, status = Status.CURRENT, progress = 3, updatedAt = T0),
        T1,
      )

    val bound = after.item("a1")!!.link(TrackerId.ANILIST)!!
    assertNull(bound.owed)
    assertNotNull(bound.confirmed)
  }

  @Test
  fun ac64_bindingRefusesATrackerTheKindDoesNotReach() {
    val before = state(anime(progress = 3, updatedAt = T0))

    val after =
      SyncEngine.bindLink(
        before,
        "a1",
        link(TrackerId.HARDCOVER),
        remote(TrackerId.HARDCOVER, progress = 3, updatedAt = T0),
        T1,
      )

    assertNull(after.item("a1")!!.link(TrackerId.HARDCOVER))
  }

  @Test
  fun ac64_changingAnAnimeOffsetRecomputesThatLinksOwedWrite() {
    // Anime: remote = local + offset. Confirmed progress 3 was right for offset 0, and is wrong
    // for offset 2, where the tracker's 3 means the local 1.
    val confirmed = remote(TrackerId.ANILIST, status = Status.CURRENT, progress = 3, updatedAt = T0)
    val before =
      state(
        anime(
          progress = 3,
          updatedAt = T0,
          links = listOf(link(TrackerId.ANILIST, confirmed = confirmed)),
        ),
      )

    val after = SyncEngine.changeOffset(before, "a1", TrackerId.ANILIST, offset = 2, now = T1)

    val owed = after.item("a1")!!.link(TrackerId.ANILIST)!!.owed
    assertNotNull(owed)
    assertEquals(Status.CURRENT, owed!!.status)
    assertEquals(3, owed.progress)
    assertEquals(2, after.item("a1")!!.link(TrackerId.ANILIST)!!.offset)
  }

  @Test
  fun ac64_changingAnOffsetToTheValueTheRemoteAlreadyConfirmsOwesNothing() {
    val confirmed = remote(TrackerId.ANILIST, status = Status.CURRENT, progress = 5, updatedAt = T0)
    val before =
      state(
        anime(
          progress = 3,
          updatedAt = T0,
          links = listOf(link(TrackerId.ANILIST, confirmed = confirmed)),
        ),
      )

    // offset 2 maps the local 3 to the tracker's 5, which is exactly what it confirmed: rule 9.
    val after = SyncEngine.changeOffset(before, "a1", TrackerId.ANILIST, offset = 2, now = T1)

    assertNull(after.item("a1")!!.link(TrackerId.ANILIST)!!.owed)
    assertEquals(2, after.item("a1")!!.link(TrackerId.ANILIST)!!.offset)
  }

  @Test
  fun rule10_aPullsRetryClearsTheBackoff() {
    val backedOff =
      OwedWrite(
        status = Status.CURRENT,
        progress = 4,
        attempts = 2,
        dueAt = T1.plusSeconds(3600),
        failure = TrackerFailure.Transient,
      )
    val before =
      state(
        anime(
          progress = 4,
          updatedAt = T0,
          links =
            listOf(
              link(TrackerId.BANGUMI, owed = backedOff),
              link(TrackerId.ANILIST, owed = backedOff.copy(failure = null, attempts = 0)),
            ),
        ),
      )

    val after = SyncEngine.retry(before)

    for (link in after.item("a1")!!.links) {
      assertEquals(0, link.owed!!.attempts)
      assertNull(link.owed!!.dueAt)
      assertNull(link.owed!!.failure)
    }
  }

  /**
   * Rule 10: a limit keeps the tracker's deadline, a 401 its sign-in, a rejection its log action.
   */
  @Test
  fun rule10_aPullsRetryLeavesWhatATimerOrTheOwnerHolds() {
    listOf(
        TrackerFailure.Rejected("placeholder"),
        TrackerFailure.RateLimited(60.seconds),
        TrackerFailure.Unauthorized,
      )
      .forEach { failure ->
        val held =
          OwedWrite(
            status = Status.CURRENT,
            progress = 4,
            attempts = 1,
            dueAt = T1.plusSeconds(60),
            failure = failure,
          )
        val before =
          state(
            anime(
              progress = 4,
              updatedAt = T0,
              links = listOf(link(TrackerId.BANGUMI, owed = held)),
            ),
          )

        assertEquals(before, SyncEngine.retry(before))
      }
  }

  /** A 0-link-less variant with an explicit default link list, for readability. */
  private fun anime(
    status: Status = Status.CURRENT,
    progress: Int = 3,
    total: Int? = 12,
    statusChangedAt: Instant = T0,
    updatedAt: Instant = statusChangedAt,
    links: List<Link> = emptyList(),
  ): Item =
    Item("a1", Kind.ANIME, status, progress, total, statusChangedAt, links, updatedAt = updatedAt)
}
