package com.azusachino.hako.data

import android.content.Context
import androidx.room3.withWriteTransaction
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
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
 * AC-79 (repository half): one pull reads each enabled, signed-in tracker's collection at most once
 * per kind, sharing that one snapshot between the merge (rules 6 to 9) and Rule 14, and keeps
 * stored display data intact when a collection reading omits a cover or title.
 */
@RunWith(RobolectricTestRunner::class)
class PullCollectionTest {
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

  @Test
  fun onePullReadsEachCollectionOncePerKindForBothMergeAndRule14() = runTest {
    val tokens = newTokenStore(context).apply { save(TrackerId.BANGUMI, "token-bangumi") }
    val animeEntries =
      listOf(
        RemoteEntry(
          "b1",
          Status.CURRENT,
          progress = 5,
          updatedAt = NOW.plusSeconds(60),
          title = "A1",
        ),
        RemoteEntry(
          "b2",
          Status.CURRENT,
          progress = 6,
          updatedAt = NOW.plusSeconds(60),
          title = "A2",
        ),
        RemoteEntry(
          "b3",
          Status.CURRENT,
          progress = 7,
          updatedAt = NOW.plusSeconds(60),
          title = "A3",
        ),
        RemoteEntry(
          "b4",
          Status.CURRENT,
          progress = 2,
          updatedAt = NOW.plusSeconds(60),
          title = "New Work",
        ),
      )
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        collectionByKind =
          mapOf(Kind.ANIME to animeEntries, Kind.MANGA to emptyList(), Kind.BOOK to emptyList()),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.BANGUMI to bangumi), tokens)

    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(
          (1..3).map { n ->
            ItemEntity("item-$n", "A$n", Kind.ANIME, Status.CURRENT, 1, 12, NOW)
          },
        )
      database
        .hakoDao()
        .insertLinks(
          (1..3).map { n ->
            LinkEntity(
              itemId = "item-$n",
              tracker = TrackerId.BANGUMI,
              remoteId = "b$n",
              offset = 0,
              missing = false,
              confirmed = RemoteEntry("b$n", Status.CURRENT, progress = 1, updatedAt = NOW),
            )
          },
        )
    }

    repository.pull(NOW.plusSeconds(120))

    assertEquals(0, bangumi.calls.count { it == "read" })
    assertEquals(listOf(Kind.ANIME, Kind.MANGA, Kind.BOOK), bangumi.collectionKinds)
    val state = repository.state()
    assertEquals(5, state.item("item-1")!!.progress)
    assertEquals(6, state.item("item-2")!!.progress)
    assertEquals(7, state.item("item-3")!!.progress)
    val founded = state.items.firstOrNull { it.link(TrackerId.BANGUMI)?.remoteId == "b4" }
    assertNotNull("Rule 14 founded the unlinked entry from the same snapshot", founded)
    assertEquals(2, founded!!.progress)
  }

  @Test
  fun aPullPreservesDisplayDataWhenCollectionReadingOmitsCoverOrTitles() = runTest {
    val tokens = newTokenStore(context).apply { save(TrackerId.BANGUMI, "token-bangumi") }
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        collectionByKind =
          mapOf(
            Kind.ANIME to
              listOf(
                RemoteEntry("b1", Status.CURRENT, progress = 4, updatedAt = NOW.plusSeconds(60)),
              ),
            Kind.MANGA to emptyList(),
            Kind.BOOK to emptyList(),
          ),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.BANGUMI to bangumi), tokens)

    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(
          listOf(ItemEntity("item-1", "Work", Kind.ANIME, Status.CURRENT, 1, 12, NOW)),
        )
      database
        .hakoDao()
        .insertLinks(
          listOf(
            LinkEntity(
              itemId = "item-1",
              tracker = TrackerId.BANGUMI,
              remoteId = "b1",
              offset = 0,
              missing = false,
              confirmed =
                RemoteEntry(
                  "b1",
                  Status.CURRENT,
                  progress = 1,
                  updatedAt = NOW,
                  coverUrl = "https://example.invalid/cover.jpg",
                  titles = Titles(original = "原題", localized = "中文名"),
                ),
            ),
          ),
        )
    }

    repository.pull(NOW.plusSeconds(120))

    val confirmed = repository.state().item("item-1")!!.link(TrackerId.BANGUMI)!!.confirmed!!
    assertEquals(4, confirmed.progress)
    assertEquals("https://example.invalid/cover.jpg", confirmed.coverUrl)
    assertEquals(Titles(original = "原題", localized = "中文名"), confirmed.titles)
  }
}
