package com.azusachino.hako.data

import android.content.Context
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-74's #1: `library()` emits atomic snapshots. A multi-table write — a `+1` rewrites the item's
 * row, its links and their owed writes inside one transaction — is **one** emission, and that
 * emission is the post-commit state whole. A `combine` of three table flows would emit a frame
 * where the item already reads progress 6 while its link still carries none of it (a pending write
 * beside the stale progress), which is the frame this test refuses to see.
 */
@RunWith(RobolectricTestRunner::class)
class LibrarySnapshotEmissionTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var repository: HakoRepository
  private lateinit var scheduler: FakeScheduler

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    scheduler = FakeScheduler()
    repository = newRepository(database, scheduler)
  }

  @After
  fun tearDown() {
    database.close()
  }

  /** A `+1` (item row + its link + its owed write) arrives as one consistent emission. */
  @Test
  fun aPlusOneEmitsOneConsistentSnapshotAndNeverAHalfAppliedOne() = runTest {
    repository.addItem(
      itemId = "an-item",
      title = "A Work",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(tracker = TrackerId.ANILIST, remoteId = "21")),
    )

    val emissions = mutableListOf<Library>()
    val firstSeen = CompletableDeferred<Unit>()
    val observer =
      launch(Dispatchers.Unconfined) {
        repository.library().take(2).collect { frame ->
          emissions += frame
          firstSeen.complete(Unit)
        }
      }
    // The first emission is the library as the add left it, before anything is logged. Awaiting
    // the observer's own first frame — instead of racing it with a second collector's `first()`
    // — pins the checkpoint: the observer's and `first()`'s initial Room queries answered on the
    // query executor in either order, and the checkpoint once read 0 (the flaky interleaving).
    firstSeen.await()
    assertEquals(1, emissions.size)

    repository.increment("an-item")
    observer.join()

    // Exactly one further emission: the write was one transaction, not one per table.
    assertEquals("a multi-table write must be one emission, was $emissions", 2, emissions.size)
    val after = emissions.last()
    val item = after.item("an-item")
    assertNotNull(item)
    assertEquals(1, item!!.progress)
    assertEquals(1, item.links.size)
    // The snapshot is the post-commit state whole: the pending write and the progress it serves
    // are in the same frame, never pending beside the stale progress.
    assertNotNull(
      "the +1's owed write is in the same emission as the new progress",
      item.links.first().owed,
    )
    assertEquals(Status.CURRENT, item.links.first().owed!!.status)
    assertEquals(1, item.links.first().owed!!.progress)
    assertEquals("A Work", after.title("an-item"))
  }

  /** Two items' writes in one transaction arrive together, still one emission per write. */
  @Test
  fun aLogActionOnOneItemLeavesTheOtherUnchangedInTheSameSnapshot() = runTest {
    repository.addItem(
      itemId = "first",
      title = "First",
      kind = Kind.MANGA,
      status = Status.CURRENT,
      total = 4,
      links = listOf(Link(tracker = TrackerId.BANGUMI, remoteId = "9001")),
    )
    repository.addItem(
      itemId = "second",
      title = "Second",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 8,
      links = listOf(Link(tracker = TrackerId.ANILIST, remoteId = "77")),
    )

    val before = repository.library().first()
    assertEquals(2, before.items.size)

    val after = repository.log("first", progress = 2)

    assertEquals(2, after.items.size)
    assertEquals(2, after.item("first")!!.progress)
    assertEquals(0, after.item("second")!!.progress)
    assertEquals(
      "the untouched item keeps its own owed-write state",
      0,
      after.item("second")!!.links.first().owed?.progress ?: 0,
    )
    assertEquals(Status.CURRENT, after.item("second")!!.status)
  }

  /**
   * The reads the screens make — an item with no links at all — round-trip through the snapshot.
   */
  @Test
  fun aZeroLinkItemObservesThroughTheSameSnapshot() = runTest {
    repository.addItem(
      itemId = "local-only",
      title = "Local Only",
      kind = Kind.BOOK,
      status = Status.PLANNING,
      total = null,
      links = emptyList(),
    )

    val library = repository.library().first()

    assertEquals(listOf("local-only"), library.items.map { it.id })
    assertEquals(emptyList<Link>(), library.item("local-only")!!.links)
    assertEquals("Local Only", library.title("local-only"))
  }
}
