package com.azusachino.hako.shell

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.Library
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * AC-37 as the owner's phone review of 2026-12-20 reshaped it: the pill sheet's per-tracker truth.
 * A rate-limited write — the phone's `attempts=5, failure=RateLimited:32000` row that the old pill
 * read as Failed — reads rate-limited with the tracker's own wait; only a 401 or a rejected write
 * reads a failure that needs the owner; and only signed-in trackers get a line.
 */
class SyncStatusSheetTest {
  /** One item with one link on [tracker], the smallest state the mapping reads. */
  private fun library(
    tracker: TrackerId,
    owed: OwedWrite? = null,
    signedOut: Set<TrackerId> = emptySet(),
  ): Library =
    Library(
      items =
        listOf(
          Item(
            id = "a1",
            kind = Kind.ANIME,
            status = Status.CURRENT,
            progress = 1,
            statusChangedAt = Instant.parse("2026-12-20T00:00:00Z"),
            links = listOf(Link(tracker, "2002", owed = owed)),
          ),
        ),
      signedOut = signedOut,
    )

  /** The phone's case: a rate-limited AniList write is retrying in the tracker's own seconds. */
  @Test
  fun aRateLimitedWriteReadsRateLimitedWithTheTrackersOwnWait() {
    val statuses =
      trackerSyncStatuses(
        library(
          TrackerId.ANILIST,
          OwedWrite(progress = 1, failure = TrackerFailure.RateLimited(32.seconds)),
        ),
        signedIn = setOf(TrackerId.ANILIST),
      )

    assertEquals(listOf(TrackerId.ANILIST to TrackerSyncStatus.RateLimited(32.seconds)), statuses)
  }

  /** The shortest wait wins when more than one write is rate-limited. */
  @Test
  fun theShortestRateLimitWinsAcrossItems() {
    val library =
      Library(
        items =
          listOf(
            item(
              "a1",
              TrackerId.ANILIST,
              OwedWrite(progress = 1, failure = TrackerFailure.RateLimited(60.seconds)),
            ),
            item(
              "a2",
              TrackerId.ANILIST,
              OwedWrite(progress = 2, failure = TrackerFailure.RateLimited(30.seconds)),
            ),
          ),
      )

    assertEquals(
      listOf(TrackerId.ANILIST to TrackerSyncStatus.RateLimited(30.seconds)),
      trackerSyncStatuses(library, signedIn = setOf(TrackerId.ANILIST)),
    )
  }

  /** Rule 10's signed-out tracker reads sign-in expired, whatever its writes owed. */
  @Test
  fun aSignedOutTrackerReadsSignInExpired() {
    val statuses =
      trackerSyncStatuses(
        library(TrackerId.ANILIST, OwedWrite(progress = 1), signedOut = setOf(TrackerId.ANILIST)),
        signedIn = setOf(TrackerId.ANILIST),
      )

    assertEquals(listOf(TrackerId.ANILIST to TrackerSyncStatus.SignInExpired), statuses)
  }

  /** A rejected write needs the owner and nothing retries it. */
  @Test
  fun aRejectedWriteReadsRejected() {
    val statuses =
      trackerSyncStatuses(
        library(
          TrackerId.ANILIST,
          OwedWrite(progress = 1, failure = TrackerFailure.Rejected("private")),
        ),
        signedIn = setOf(TrackerId.ANILIST),
      )

    assertEquals(listOf(TrackerId.ANILIST to TrackerSyncStatus.Rejected), statuses)
  }

  /** A 401 on the write itself reads sign-in expired even before rule 10 flags the tracker. */
  @Test
  fun anUnauthorizedWriteReadsSignInExpired() {
    val statuses =
      trackerSyncStatuses(
        library(TrackerId.ANILIST, OwedWrite(progress = 1, failure = TrackerFailure.Unauthorized)),
        signedIn = setOf(TrackerId.ANILIST),
      )

    assertEquals(listOf(TrackerId.ANILIST to TrackerSyncStatus.SignInExpired), statuses)
  }

  /** A transient failure reads unreachable; an owed write without a failure reads pending. */
  @Test
  fun transientReadsUnreachableAndAnOwedWriteWithoutAFailureReadsPending() {
    val unreachable =
      trackerSyncStatuses(
        library(TrackerId.ANILIST, OwedWrite(progress = 1, failure = TrackerFailure.Transient)),
        signedIn = setOf(TrackerId.ANILIST),
      )
    val pending =
      trackerSyncStatuses(
        library(TrackerId.ANILIST, OwedWrite(progress = 1)),
        signedIn = setOf(TrackerId.ANILIST),
      )

    assertEquals(listOf(TrackerId.ANILIST to TrackerSyncStatus.Unreachable), unreachable)
    assertEquals(listOf(TrackerId.ANILIST to TrackerSyncStatus.Pending), pending)
  }

  /** A tracker that answered badly says so with its status, instead of reading unreachable. */
  @Test
  fun aBadAnswerReadsItsStatus() {
    val statuses =
      trackerSyncStatuses(
        library(
          TrackerId.ANILIST,
          OwedWrite(progress = 1, failure = TrackerFailure.BadAnswer(500)),
        ),
        signedIn = setOf(TrackerId.ANILIST),
      )

    assertEquals(listOf(TrackerId.ANILIST to TrackerSyncStatus.BadAnswer(500)), statuses)
  }

  /** Nothing owed reads synced; a signed-out tracker gets no line at all. */
  @Test
  fun nothingOwedReadsSyncedAndOnlySignedInTrackersGetALine() {
    val statuses =
      trackerSyncStatuses(
        library(TrackerId.ANILIST),
        signedIn = setOf(TrackerId.ANILIST, TrackerId.BANGUMI),
      )

    assertEquals(
      listOf(
        TrackerId.BANGUMI to TrackerSyncStatus.Synced,
        TrackerId.ANILIST to TrackerSyncStatus.Synced,
      ),
      statuses,
    )
  }

  /** A tracker the sheet is not told about — not signed in — gets no line even when it owes. */
  @Test
  fun trackersThatAreNotSignedInAreLeftOutOfTheSheet() {
    val library =
      Library(
        items =
          listOf(
            Item(
              id = "a1",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 1,
              statusChangedAt = Instant.parse("2026-12-20T00:00:00Z"),
              links =
                listOf(
                  Link(TrackerId.BANGUMI, "1001", owed = OwedWrite(progress = 2)),
                  Link(TrackerId.ANILIST, "2002"),
                ),
            ),
          ),
      )

    assertEquals(
      listOf(TrackerId.ANILIST to TrackerSyncStatus.Synced),
      trackerSyncStatuses(library, signedIn = setOf(TrackerId.ANILIST)),
    )
  }

  private fun item(id: String, tracker: TrackerId, owed: OwedWrite?): Item =
    Item(
      id = id,
      kind = Kind.ANIME,
      status = Status.CURRENT,
      progress = 1,
      statusChangedAt = Instant.parse("2026-12-20T00:00:00Z"),
      links = listOf(Link(tracker, "2002", owed = owed)),
    )
}
