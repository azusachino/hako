package com.azusachino.hako.data

import android.content.Context
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-69's read half: the cover and names the pull stores with an inbox row (slice 4b's storage half
 * is `Rule14PullTest`) are what the repository's inbox read model carries back, so TriageSheet
 * draws the row the tracker sent, not a placeholder for it. The rows are what the owner's
 * auto-import still leaves the pull: ambiguous entries — two shelf items already carry the name —
 * and the read is the `Flow` the sheet observes, with the ignored rows the DAO's query leaves out.
 */
@RunWith(RobolectricTestRunner::class)
class InboxReadTest {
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
   * Two items the entry matches, so guard 5 finds no unique target — the ambiguity that still
   * inboxes, with everything the entry carried stored on the row.
   */
  private suspend fun seedTheTwins(title: String) {
    database
      .hakoDao()
      .insertItems(
        listOf(
          ItemEntity(
            id = "twin-1",
            title = title,
            kind = Kind.ANIME,
            status = Status.PLANNING,
            progress = 0,
            total = null,
            statusChangedAt = NOW,
            titles = Titles(original = title),
          ),
          ItemEntity(
            id = "twin-2",
            title = title,
            kind = Kind.ANIME,
            status = Status.PLANNING,
            progress = 0,
            total = null,
            statusChangedAt = NOW,
            titles = Titles(original = title),
          ),
        ),
      )
  }

  private suspend fun pulledRepository(): HakoRepository {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "anilist-token")
    val aniList =
      FakeTracker(
        TrackerId.ANILIST,
        collectionEntries =
          listOf(
            RemoteEntry(
              "2002",
              Status.PLANNING,
              progress = 0,
              updatedAt = NOW,
              title = "Stray Entry",
              coverUrl = "https://example.test/2002.jpg",
              titles =
                Titles(
                  original = "Stray Entry",
                  localized = "迷えた作品",
                  romaji = "Stray Entry",
                  english = "The Stray",
                ),
            ),
          ),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.ANILIST to aniList), tokens)
    seedTheTwins("Stray Entry")
    repository.pull()
    return repository
  }

  /** An inbox row pulled with a cover and names reads back with both, through the read model. */
  @Test
  fun anInboxRowWithACoverAndTitlesReadsBackWithBoth() = runTest {
    val repository = pulledRepository()

    val row = repository.inbox().first().single()

    assertEquals(TrackerId.ANILIST, row.tracker)
    assertEquals("2002", row.remoteId)
    assertEquals("https://example.test/2002.jpg", row.coverUrl)
    assertEquals(
      Titles(
        original = "Stray Entry",
        localized = "迷えた作品",
        romaji = "Stray Entry",
        english = "The Stray",
      ),
      row.titles,
    )
  }

  /**
   * A row the tracker sent no display data for reads back without a cover and without any name —
   * the pull stores the entry's empty `Titles()` verbatim, and the sheet draws nothing from it.
   */
  @Test
  fun anInboxRowWithNoDisplayDataReadsBackWithoutAnyNames() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "anilist-token")
    val aniList =
      FakeTracker(
        TrackerId.ANILIST,
        collectionEntries =
          listOf(RemoteEntry("2003", Status.PLANNING, 0, NOW, title = "Bare Entry")),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.ANILIST to aniList), tokens)
    seedTheTwins("Bare Entry")
    repository.pull()

    val row = repository.inbox().first().single()

    assertEquals("Bare Entry", row.title)
    assertEquals(null, row.coverUrl)
    assertEquals(Titles(), row.titles)
  }
}
