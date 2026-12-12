package com.azusachino.hako.home

import android.content.Context
import com.azusachino.hako.accounts.AccountsScreen
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.LinkSync
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.data.newTokenStore
import com.azusachino.hako.item.ItemScreen
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-9 to AC-12 and AC-14 from the list's side: which items the screen lists, what +1 does to them,
 * where each tap navigates, and that a pull runs on app start and on pull-to-refresh.
 */
@RunWith(RobolectricTestRunner::class)
class HomePresenterTest {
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

  /** No tracker is wired and no token is stored: every test here runs without a network. */
  private fun repository(): HakoRepository = newRepository(database, scheduler)

  @Test
  fun presenterReturnsInitialState() = runTest {
    presenter(repository()).test {
      assertEquals("hako", awaitItem().title)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** Settings → Accounts goes through Circuit's [com.slack.circuit.runtime.Navigator]. */
  @Test
  fun openAccountsNavigatesToTheAccountsScreen() = runTest {
    val navigator = FakeNavigator(HomeScreen)
    HomePresenter(navigator, repository(), scheduler).test {
      awaitItem().eventSink(HomeScreen.Event.OpenAccounts)

      assertEquals(AccountsScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-5 to AC-8: Home links to Add, through the same navigator. */
  @Test
  fun openAddNavigatesToTheAddScreen() = runTest {
    val navigator = FakeNavigator(HomeScreen)
    HomePresenter(navigator, repository(), scheduler).test {
      awaitItem().eventSink(HomeScreen.Event.OpenAdd)

      assertEquals(AddScreen(), navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-9 to AC-12: a row opens the item's own screen. */
  @Test
  fun openItemNavigatesToTheItemScreen() = runTest {
    val repository = repository()
    add(repository, "a1", "First Title", Status.CURRENT, total = 12)
    val navigator = FakeNavigator(HomeScreen)
    HomePresenter(navigator, repository, scheduler).test {
      val state = awaitState { it.items.isNotEmpty() }
      state.eventSink(HomeScreen.Event.OpenItem("a1"))

      assertEquals(ItemScreen("a1"), navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-9: only `current` items are listed, each with `n / total` or `n` when the total is unknown.
   */
  @Test
  fun theListShowsCurrentItemsWithTheirProgress() = runTest {
    val repository = repository()
    add(repository, "a1", "First Title", Status.CURRENT, total = 12, progress = 5)
    add(repository, "b1", "Second Title", Status.PAUSED, total = 30, progress = 3)
    add(repository, "c1", "Third Title", Status.CURRENT, total = null, progress = 7)

    presenter(repository).test {
      val state = awaitState { it.items.size == 2 }

      assertEquals(listOf("First Title", "Third Title"), state.items.map { it.title })
      assertEquals(listOf("5 / 12", "7"), state.items.map { it.progress })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-9 and rule 1: +1 shows at once, with no tracker reachable and no network. */
  @Test
  fun incrementUpdatesTheListAtOnceWithNoTrackerReachable() = runTest {
    val repository = repository()
    add(repository, "a1", "First Title", Status.CURRENT, total = 12, progress = 5)

    presenter(repository).test {
      awaitState { it.items.isNotEmpty() }.eventSink(HomeScreen.Event.Increment("a1"))

      val after = awaitState { it.items.single().progress == "6 / 12" }

      assertEquals("First Title", after.items.single().title)
      assertEquals(6, repository.state().item("a1")!!.progress)
      assertEquals(listOf(kotlin.time.Duration.ZERO), scheduler.drains)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-11 and rule 5: the +1 that reaches the total completes the item, so it leaves this list. */
  @Test
  fun reachingTheKnownTotalLeavesTheList() = runTest {
    val repository = repository()
    add(
      repository,
      "a1",
      "First Title",
      Status.CURRENT,
      total = 12,
      progress = 11,
      links = listOf(Link(TrackerId.BANGUMI, "remote-bangumi")),
    )

    presenter(repository).test {
      awaitState { it.items.isNotEmpty() }.eventSink(HomeScreen.Event.Increment("a1"))

      val after = awaitState { it.items.isEmpty() }

      assertTrue(after.items.isEmpty())
      assertEquals(Status.COMPLETED, repository.state().item("a1")!!.status)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-12: each row carries what every linked tracker last did. */
  @Test
  fun aRowCarriesEachTrackersState() = runTest {
    val repository = repository()
    add(
      repository,
      "a1",
      "First Title",
      Status.CURRENT,
      total = 12,
      progress = 5,
      links =
        listOf(
          Link(TrackerId.BANGUMI, "remote-bangumi"),
          Link(TrackerId.ANILIST, "remote-anilist"),
        ),
    )
    repository.increment("a1")

    presenter(repository).test {
      // Room's three observed tables settle in their own order, so the settled row is awaited.
      val row = awaitState { state ->
        state.items.isNotEmpty() &&
          state.items.single().trackers.all { it.state is LinkSync.Pending }
      }
        .items
        .single()

      assertEquals(
        listOf(TrackerId.BANGUMI, TrackerId.ANILIST),
        row.trackers.map { it.tracker },
      )
      assertTrue(row.trackers.all { it.state is LinkSync.Pending })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-14: the app opens on this screen, so opening it asks for one pull. */
  @Test
  fun appStartEnqueuesOnePull() = runTest {
    presenter(repository()).test {
      awaitItem()

      assertEquals(1, pullsAfter(1))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-14: pull-to-refresh asks for a second one-shot pull, through the same scheduler. */
  @Test
  fun pullToRefreshEnqueuesOnePull() = runTest {
    presenter(repository()).test {
      val events = awaitItem().eventSink
      assertEquals(1, pullsAfter(1))

      events(HomeScreen.Event.Refresh)

      assertEquals(2, pullsAfter(2))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-19 to AC-21: the import entry point is the home screen's own button. */
  @Test
  fun homeOpensTheImportAndTheInbox() = runTest {
    val repository = repository()
    val navigator = FakeNavigator(HomeScreen)
    HomePresenter(navigator, repository, scheduler).test {
      val events = awaitItem().eventSink

      events(HomeScreen.Event.OpenImport)
      navigator.awaitNextScreen()

      events(HomeScreen.Event.OpenInbox)
      navigator.awaitNextScreen()

      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-22: the inbox's count is on the home state, so the button can show the badge. */
  @Test
  fun homeCountsTheInbox() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "anilist-token")
    val aniList =
      FakeTracker(
        TrackerId.ANILIST,
        collectionEntries = listOf(RemoteEntry("2002", Status.PLANNING, 0, NOW)),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.ANILIST to aniList), tokens)
    repository.pull()

    presenter(repository).test {
      awaitState { it.inboxCount == 1 }

      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The start effect and the refresh run off the composition, so the count is awaited, not assumed.
   */
  private suspend fun pullsAfter(count: Int): Int {
    withTimeoutOrNull(1.seconds) {
      while (scheduler.pullsNow < count) delay(1)
    }
    return scheduler.pullsNow
  }

  /** One stored item, optionally already advanced, so each test reads as what it shows. */
  private suspend fun add(
    repository: HakoRepository,
    id: String,
    title: String,
    status: Status,
    total: Int?,
    progress: Int = 0,
    links: List<Link> = emptyList(),
  ) {
    repository.addItem(
      itemId = id,
      title = title,
      kind = Kind.ANIME,
      status = status,
      total = total,
      links = links,
      now = NOW,
    )
    if (progress > 0) repository.log(id, progress = progress, exact = false)
    // Only the action under test should owe a drain.
    scheduler.drains.clear()
  }

  private fun presenter(repository: HakoRepository): HomePresenter =
    HomePresenter(FakeNavigator(HomeScreen), repository, scheduler)

  private suspend fun CircuitReceiveTurbine<HomeScreen.State>.awaitState(
    predicate: (HomeScreen.State) -> Boolean,
  ): HomeScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }
}
