package com.azusachino.hako.triage

import android.content.Context
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.InboxEntity
import com.azusachino.hako.data.ItemEntity
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.data.newTokenStore
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-69 from the sheet's side: the open entries the pull inboxed are what the state carries — the
 * entry's name, its pulled state and the same-kind items with a free slot for its plugin — and the
 * three answers act through the repository: `Link to…` (`linkInboxEntry`), `Add to Collection`
 * (`newItemFromInbox`) and `Ignore` (`ignoreInboxEntry`), each removing the entry from the open
 * list. One entry per pull, on a fake tracker, with no other network in the test.
 */
@RunWith(RobolectricTestRunner::class)
class TriageSheetPresenterTest {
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
   * One anime entry no guard could place — rule 14 found no unique target for it, and the owner's
   * auto-import reviews only the ambiguous — in the open row the pull leaves, carrying what the
   * pull stored: the tracker's own localized title, the cover and the names beside it. Beside it
   * sits one same-kind item with a free slot for the plugin, the entry's `Link to…` target. The
   * tracker still holds the entry, so a later pull meets it again behind the ignored mark.
   */
  private suspend fun pulledRepository(): HakoRepository {
    database
      .hakoDao()
      .insertItems(
        listOf(
          ItemEntity(
            id = "a1",
            title = "Alpha",
            kind = Kind.ANIME,
            status = Status.CURRENT,
            progress = 0,
            total = 12,
            statusChangedAt = NOW,
          ),
        ),
      )
    database
      .hakoDao()
      .insertInbox(
        listOf(
          InboxEntity(
            tracker = TrackerId.ANILIST,
            remoteId = "2002",
            // The pull's own title is the localized one — what Bangumi's mapping sends — and the
            // names
            // beside it carry the native one, so the sheet's row proves the native name leads.
            title = "迷えた作品",
            kind = Kind.ANIME,
            status = Status.PLANNING,
            progress = 3,
            updatedAt = NOW,
            ignored = false,
            coverUrl = "https://example.test/2002.jpg",
            titles = Titles(original = "Stray Entry", localized = "迷えた作品", english = "The Stray"),
          ),
        ),
      )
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
              3,
              NOW,
              title = "迷えた作品",
              coverUrl = "https://example.test/2002.jpg",
              titles = Titles(original = "Stray Entry", localized = "迷えた作品", english = "The Stray"),
            ),
          ),
      )
    return newRepository(database, scheduler, mapOf(TrackerId.ANILIST to aniList), tokens)
  }

  /** AC-69: the sheet reads the open entries with their covers, names, state and link targets. */
  @Test
  fun theEntriesCarryTheirNamesStateAndTargets() = runTest {
    TriageSheetPresenter(pulledRepository()).test {
      val state = awaitState { it.entries.isNotEmpty() }
      val entry = state.entries.single()

      assertEquals("Stray Entry", entry.title)
      // AC-69: the cover and names the pull stored reach the sheet's rows.
      assertEquals("https://example.test/2002.jpg", entry.coverUrl)
      assertEquals(
        Titles(original = "Stray Entry", localized = "迷えた作品", english = "The Stray"),
        entry.titles,
      )
      assertEquals(TrackerId.ANILIST, entry.tracker)
      assertEquals("2002", entry.remoteId)
      assertEquals(Kind.ANIME, entry.kind)
      assertEquals(Status.PLANNING, entry.status)
      assertEquals(3, entry.progress)
      assertEquals(listOf("a1"), entry.targets.map { it.itemId })
      assertEquals(listOf("Alpha"), entry.targets.map { it.title })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-69: `Link to…` binds the entry to the chosen item and empties the open list. */
  @Test
  fun linkActsOnTheChosenEntryAndLeavesTheOpenList() = runTest {
    val repository = pulledRepository()

    TriageSheetPresenter(repository).test {
      awaitState { it.entries.isNotEmpty() }
        .eventSink(TriageSheet.Event.Link(TrackerId.ANILIST, "2002", "a1"))

      awaitState { it.entries.isEmpty() }

      assertNotNull(repository.state().item("a1")!!.link(TrackerId.ANILIST))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-69: `Add to Collection` makes the entry its own item and empties the open list. */
  @Test
  fun addToCollectionMakesTheEntryItsOwnItemAndLeavesTheOpenList() = runTest {
    val repository = pulledRepository()

    TriageSheetPresenter(repository).test {
      awaitState { it.entries.isNotEmpty() }
        .eventSink(TriageSheet.Event.Add(TrackerId.ANILIST, "2002"))

      awaitState { it.entries.isEmpty() }

      val made = repository.state().items.singleOrNull { it.id != "a1" }
      assertNotNull(made)
      assertEquals(Status.PLANNING, made!!.status)
      assertEquals("Stray Entry", repository.library().first().title(made.id))
      assertNotNull(made.link(TrackerId.ANILIST))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-69: `Ignore` empties the open list and the next pull leaves the entry alone — the row stays
   * marked, which is rule 14's third guard.
   */
  @Test
  fun ignoreRemovesTheEntryFromTheOpenListAndTheNextPullLeavesItOut() = runTest {
    val repository = pulledRepository()

    TriageSheetPresenter(repository).test {
      awaitState { it.entries.isNotEmpty() }
        .eventSink(TriageSheet.Event.Ignore(TrackerId.ANILIST, "2002"))

      awaitState { it.entries.isEmpty() }

      assertTrue(repository.inbox().first().isEmpty())

      // The next pull reads the tracker again; guard 3 keeps the ignored entry out.
      repository.pull()

      assertTrue(repository.inbox().first().isEmpty())
      assertNull(repository.state().item("a1")!!.link(TrackerId.ANILIST))
      cancelAndIgnoreRemainingEvents()
    }
  }

  private suspend fun CircuitReceiveTurbine<TriageSheet.State>.awaitState(
    predicate: (TriageSheet.State) -> Boolean,
  ): TriageSheet.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }
}
