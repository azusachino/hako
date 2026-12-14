package com.azusachino.hako.core.activity

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.sync.PullReading
import com.azusachino.hako.core.sync.SyncEngine
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The test clock's zero, as in `core/sync/Fixtures.kt`. */
val T0: Instant = Instant.parse("2026-12-12T00:00:00Z")

val T1: Instant = T0.plusSeconds(60)

/**
 * Rule 13's `:core` half (AC-67): every local logging action appends one `LOCAL` row, a downward
 * *Correct progress* a `CORRECTION` row with its negative delta, and a remote pull a `REMOTE_PULL`
 * row **only** when local progress or status actually advances — while bulk collection imports and
 * Rule 14 silent link hydrations append zero rows.
 */
class ActivityLogTest {

  @Test
  fun ac67_aLocalPlusOneAppendsOneLocalRowWithItsSignedDelta() {
    val before = state(anime(progress = 3, updatedAt = T0))

    val events =
      ActivityLog.log(Action.LocalLog, before, SyncEngine.increment(before, "a1", T1), T1)

    assertEquals(1, events.size)
    val event = events.single()
    assertEquals(ActivitySource.LOCAL, event.source)
    assertEquals(1, event.delta)
    assertEquals(3, event.previousProgress)
    assertEquals(4, event.newProgress)
    // The row carries the title and kind snapshots the Stats feed shows after an item is renamed.
    assertEquals("Placeholder", event.itemTitles.original)
    assertEquals(Kind.ANIME, event.kind)
    assertEquals("a1", event.itemId)
    assertEquals(T1, event.timestamp)
  }

  @Test
  fun ac67_aStatusChangeAppendsALocalRowWithADeltaOfZero() {
    val before = state(anime(progress = 3, updatedAt = T0))

    val events =
      ActivityLog.log(
        Action.LocalLog,
        before,
        SyncEngine.setStatus(before, "a1", Status.PAUSED, T1),
        T1,
      )

    assertEquals(ActivitySource.LOCAL, events.single().source)
    assertEquals(0, events.single().delta)
    assertEquals(Status.PAUSED, events.single().newStatus)
  }

  @Test
  fun ac67_aDownwardCorrectProgressAppendsACorrectionRowWithANegativeDelta() {
    val before = state(anime(progress = 9, updatedAt = T0))

    val events =
      ActivityLog.log(
        Action.Correction,
        before,
        SyncEngine.correctProgress(before, "a1", 5, T1),
        T1,
      )

    assertEquals(ActivitySource.CORRECTION, events.single().source)
    assertEquals(-4, events.single().delta)
  }

  @Test
  fun ac67_aRemotePullThatAdvancesLocalProgressAppendsOneRemotePullRow() {
    val before =
      state(
        anime(progress = 3, updatedAt = T0, links = listOf(link(TrackerId.BANGUMI))),
      )

    val merged =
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

    val events = ActivityLog.log(Action.RemotePull, before, merged, T1)

    assertEquals(ActivitySource.REMOTE_PULL, events.single().source)
    assertEquals(4, events.single().delta)
  }

  @Test
  fun ac67_aRemotePullThatAdvancesNothingAppendsZeroRows() {
    val before =
      state(
        anime(progress = 7, updatedAt = T0, links = listOf(link(TrackerId.BANGUMI))),
      )

    val merged =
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

    assertTrue(ActivityLog.log(Action.RemotePull, before, merged, T1).isEmpty())
  }

  @Test
  fun ac67_anAddedItemAppendsOneLocalRow() {
    // "Add to Collection" (AC-61): before holds nothing, and the one-step save creates the item
    // at episode 3, CURRENT — exactly one LOCAL row whose previous state is the default one.
    val before = SyncState(items = emptyList())
    val after = state(anime(progress = 3, status = Status.CURRENT, updatedAt = T1))

    val events = ActivityLog.log(Action.LocalLog, before, after, T1)

    assertEquals(1, events.size)
    val event = events.single()
    assertEquals(ActivitySource.LOCAL, event.source)
    assertEquals(Status.PLANNING, event.previousStatus)
    assertEquals(0, event.previousProgress)
    assertEquals(Status.CURRENT, event.newStatus)
    assertEquals(3, event.newProgress)
    assertEquals(3, event.delta)
  }

  @Test
  fun ac67_aBulkCollectionImportAppendsZeroRows() {
    val before = SyncState(items = emptyList())
    val after = state(anime(progress = 3, updatedAt = T1)) // the row importItem created

    assertTrue(ActivityLog.log(Action.Import, before, after, T1).isEmpty())
  }

  @Test
  fun ac67_aRule14SilentLinkHydrationAppendsZeroRows() {
    val before =
      state(
        anime(progress = 3, updatedAt = T0, links = listOf(link(TrackerId.BANGUMI))),
      )

    val hydrated =
      SyncEngine.bindLink(
        before,
        "a1",
        link(TrackerId.ANILIST),
        remote(TrackerId.ANILIST, status = Status.CURRENT, progress = 3, updatedAt = T0),
        T1,
      )

    assertTrue(ActivityLog.log(Action.SilentHydration, before, hydrated, T1).isEmpty())
  }

  private fun remote(
    tracker: TrackerId,
    status: Status = Status.CURRENT,
    progress: Int? = null,
    updatedAt: Instant = T0,
  ) = com.azusachino.hako.core.model.RemoteEntry("remote-$tracker", status, progress, updatedAt)

  private fun link(
    tracker: TrackerId,
    confirmed: com.azusachino.hako.core.model.RemoteEntry? = null,
  ) = com.azusachino.hako.core.model.Link(tracker, "remote-$tracker", confirmed = confirmed)

  /** The item under test: one anime with a snapshot title and the Bangumi link. */
  private fun anime(
    progress: Int,
    status: Status = Status.CURRENT,
    statusChangedAt: Instant = T0,
    updatedAt: Instant = statusChangedAt,
    links: List<Link> = listOf(link(TrackerId.BANGUMI)),
  ): Item =
    Item(
      id = "a1",
      kind = Kind.ANIME,
      status = status,
      progress = progress,
      statusChangedAt = statusChangedAt,
      links = links,
      titles = Titles(original = "Placeholder"),
      updatedAt = updatedAt,
    )

  private fun state(item: Item): SyncState = SyncState(listOf(item))
}
