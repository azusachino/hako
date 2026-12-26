package com.azusachino.hako.shell

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.azusachino.hako.accounts.AccountSignIn
import com.azusachino.hako.collection.CollectionPresenter
import com.azusachino.hako.collection.CollectionUi
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeSettingsStore
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.ItemEntity
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.data.newTokenStore
import com.azusachino.hako.explore.ExploreCalendar
import com.azusachino.hako.explore.ExplorePresenter
import com.azusachino.hako.explore.ExploreScreen
import com.azusachino.hako.explore.ExploreSessionCache
import com.azusachino.hako.explore.ExploreUi
import com.azusachino.hako.explore.TrendingSource
import com.azusachino.hako.home.HomePresenter
import com.azusachino.hako.home.HomeScreen
import com.azusachino.hako.home.HomeUi
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.item.ItemUi
import com.azusachino.hako.item.WorkScreen
import com.azusachino.hako.item.WorkUi
import com.azusachino.hako.tracking.TrackingSheet
import com.slack.circuit.foundation.Circuit
import com.slack.circuit.foundation.CircuitCompositionLocals
import com.slack.circuit.foundation.navstack.rememberSaveableNavStack
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.navigation.NavStack
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.screen.CircuitSaver
import com.slack.circuit.runtime.screen.LocalCircuitSaver
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.runtime.ui.Ui
import java.time.Clock
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * AC-86: predictive back gestures over the **real** Home, Collection and Explore presenters (with
 * fake network/scheduler backends, as `BackKeepsStateTest` does). Verifies that a held gesture
 * reveals the real previous screen at its old scroll position with both shared covers active, and
 * that starting and cancelling a gesture sends no network request and starts no pull.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class PredictiveBackCoverTest {
  @get:Rule val compose = createComposeRule()

  private lateinit var database: HakoDatabase
  private lateinit var repository: HakoRepository
  private lateinit var scheduler: FakeScheduler
  private lateinit var tokens: TokenStore
  private lateinit var settingsStore: FakeSettingsStore
  private lateinit var trending: CountingTrending
  private lateinit var session: ExploreSessionCache
  private lateinit var calendar: ExploreCalendar
  private lateinit var navStack: NavStack<out NavStack.Record>
  private lateinit var backInput: DirectNavigationEventInput
  private var previousAnimatorScale: Float = 1f

  @Before
  fun setUp() {
    val context: Context = RuntimeEnvironment.getApplication()
    previousAnimatorScale =
      Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)

    database = newDatabase(context)
    scheduler = FakeScheduler()
    settingsStore = FakeSettingsStore()
    tokens = newTokenStore(context)
    val trackers =
      mapOf(
        TrackerId.BANGUMI to FakeTracker(TrackerId.BANGUMI),
        TrackerId.ANILIST to FakeTracker(TrackerId.ANILIST),
      )
    repository = newRepository(database, scheduler, trackers, tokens)
    trending = CountingTrending()
    session = ExploreSessionCache()
    calendar = ExploreCalendar(trending, session)
  }

  @After
  fun tearDown() {
    database.close()
    val resolver = RuntimeEnvironment.getApplication().contentResolver
    Settings.Global.putFloat(
      resolver,
      Settings.Global.ANIMATOR_DURATION_SCALE,
      previousAnimatorScale,
    )
  }

  @Test
  fun homeHeldGestureShowsRealContentAndBothSharedCoversAndFinishesAtSameScroll() {
    val items =
      (1..16).map { i ->
        Item(
          id = "item-$i",
          kind = Kind.ANIME,
          status = Status.CURRENT,
          progress = 3,
          total = 12,
          statusChangedAt = NOW.minusSeconds(i.toLong() * 60),
          titles = Titles(original = "Work Title $i"),
          updatedAt = NOW.minusSeconds(i.toLong() * 60),
        )
      }
    seed(items)
    showShell(HomeScreen)

    compose.waitUntil(TIMEOUT) {
      compose.onAllNodesWithText("Work Title 1").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNode(hasTestTag("home.list")).performScrollToIndex(11)
    compose.waitForIdle()
    compose.onNodeWithText("Work Title 12").assertIsDisplayed().performClick()
    compose.waitForIdle()
    compose.onNodeWithTag("item.poster").assertIsDisplayed()

    // Start predictive back and hold at 40% progress.
    holdBackGesture()

    // Mid-gesture: Home behind the detail page shows its real scrolled content, not blank, and
    // both covers share the tapped card's key.
    compose.onNodeWithText("Work Title 12").assertIsDisplayed()
    val flying = sharedCoverNodes()
    assertEquals("both tapped Home card and detail poster fly mid-gesture", 2, flying.size)
    assertEquals(setOf("home:item-12"), flying.map { it.config[SharedCoverKey] }.toSet())

    // Finish the gesture: settles on Home at the same scroll position.
    compose.runOnIdle { backInput.backCompleted() }
    compose.waitForIdle()
    assertEquals(1, navStack.size)
    compose.onNodeWithText("Work Title 12").assertIsDisplayed()
    assertEquals(0, sharedCoverNodes().size)
  }

  @Test
  fun homeCancelledGestureSendsNoPullOrCalendarRequestAndKeepsDetailWhole() {
    seed(
      listOf(
        Item(
          id = "item-1",
          kind = Kind.ANIME,
          status = Status.CURRENT,
          progress = 4,
          total = 12,
          statusChangedAt = NOW,
          links = listOf(Link(TrackerId.BANGUMI, "5001")),
          titles = Titles(original = "Clockwork Harbor"),
          updatedAt = NOW,
        ),
      ),
    )
    showShell(HomeScreen)

    compose.waitUntil(TIMEOUT) {
      compose.onAllNodesWithText("Clockwork Harbor").fetchSemanticsNodes().isNotEmpty()
    }
    compose.waitForIdle()
    compose.onNodeWithText("Clockwork Harbor").performClick()
    compose.waitForIdle()
    compose.onNodeWithTag("item.poster").assertIsDisplayed()

    val pullsBefore = scheduler.pullsNow
    assertEquals("the shell's app-open pull is counted", 1, pullsBefore)
    val calendarAsksBefore = trending.calendarAsks

    holdBackGesture()

    val flying = sharedCoverNodes()
    assertEquals(2, flying.size)
    assertEquals(setOf("home:item-1"), flying.map { it.config[SharedCoverKey] }.toSet())

    compose.runOnIdle { backInput.backCancelled() }
    compose.waitForIdle()
    compose.mainClock.advanceTimeBy(2_000)
    compose.waitForIdle()

    assertEquals("cancelled gesture did not pop", 2, navStack.size)
    compose.onNodeWithTag("item.poster").assertIsDisplayed()
    compose.onNodeWithTag("item.status").assertIsDisplayed()
    assertEquals("cancelled gesture started no pull", pullsBefore, scheduler.pullsNow)
    assertEquals(
      "cancelled gesture sent no calendar request",
      calendarAsksBefore,
      trending.calendarAsks,
    )
  }

  @Test
  fun collectionHeldGestureShowsRealContentAndBothSharedCovers() {
    seed(
      listOf(
        Item(
          id = "col-1",
          kind = Kind.ANIME,
          status = Status.CURRENT,
          progress = 6,
          total = 12,
          statusChangedAt = NOW,
          titles = Titles(original = "Glass Orchard"),
          updatedAt = NOW,
        ),
      ),
    )
    showShell(CollectionScreen)

    compose.waitUntil(TIMEOUT) {
      compose.onAllNodesWithText("Glass Orchard").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithText("Glass Orchard").performClick()
    compose.waitForIdle()
    compose.onNodeWithTag("item.poster").assertIsDisplayed()

    holdBackGesture()

    val flying = sharedCoverNodes()
    assertEquals("both Collection card and detail poster fly mid-gesture", 2, flying.size)
    assertEquals(setOf("collection:grid:col-1"), flying.map { it.config[SharedCoverKey] }.toSet())

    compose.runOnIdle { backInput.backCompleted() }
    compose.waitForIdle()
    assertEquals(1, navStack.size)
    compose.onNodeWithText("Glass Orchard").assertIsDisplayed()
  }

  @Test
  fun exploreHeldAndCancelledGestureShowsRealContentWithNoExtraRequests() {
    showShell(ExploreScreen)

    compose.waitUntil(TIMEOUT) {
      compose.onAllNodesWithText("Amber Observatory").fetchSemanticsNodes().isNotEmpty()
    }
    compose.waitForIdle()
    val asksBefore = trending.totalAsks

    compose.onNodeWithText("Amber Observatory").performClick()
    compose.waitForIdle()
    compose.onNodeWithTag("item.poster").assertIsDisplayed()

    // Start predictive back and hold at 40%: Explore behind the work page must show its real
    // trending cards (never "No trending titles right now") and both covers share the tapped key.
    holdBackGesture()

    assertEquals(
      "Explore does not flash its empty state mid-gesture",
      0,
      compose.onAllNodesWithText("No trending titles right now").fetchSemanticsNodes().size,
    )
    val flying = sharedCoverNodes()
    assertEquals("both Explore card and work poster fly mid-gesture", 2, flying.size)
    assertEquals(
      setOf("explore:grid:BANGUMI:1002"),
      flying.map { it.config[SharedCoverKey] }.toSet(),
    )

    // Cancel the gesture: WorkScreen stays whole and no network request was sent.
    compose.runOnIdle { backInput.backCancelled() }
    compose.waitForIdle()
    assertEquals(2, navStack.size)
    compose.onNodeWithTag("item.poster").assertIsDisplayed()
    assertEquals("cancelled gesture sent no Explore request", asksBefore, trending.totalAsks)

    // Complete a second gesture: returns to Explore with real content and still no new requests.
    holdBackGesture()
    compose.runOnIdle { backInput.backCompleted() }
    compose.waitForIdle()
    assertEquals(1, navStack.size)
    compose.onNodeWithText("Amber Observatory").assertIsDisplayed()
    assertEquals("completed gesture sent no Explore request", asksBefore, trending.totalAsks)
  }

  /**
   * Starts a left-edge predictive back gesture and holds it at 40% progress. Circuit's
   * `PredictiveBack` records the initial touch on the first progress event (emitting 0f) and
   * forwards the real progress from the second event onward.
   */
  private fun holdBackGesture() {
    compose.runOnIdle {
      backInput.backStarted(
        NavigationEvent(
          swipeEdge = NavigationEvent.EDGE_LEFT,
          progress = 0f,
          touchX = 10f,
          touchY = 200f,
        ),
      )
      backInput.backProgressed(
        NavigationEvent(
          swipeEdge = NavigationEvent.EDGE_LEFT,
          progress = 0.05f,
          touchX = 20f,
          touchY = 200f,
        ),
      )
      backInput.backProgressed(
        NavigationEvent(
          swipeEdge = NavigationEvent.EDGE_LEFT,
          progress = 0.4f,
          touchX = 120f,
          touchY = 200f,
        ),
      )
    }
    compose.waitForIdle()
  }

  private fun seed(items: List<Item>) {
    val covered = items.map { it.copy(coverUrl = it.coverUrl ?: "file:///hako-fixture/cover.jpg") }
    runBlocking {
      database
        .hakoDao()
        .insertItems(
          covered.map { item ->
            ItemEntity(
              id = item.id,
              title = item.titles.original ?: item.id,
              kind = item.kind,
              status = item.status,
              progress = item.progress,
              total = item.total,
              statusChangedAt = item.statusChangedAt,
              coverUrl = item.coverUrl,
              updatedAt = item.updatedAt,
            )
          },
        )
      repository.update { SyncState(items = covered) }
    }
  }

  private fun sharedCoverNodes() =
    compose
      .onAllNodes(SemanticsMatcher("has SharedCoverKey") { it.config.contains(SharedCoverKey) })
      .fetchSemanticsNodes()

  private fun showShell(root: Screen) {
    val clock = Clock.fixed(NOW, ZoneOffset.UTC)
    val circuit =
      Circuit.Builder()
        .addPresenterFactory { screen, navigator, _ ->
          when (screen) {
            is HomeScreen ->
              HomePresenter(navigator, repository, scheduler, settingsStore, calendar, clock)
            is CollectionScreen ->
              CollectionPresenter(navigator, repository, scheduler, settingsStore)
            is ExploreScreen ->
              ExplorePresenter(navigator, trending, repository, clock, session, calendar)
            is ItemScreen ->
              object : Presenter<ItemScreen.State> {
                @Composable
                override fun present(): ItemScreen.State =
                  itemState(screen.itemId, "Detail ${screen.itemId}", navigator)
              }
            is WorkScreen ->
              object : Presenter<WorkScreen.State> {
                @Composable
                override fun present(): WorkScreen.State =
                  WorkScreen.State(
                    title = screen.title,
                    coverUrl = screen.pick.coverUrl,
                    otherNames = emptyList(),
                    kind = screen.pick.kind,
                    total = screen.pick.total,
                    eventSink = { if (it == WorkScreen.Event.Back) navigator.pop() },
                  )
              }
            else -> null
          }
        }
        .addUiFactory { screen, _ ->
          @Suppress("UNCHECKED_CAST")
          (when (screen) {
            is HomeScreen -> HomeUi()
            is CollectionScreen -> CollectionUi()
            is ExploreScreen -> ExploreUi()
            is ItemScreen -> ItemUi()
            is WorkScreen -> WorkUi()
            else -> null
          })
            as Ui<CircuitUiState>?
        }
        .build()

    val shell =
      ShellPresenter(
        repository,
        tokens,
        AccountSignIn(emptyMap(), tokens, repository, aniListClientId = null),
        scheduler,
        settingsStore,
      )

    val input = DirectNavigationEventInput()
    backInput = input
    val navOwner =
      object : NavigationEventDispatcherOwner {
        override val navigationEventDispatcher =
          NavigationEventDispatcher().apply { addInput(input) }
      }
    compose.setContent {
      CircuitCompositionLocals(circuit) {
        CompositionLocalProvider(
          LocalCircuitSaver provides CircuitSaver.NoOp,
          LocalNavigationEventDispatcherOwner provides navOwner,
        ) {
          // Home is the shell's own first tab, so it runs under the real presenter, which holds
          // the app-open pull; the other tabs are drawn from a state rooted at them.
          val state =
            if (root == HomeScreen) {
              shell.present()
            } else {
              ShellScreen.State(
                selected =
                  if (root == CollectionScreen) Destination.COLLECTION else Destination.EXPLORE,
                sync = SyncPill.SYNCED,
                signedIn = emptySet(),
                navStack = rememberSaveableNavStack(root = root),
                eventSink = {},
              )
            }
          navStack = state.navStack
          ShellUi().Content(state, Modifier.fillMaxSize())
        }
      }
    }
    compose.waitForIdle()
  }

  private class CountingTrending : TrendingSource {
    var trendingAsks = 0
    var calendarAsks = 0
    val totalAsks: Int
      get() = trendingAsks + calendarAsks

    override suspend fun trending(limit: Int, offset: Int): TrackerResult<List<Candidate>> {
      trendingAsks += 1
      if (offset > 0) return TrackerResult.Ok(emptyList())
      return TrackerResult.Ok(
        listOf(Candidate("1001", "Clockwork Harbor"), Candidate("1002", "Amber Observatory")) +
          (3..12).map { i -> Candidate("100$i", "Trending Show $i") },
      )
    }

    override suspend fun trendingAniList(
      page: Int,
      perPage: Int,
      season: String?,
      seasonYear: Int?,
    ) = TrackerResult.Ok(emptyList<Candidate>())

    override suspend fun tagged(
      tag: String?,
      limit: Int,
      offset: Int,
      airDateFrom: String?,
      airDateTo: String?,
    ) = TrackerResult.Ok(emptyList<Candidate>())

    override suspend fun calendar(): TrackerResult<Map<Int, List<Candidate>>> {
      calendarAsks += 1
      return TrackerResult.Ok(mapOf(6 to listOf(Candidate("5001", "Clockwork Harbor"))))
    }
  }

  private fun itemState(itemId: String, title: String, navigator: Navigator) =
    ItemScreen.State(
      gone = false,
      loaded = true,
      title = title,
      coverUrl = null,
      otherTitles = emptyList(),
      kind = Kind.ANIME,
      status = Status.CURRENT,
      progress = 3,
      total = 12,
      trackers = emptyList(),
      trackingSummary = "Local only",
      tracking =
        TrackingSheet.State(
          itemId = itemId,
          kind = Kind.ANIME,
          rows = emptyList(),
          picking = null,
          eventSink = {},
        ),
      activity = emptyList(),
      related = ItemScreen.Related(),
      correcting = null,
      eventSink = { if (it == ItemScreen.Event.Back) navigator.pop() },
    )

  private companion object {
    const val TIMEOUT = 20_000L
  }
}
