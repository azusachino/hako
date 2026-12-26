package com.azusachino.hako.data

import android.content.Context
import com.azusachino.hako.core.backup.BackupCodec
import com.azusachino.hako.core.backup.BackupRead
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Rule 15 through Room and a real pull: two imports of one work, merged, split and restored. */
@RunWith(RobolectricTestRunner::class)
class MergeDuplicatesTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private val scheduler = FakeScheduler()
  private val bangumi = tracker(TrackerId.BANGUMI, "b1", "追放された（１）", localized = "被放逐")
  private val aniList = tracker(TrackerId.ANILIST, "a1", "追放された(1)", english = "Exiled")

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
  }

  @After fun tearDown() = database.close()

  @Test
  fun aMergedPairIsOneItemAndTheNextPullWritesNothing() = runTest {
    val repository = pulled()
    val work = repository.duplicates().first().single()
    assertEquals(TrackerId.BANGUMI, work.keep.links.single().tracker)

    assertEquals(1, repository.mergeDuplicates(listOf(work.found)))

    val before = repository.state()
    val item = before.items.single()
    assertEquals(2, item.links.size)
    assertEquals("被放逐" to "Exiled", item.titles.localized to item.titles.english)
    assertTrue(repository.isMerged(item.id).first())

    val after = repository.pull(NOW.plusSeconds(60))

    assertEquals(before, after)
    assertTrue(bangumi.writes.isEmpty() && aniList.writes.isEmpty())
    assertTrue(repository.duplicates().first().isEmpty())
  }

  @Test
  fun aPairThatChangedSinceTheOwnerSawItIsSkipped() = runTest {
    val repository = pulled()
    val seen = repository.duplicates().first().single().found
    repository.log(seen.keepId, progress = 9)

    assertEquals(0, repository.mergeDuplicates(listOf(seen)))
    assertEquals(2, repository.state().items.size)
  }

  @Test
  fun aSplitBringsBothItemsBackAndTheyStayApart() = runTest {
    val repository = pulled()
    val seen = repository.duplicates().first().single().found
    // The other item has history of its own, which has to go with it and come back.
    repository.log(seen.dropId, status = Status.PAUSED)
    repository.log(seen.dropId, status = Status.CURRENT)
    repository.save(
      repository.state().let { state ->
        state.copy(
          items = state.items.map { i -> i.copy(links = i.links.map { it.copy(owed = null) }) },
        )
      },
    )
    val before = library(repository)
    val history = repository.itemActivity(seen.dropId).first()
    assertEquals(2, history.size)

    assertEquals(1, repository.mergeDuplicates(listOf(seen)))
    assertEquals(2, repository.itemActivity(seen.keepId).first().size)
    scheduler.drains.clear()
    repository.split(seen.keepId)

    assertEquals(before, library(repository))
    assertEquals(history, repository.itemActivity(seen.dropId).first())
    assertTrue("nothing reached a tracker, so nothing is owed", scheduler.drains.isEmpty())
    assertFalse(repository.isMerged(seen.keepId).first())
    assertTrue(repository.duplicates().first().isEmpty())
    repository.pull(NOW.plusSeconds(60))
    assertEquals(2, repository.state().items.size)
  }

  @Test
  fun anItemThatTookInTwoOthersSplitsNewestFirst() = runTest {
    val repository = newRepository(database, scheduler)
    fun item(id: String, tracker: TrackerId) =
      Item(
        id = id,
        kind = Kind.BOOK,
        status = Status.CURRENT,
        progress = 3,
        statusChangedAt = NOW,
        links =
          listOf(
            Link(
              tracker,
              "r-$id",
              confirmed = RemoteEntry("r-$id", Status.CURRENT, 3, NOW, "Exiled"),
            ),
          ),
      )
    // Kinds only matter for which trackers a real pull reads; three links need three trackers.
    val one = item("b", TrackerId.BANGUMI)
    val two = item("a", TrackerId.ANILIST)
    val three = item("h", TrackerId.HARDCOVER)
    repository.save(SyncState(items = listOf(one, two)))
    repository.mergeDuplicates(listOf(repository.duplicates().first().single().found))
    repository.save(repository.state().let { it.copy(items = it.items + three) })
    repository.mergeDuplicates(listOf(repository.duplicates().first().single().found))
    assertEquals(3, repository.state().items.single().links.size)

    repository.split("b")
    assertEquals(
      mapOf("b" to 2, "h" to 1),
      repository.state().items.associate { it.id to it.links.size },
    )
    assertTrue(repository.isMerged("b").first())

    repository.split("b")
    assertEquals(setOf(one, two, three), repository.state().items.toSet())
    assertFalse(repository.isMerged("b").first())
  }

  @Test
  fun aPairCalledDifferentIsNotOfferedAgain() = runTest {
    val repository = pulled()

    repository.markDifferent(repository.duplicates().first().single().found.pair)

    assertTrue(repository.duplicates().first().isEmpty())
  }

  @Test
  fun aBackupCarriesTheMergeSoARestoredLibraryCanStillSplit() = runTest {
    val repository = pulled()
    val seen = repository.duplicates().first().single().found
    val before = library(repository)
    repository.mergeDuplicates(listOf(seen))
    val text = BackupCodec.encode(BackupLibrary(database, FakeSettingsStore()).capture(NOW))

    val other = newDatabase(context)
    try {
      val document = (BackupCodec.decode(text) as BackupRead.Accepted).document
      BackupLibrary(other, FakeSettingsStore()).restore(document)
      val restored = newRepository(other, scheduler)
      restored.split(seen.keepId)

      assertEquals(before, library(restored))
      assertTrue(restored.duplicates().first().isEmpty())
    } finally {
      other.close()
    }
  }

  private suspend fun library(repository: HakoRepository) =
    repository.library().first().let { read -> read.items.toSet() to read.storedTitles }

  /** Both collections imported by a pull, the way the owner's library got its duplicates. */
  private suspend fun pulled(): HakoRepository {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    tokens.save(TrackerId.ANILIST, "token-anilist")
    val trackers = mapOf(TrackerId.BANGUMI to bangumi, TrackerId.ANILIST to aniList)
    val repository = newRepository(database, scheduler, trackers, tokens)
    repository.pull(NOW)
    assertEquals(2, repository.state().items.size)
    return repository
  }

  private fun tracker(
    id: TrackerId,
    remoteId: String,
    name: String,
    localized: String? = null,
    english: String? = null,
  ): FakeTracker {
    val titles = Titles(original = name, localized = localized, english = english)
    val entry = RemoteEntry(remoteId, Status.CURRENT, 3, NOW, name, titles = titles, total = 12)
    return FakeTracker(
      id,
      entry = entry,
      collectionByKind =
        mapOf(
          Kind.ANIME to listOf(entry),
          Kind.MANGA to emptyList(),
          Kind.BOOK to emptyList(),
        ),
    )
  }
}
