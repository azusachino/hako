package com.azusachino.hako.data

import android.content.Context
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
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

  /**
   * Rule 13's title snapshots through the wiring: the rows a repository action appends carry the
   * names and the stored display title the item had when the action ran — read from the rows the
   * same transaction wrote, because an add's display data is written beside the save, after the
   * engine's state was built. A row keeps naming the work once the item is renamed, removed, or
   * lost (the owner's 02:00 add read "(untitled)" while its row carried no names at all).
   */
  @Test
  fun anAddAppendsItsRowWithTheNamesAndStoredTitleTheItemHadWhenItRan() = runTest {
    val repository = newRepository(database, scheduler)
    repository.addItem(
      itemId = "an-item",
      title = "Frieren",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = null,
      links = emptyList(),
      titles = Titles(original = "葬送のフリーレン", english = "Frieren: Beyond Journey's End"),
    )

    val row = database.hakoDao().activityLog().single()
    assertEquals(
      Titles(original = "葬送のフリーレン", english = "Frieren: Beyond Journey's End"),
      row.itemTitles,
    )
    assertEquals("Frieren", row.itemTitle)
  }

  /** An imported item carries no names per language; its row still names it by its stored title. */
  @Test
  fun aLogOnAnImportedItemNamesItFromItsStoredTitle() = runTest {
    val repository = newRepository(database, scheduler)
    repository.importItem(
      itemId = "an-import",
      title = "Imported Work",
      kind = Kind.BOOK,
      status = Status.CURRENT,
      progress = 10,
      total = null,
      links = emptyList(),
    )

    repository.increment("an-import")

    // The import itself appends nothing (rule 13), so the increment's row is the only one.
    val row = database.hakoDao().activityLog().single()
    assertEquals("an-import", row.itemId)
    assertEquals("Imported Work", row.itemTitle)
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
    anilist.entry =
      RemoteEntry("1", Status.COMPLETED, progress = 3, updatedAt = NOW.plusSeconds(60))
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

  /**
   * Rule 13's Undo (AC-62): after a `+1`, one call restores the item's prior status and progress,
   * gives the link back the owed write the prior state owes (rule 2 recomputed against what the
   * tracker last confirmed), and deletes the `+1`'s transient row — the add's older row standing
   * untouched.
   */
  @Test
  fun anUndoAfterAPlusOneRestoresThePriorStateAndDeletesOnlyItsRow() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "token-anilist")
    // The tracker is behind: the add owes it the initial write, which is the prior state the
    // undo has to bring back — not a blank.
    val anilist =
      FakeTracker(
        TrackerId.ANILIST,
        entry = RemoteEntry("1", Status.PLANNING, progress = 0, updatedAt = NOW),
      )
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.ANILIST to anilist),
        tokens = tokens,
      )
    repository.addItem(
      itemId = "undone",
      title = "Undone",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(tracker = TrackerId.ANILIST, remoteId = "1")),
    )
    val addRow = database.hakoDao().activityLog().single()
    repository.increment("undone")
    assertEquals(
      Status.CURRENT,
      repository.state().item("undone")!!.link(TrackerId.ANILIST)!!.owed!!.status,
    )
    assertEquals(1, repository.state().item("undone")!!.link(TrackerId.ANILIST)!!.owed!!.progress)

    val restored = repository.undoLastLog("undone")

    assertEquals(Status.CURRENT, restored!!.status)
    assertEquals(0, restored.progress)
    val owed = restored.link(TrackerId.ANILIST)!!.owed!!
    assertEquals("the prior owed write, rule 2 recomputed", Status.CURRENT, owed.status)
    assertEquals(0, owed.progress)
    assertEquals(
      "the transient row is gone, the add's older row stands",
      addRow.id,
      database.hakoDao().activityLog().single().id,
    )
  }

  /** The Undo reaches a `Finish` too: the completion rule 5 applied comes back off the item. */
  @Test
  fun anUndoAfterAFinishRestoresThePriorStatus() = runTest {
    val repository = newRepository(database, scheduler)
    repository.addItem("done", "Done", Kind.ANIME, Status.CURRENT, 2, emptyList())
    repository.increment("done")
    repository.increment("done") // reaches the known total, so rule 5 completes the item
    val finish = database.hakoDao().activityLog().last()
    assertEquals(Status.COMPLETED, finish.toModel().newStatus)

    val restored = repository.undoLastLog("done")

    assertEquals(Status.CURRENT, restored!!.status)
    assertEquals(1, restored.progress)
    assertEquals(
      "the Finish's row is gone; the add's and the +1's rows stand",
      2,
      database.hakoDao().activityLog().size,
    )
  }

  /**
   * The row is transient only while the item still stands where the action left it: once a pull has
   * moved the item on, the Undo answers `null` and changes nothing — restoring the prior state
   * would clobber the pull's rule 6 adoption.
   */
  @Test
  fun anUndoLeavesTheLogAloneOnceTheItemHasMovedOn() = runTest {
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
      itemId = "moved",
      title = "Moved",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(tracker = TrackerId.ANILIST, remoteId = "1")),
    )
    repository.increment("moved")
    assertEquals(2, database.hakoDao().activityLog().size)

    anilist.entry = RemoteEntry("1", Status.CURRENT, progress = 4, updatedAt = NOW.plusSeconds(60))
    repository.pull(NOW.plusSeconds(120))
    assertEquals(4, repository.state().item("moved")!!.progress)

    val undone = repository.undoLastLog("moved")

    assertNull(undone)
    assertEquals("the pull's adoption stands", 4, repository.state().item("moved")!!.progress)
    assertEquals(
      "add, +1 and `REMOTE_PULL` rows all stand",
      3,
      database.hakoDao().activityLog().size,
    )
  }
}
