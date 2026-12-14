package com.azusachino.hako.data

import android.content.Context
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Rule 13 as the repository wires it (AC-67): a local action appends its one `LOCAL` row, a remote
 * pull appends a `REMOTE_PULL` row only where local state actually advanced, a bulk import appends
 * **nothing**, a drain that only writes appends nothing, and removing an item keeps its historical
 * rows. The rows are read back through the DAO, the same door Stats and a backup read.
 */
@RunWith(RobolectricTestRunner::class)
class ActivityLogTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var scheduler: FakeScheduler

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    scheduler = FakeScheduler()
  }

  @After
  fun tearDown() {
    database.close()
  }

  /**
   * A `+1` appends its one `LOCAL` row with the snapshots and the signed delta (so does an add).
   */
  @Test
  fun aPlusOneAppendsOneLocalRow() = runTest {
    val repository = newRepository(database, scheduler)
    repository.addItem(
      itemId = "an-item",
      title = "A Work",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = emptyList(),
    )

    repository.increment("an-item")

    val rows = database.hakoDao().activityLog().map { it.toModel() }
    // One row for the add (its previous state is the default one) and one for the +1.
    assertEquals(2, rows.size)
    val plusOne = rows.last()
    assertEquals(NOW, plusOne.timestamp)
    assertEquals("an-item", plusOne.itemId)
    assertEquals(Kind.ANIME, plusOne.kind)
    assertEquals(ActivitySource.LOCAL, plusOne.source)
    assertEquals(0, plusOne.previousProgress)
    assertEquals(1, plusOne.newProgress)
    assertEquals(1, plusOne.delta)
    assertEquals(Status.CURRENT, plusOne.newStatus)
  }

  /** A pull appends its `REMOTE_PULL` row only where local state actually advanced (rule 13). */
  @Test
  fun aPullAppendsARemoteRowOnlyWhereLocalStateAdvanced() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "token-anilist")
    val anilist =
      FakeTracker(
        TrackerId.ANILIST,
        entry = RemoteEntry("1", Status.CURRENT, progress = 0, updatedAt = NOW),
      )
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.ANILIST to anilist),
        tokens = tokens,
      )
    // The add reads the entry (progress 0) and confirms it: nothing owed, one `LOCAL` row.
    repository.addItem(
      itemId = "ahead",
      title = "Ahead",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(tracker = TrackerId.ANILIST, remoteId = "1")),
    )
    assertEquals(1, database.hakoDao().activityLog().size)

    // The tracker moves ahead; the pull adopts it (rule 6) and appends the one `REMOTE_PULL` row.
    anilist.entry = RemoteEntry("1", Status.CURRENT, progress = 2, updatedAt = NOW.plusSeconds(60))
    repository.pull(NOW.plusSeconds(120))

    val rows = database.hakoDao().activityLog().map { it.toModel() }
    assertEquals(2, rows.size)
    val pulled = rows.last()
    assertEquals(ActivitySource.REMOTE_PULL, pulled.source)
    assertEquals("ahead", pulled.itemId)
    assertEquals(0, pulled.previousProgress)
    assertEquals(2, pulled.newProgress)
    assertEquals(2, pulled.delta)

    // A second pull that changes nothing appends nothing.
    repository.pull(NOW.plusSeconds(240))
    assertEquals(2, database.hakoDao().activityLog().size)
  }

  /**
   * A pull that advances the item's *status* appends its one `REMOTE_PULL` row too (rule 13): the
   * remote change is newer than the local one, so rule 7 adopts it and the row carries both
   * statuses and the progress the same pull brought.
   */
  @Test
  fun aPullThatAdvancesStatusAppendsOneRemoteRow() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "token-anilist")
    val anilist =
      FakeTracker(
        TrackerId.ANILIST,
        entry = RemoteEntry("1", Status.CURRENT, progress = 0, updatedAt = NOW),
      )
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.ANILIST to anilist),
        tokens = tokens,
      )
    repository.addItem(
      itemId = "adopted",
      title = "Adopted",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(tracker = TrackerId.ANILIST, remoteId = "1")),
    )
    assertEquals(1, database.hakoDao().activityLog().size)

    // The tracker marks it completed after the owner's last edit, so rule 7 adopts the status.
    anilist.entry = RemoteEntry("1", Status.COMPLETED, progress = 3, updatedAt = NOW.plusSeconds(60))
    repository.pull(NOW.plusSeconds(120))

    val rows = database.hakoDao().activityLog().map { it.toModel() }
    assertEquals(2, rows.size)
    val pulled = rows.last()
    assertEquals(ActivitySource.REMOTE_PULL, pulled.source)
    assertEquals("adopted", pulled.itemId)
    assertEquals(Status.CURRENT, pulled.previousStatus)
    assertEquals(0, pulled.previousProgress)
    assertEquals(Status.COMPLETED, pulled.newStatus)
    assertEquals(3, pulled.newProgress)
    assertEquals(3, pulled.delta)
  }

  /**
   * A downward *Correct progress* appends a `CORRECTION` row with its negative delta (rule 13): the
   * row names its action, so Stats' `via <Plugin>`-style source badges read the truth.
   */
  @Test
  fun aDownwardCorrectProgressAppendsACorrectionRow() = runTest {
    val repository = newRepository(database, scheduler)
    repository.addItem(
      itemId = "corrected",
      title = "Corrected",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = emptyList(),
    )
    repository.increment("corrected")

    // The Correct dialog routes through `repository.log(..., exact = true)`.
    repository.log("corrected", progress = 0, exact = true)

    val rows = database.hakoDao().activityLog().map { it.toModel() }
    assertEquals(3, rows.size)
    val correction = rows.last()
    assertEquals(ActivitySource.CORRECTION, correction.source)
    assertEquals(1, correction.previousProgress)
    assertEquals(0, correction.newProgress)
    assertEquals(-1, correction.delta)
  }

  /** A bulk import appends zero rows, however many titles arrive (rule 13). */
  @Test
  fun anImportAppendsNothing() = runTest {
    val repository = newRepository(database, scheduler)

    repository.importItem(
      itemId = "imported",
      title = "Imported",
      kind = Kind.BOOK,
      status = Status.COMPLETED,
      progress = 300,
      total = 300,
      links = listOf(Link(tracker = TrackerId.HARDCOVER, remoteId = "5")),
    )

    assertEquals(0, database.hakoDao().activityLog().size)
  }

  /** A drain that only writes appends nothing: the write is the tracker's, not an advance. */
  @Test
  fun aDrainThatOnlyWritesAppendsNothing() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "token-anilist")
    val anilist =
      FakeTracker(
        TrackerId.ANILIST,
        entry = RemoteEntry("9", Status.PLANNING, progress = 0, updatedAt = NOW),
      )
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.ANILIST to anilist),
        tokens = tokens,
      )
    repository.addItem(
      itemId = "written",
      title = "Written",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(tracker = TrackerId.ANILIST, remoteId = "9")),
    )
    repository.increment("written")
    assertEquals(2, database.hakoDao().activityLog().size)

    val drained = repository.drain()

    assertEquals(2, database.hakoDao().activityLog().size)
    // The drain really wrote, so its silence in the log is rule 13 and not a dead code path.
    assertEquals(listOf(Triple(TrackerId.ANILIST, Status.CURRENT, 1)), anilist.writes)
    assertNull(drained.item("written")!!.links.first().owed)
  }

  /**
   * AC-67's read: the whole log arrives newest first, and the Detail page reads one item's slice,
   * also newest first — the last-written row leads, the first add trails.
   */
  @Test
  fun theLogReadsNewestFirstAndTheDetailSliceReadsOneItem() = runTest {
    val repository = newRepository(database, scheduler)
    repository.addItem("first", "First", Kind.ANIME, Status.CURRENT, 12, emptyList())
    repository.increment("first")
    repository.addItem("second", "Second", Kind.BOOK, Status.CURRENT, null, emptyList())
    repository.log("second", progress = 3)

    val all = repository.activityLog().first()

    assertEquals(listOf("second", "second", "first", "first"), all.map { it.itemId })
    assertEquals(3, all.first().newProgress)
    assertEquals(0, all.last().newProgress)

    val slice = repository.itemActivity("first").first()

    assertEquals(listOf("first", "first"), slice.map { it.itemId })
    assertEquals(1, slice.first().newProgress)
  }

  /** Removing an item keeps its historical rows (rule 13). */
  @Test
  fun removingAnItemKeepsItsHistoricalRows() = runTest {
    val repository = newRepository(database, scheduler)
    repository.addItem(
      itemId = "gone",
      title = "Gone",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = null,
      links = emptyList(),
    )
    repository.increment("gone")

    repository.update { state -> state.copy(items = state.items.filterNot { it.id == "gone" }) }

    val rows = database.hakoDao().activityLog()
    assertEquals(2, rows.size)
    assertEquals(listOf("gone", "gone"), rows.map { it.itemId })
    assertTrue(rows.all { it.toModel().source == ActivitySource.LOCAL })
  }
}
