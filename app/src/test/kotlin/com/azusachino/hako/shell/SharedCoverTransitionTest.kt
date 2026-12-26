package com.azusachino.hako.shell

import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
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
import com.azusachino.hako.collection.CollectionUi
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.explore.ExploreScreen
import com.azusachino.hako.explore.ExploreUi
import com.azusachino.hako.home.HomeScreen
import com.azusachino.hako.home.HomeUi
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.item.ItemUi
import com.azusachino.hako.item.WorkScreen
import com.azusachino.hako.item.WorkUi
import com.azusachino.hako.search.SearchScreen
import com.azusachino.hako.search.SearchUi
import com.azusachino.hako.search.openTarget
import com.azusachino.hako.settings.CollectionTab
import com.azusachino.hako.settings.CollectionViewMode
import com.azusachino.hako.settings.SortOrder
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * AC-86: shared-element cover transitions through the shell's `SharedTransitionLayout` and
 * [HakoNavDecoratorFactory].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class SharedCoverTransitionTest {
  @get:Rule val compose = createComposeRule()

  private lateinit var navStack: NavStack<out NavStack.Record>
  private lateinit var backInput: DirectNavigationEventInput
  private var previousAnimatorScale: Float = 1f

  @Before
  fun setUp() {
    val resolver = RuntimeEnvironment.getApplication().contentResolver
    previousAnimatorScale =
      Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
  }

  @After
  fun tearDown() {
    val resolver = RuntimeEnvironment.getApplication().contentResolver
    Settings.Global.putFloat(
      resolver,
      Settings.Global.ANIMATOR_DURATION_SCALE,
      previousAnimatorScale,
    )
  }

  @Test
  fun tappedCardAndPosterShareOneKeyAndNoOtherVisibleCardHasIt() {
    val cards =
      listOf(
        homeCard("item-1", "Clockwork Harbor"),
        homeCard("item-2", "Paper Lantern Alley"),
        homeCard("item-3", "Quiet Meridian"),
      )
    showShell(root = HomeScreen, homeCards = cards)

    // At rest on Home, no card holds an active shared-element key.
    assertEquals(0, sharedCoverNodes().size)

    compose.mainClock.autoAdvance = false
    compose.onNodeWithText("Paper Lantern Alley").performClick()
    // Advance into the middle of the 300ms transition so both screens compose together.
    compose.mainClock.advanceTimeBy(120)
    compose.waitForIdle()

    val flying = sharedCoverNodes()
    assertEquals(
      "exactly the tapped card's cover and the detail poster participate",
      2,
      flying.size,
    )
    val keys = flying.map { it.config[SharedCoverKey] }.toSet()
    assertEquals("both ends share one key", 1, keys.size)
    assertEquals("home:item-2", keys.single())

    compose.mainClock.autoAdvance = true
    compose.waitForIdle()
    compose.onNodeWithTag("item.poster").assertIsDisplayed()
  }

  @Test
  fun duplicateWorkOnExploreSharesOnlyTheTappedCardKey() {
    val sharedRow = exploreRow("1001", "Clockwork Harbor")
    val otherRow = exploreRow("1002", "Amber Observatory")
    val exploreState =
      ExploreScreen.State(
        cards = listOf(sharedRow, otherRow),
        calendar =
          ExploreScreen.State.Calendar(
            days = mapOf(1 to listOf(sharedRow)),
            selectedDay = 1,
            today = 1,
          ),
        loading = false,
        loadingMore = false,
        failed = false,
        eventSink = {},
      )
    showShell(root = ExploreScreen, exploreState = exploreState)

    // The same work appears twice: once in the calendar row, once in the trending grid.
    val matches = compose.onAllNodesWithText("Clockwork Harbor")
    assertEquals(2, matches.fetchSemanticsNodes().size)

    compose.mainClock.autoAdvance = false
    // Tap the first occurrence (calendar row).
    matches[0].performClick()
    compose.mainClock.advanceTimeBy(120)
    compose.waitForIdle()

    val flying = sharedCoverNodes()
    assertEquals(
      "only the tapped calendar card and the detail poster participate, never the grid twin",
      2,
      flying.size,
    )
    val key = flying.map { it.config[SharedCoverKey] }.distinct().single()
    assertTrue("key names the calendar slot, got $key", key.startsWith("explore:calendar:"))

    compose.mainClock.autoAdvance = true
    compose.waitForIdle()
    compose.onNodeWithTag("item.poster").assertIsDisplayed()
  }

  @Test
  fun openingWithoutASourceCardFallsBackWithNoSharedCover() {
    showShell(root = HomeScreen, homeCards = listOf(homeCard("item-1", "Clockwork Harbor")))

    compose.mainClock.autoAdvance = false
    compose.runOnIdle { Snapshot.withMutableSnapshot { navStack.push(ItemScreen("item-1")) } }
    compose.mainClock.advanceTimeBy(120)
    compose.waitForIdle()

    assertEquals("no source card means no shared cover flight", 0, sharedCoverNodes().size)

    compose.mainClock.autoAdvance = true
    compose.waitForIdle()
    compose.onNodeWithTag("item.poster").assertIsDisplayed()
    assertEquals(0, sharedCoverNodes().size)
  }

  @Test
  fun backReturnsToTheSameScrollPositionWithTheCoverVisible() {
    val cards = (1..20).map { i -> homeCard("item-$i", "Work Title $i") }
    showShell(root = HomeScreen, homeCards = cards)

    // Scroll down to item-15 and open it.
    compose.onNode(hasTestTag("home.list")).performScrollToIndex(14)
    compose.waitForIdle()
    compose.onNodeWithText("Work Title 15").assertIsDisplayed()
    compose.onNodeWithText("Work Title 15").performClick()
    compose.waitForIdle()
    compose.onNodeWithTag("item.poster").assertIsDisplayed()

    // Pop back: mid-pop both covers share the key, and after settling item-15 is still visible.
    compose.mainClock.autoAdvance = false
    compose.runOnIdle { Snapshot.withMutableSnapshot { navStack.pop() } }
    compose.mainClock.advanceTimeBy(120)
    compose.waitForIdle()

    val flyingBack = sharedCoverNodes()
    assertEquals(2, flyingBack.size)
    assertEquals(setOf("home:item-15"), flyingBack.map { it.config[SharedCoverKey] }.toSet())

    compose.mainClock.autoAdvance = true
    compose.waitForIdle()
    compose.onNodeWithText("Work Title 15").assertIsDisplayed()
    assertEquals(0, sharedCoverNodes().size)
  }

  @Test
  fun cancelledBackGestureLeavesTheDetailPageWhole() {
    showShell(root = HomeScreen, homeCards = listOf(homeCard("item-1", "Clockwork Harbor")))

    compose.onNodeWithText("Clockwork Harbor").performClick()
    compose.waitForIdle()
    compose.onNodeWithTag("item.poster").assertIsDisplayed()
    assertEquals(2, navStack.size)

    // Start predictive back, hold half way (both covers active mid-gesture), then cancel.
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
    assertEquals(2, sharedCoverNodes().size)

    compose.runOnIdle { backInput.backCancelled() }
    compose.waitForIdle()

    assertEquals("cancelled gesture did not pop", 2, navStack.size)
    compose.onNodeWithTag("item.poster").assertIsDisplayed()
    compose.onNodeWithTag("item.status").assertIsDisplayed()
    compose.onAllNodesWithText("Clockwork Harbor")[0].assertIsDisplayed()
  }

  @Test
  fun animationsRemovedDisablesSharedCoverFlight() {
    val resolver = RuntimeEnvironment.getApplication().contentResolver
    Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    showShell(root = HomeScreen, homeCards = listOf(homeCard("item-1", "Clockwork Harbor")))

    compose.mainClock.autoAdvance = false
    compose.onNodeWithText("Clockwork Harbor").performClick()
    compose.mainClock.advanceTimeBy(120)
    compose.waitForIdle()

    assertEquals("nothing flies when animations are removed", 0, sharedCoverNodes().size)

    compose.mainClock.autoAdvance = true
    compose.waitForIdle()
    compose.onNodeWithTag("item.poster").assertIsDisplayed()
  }

  @Test
  fun collectionAndSearchCardsShareTheirCoverKeyWithTheDetailPoster() {
    val entry =
      CollectionScreen.Entry(
        id = "col-1",
        title = "Glass Orchard",
        coverUrl = null,
        kind = Kind.ANIME,
        status = Status.CURRENT,
        progress = 4,
        progressLabel = "4 / 12",
      )
    showShell(root = CollectionScreen, collectionEntries = listOf(entry))

    compose.mainClock.autoAdvance = false
    compose.onNodeWithText("Glass Orchard").performClick()
    compose.mainClock.advanceTimeBy(120)
    compose.waitForIdle()

    val flying = sharedCoverNodes()
    assertEquals(2, flying.size)
    assertEquals(setOf("collection:grid:col-1"), flying.map { it.config[SharedCoverKey] }.toSet())

    compose.mainClock.autoAdvance = true
    compose.waitForIdle()
    compose.onNodeWithTag("item.poster").assertIsDisplayed()
  }

  @Test
  fun searchResultSharesItsCoverKeyWithTheDetailPoster() {
    val result = exploreRow("2001", "Silver Rain Station")
    showShell(root = SearchScreen, searchResults = listOf(result))

    compose.mainClock.autoAdvance = false
    compose.onNodeWithText("Silver Rain Station").performClick()
    compose.mainClock.advanceTimeBy(120)
    compose.waitForIdle()

    val flying = sharedCoverNodes()
    assertEquals(2, flying.size)
    assertEquals(
      setOf("search:BANGUMI:2001"),
      flying.map { it.config[SharedCoverKey] }.toSet(),
    )

    compose.mainClock.autoAdvance = true
    compose.waitForIdle()
    compose.onNodeWithTag("item.poster").assertIsDisplayed()
  }

  @Test
  fun relatedWorkDoesNotFlyAndBackFromFirstStillFliesHome() {
    val cards = listOf(homeCard("item-1", "Clockwork Harbor"))
    val related =
      ItemScreen.Related(
        cards =
          listOf(
            ItemScreen.RelatedCard(
              tracker = TrackerId.BANGUMI,
              remoteId = "9002",
              kind = Kind.ANIME,
              title = "Clockwork Harbor: Winter Bell",
              relation = "Special",
              coverUrl = null,
              inLibrary = true,
            ),
          ),
      )
    showShell(root = HomeScreen, homeCards = cards, relatedForFirst = related)

    // 1. Open item-1 from Home (arms "home:item-1").
    compose.onNodeWithText("Clockwork Harbor").performClick()
    compose.waitForIdle()
    compose.onNodeWithTag("item.poster").assertIsDisplayed()

    // 2. Open related work item-2 from item-1: no cover flies between the two.
    compose.mainClock.autoAdvance = false
    compose.onNodeWithText("Clockwork Harbor: Winter Bell").performClick()
    compose.mainClock.advanceTimeBy(120)
    compose.waitForIdle()
    assertEquals("no cover flies between two detail pages", 0, sharedCoverNodes().size)

    compose.mainClock.autoAdvance = true
    compose.waitForIdle()
    assertEquals(3, navStack.size)

    // 3. Pop back from item-2 to item-1: still no cover flies.
    compose.mainClock.autoAdvance = false
    compose.runOnIdle { Snapshot.withMutableSnapshot { navStack.pop() } }
    compose.mainClock.advanceTimeBy(120)
    compose.waitForIdle()
    assertEquals("no cover flies popping related back to first", 0, sharedCoverNodes().size)

    compose.mainClock.autoAdvance = true
    compose.waitForIdle()
    assertEquals(2, navStack.size)

    // 4. Pop back from item-1 to Home: original flight still flies home!
    compose.mainClock.autoAdvance = false
    compose.runOnIdle { Snapshot.withMutableSnapshot { navStack.pop() } }
    compose.mainClock.advanceTimeBy(120)
    compose.waitForIdle()
    val flyingHome = sharedCoverNodes()
    assertEquals("original flight still flies home", 2, flyingHome.size)
    assertEquals(setOf("home:item-1"), flyingHome.map { it.config[SharedCoverKey] }.toSet())

    compose.mainClock.autoAdvance = true
    compose.waitForIdle()
    assertEquals(1, navStack.size)
  }

  private fun sharedCoverNodes() =
    compose
      .onAllNodes(SemanticsMatcher("has SharedCoverKey") { it.config.contains(SharedCoverKey) })
      .fetchSemanticsNodes()

  private fun showShell(
    root: Screen,
    homeCards: List<HomeScreen.Card> = emptyList(),
    collectionEntries: List<CollectionScreen.Entry> = emptyList(),
    searchResults: List<SearchScreen.Row> = emptyList(),
    exploreState: ExploreScreen.State? = null,
    relatedForFirst: ItemScreen.Related = ItemScreen.Related(),
  ) {
    val cardsById = homeCards.associateBy { it.id }
    val collectionById = collectionEntries.associateBy { it.id }
    val circuit =
      Circuit.Builder()
        .addPresenterFactory { screen, navigator, _ ->
          when (screen) {
            is HomeScreen ->
              object : Presenter<HomeScreen.State> {
                @Composable
                override fun present(): HomeScreen.State =
                  HomeScreen.State(
                    cards = homeCards,
                    inboxCount = 0,
                    triage = null,
                    refreshing = false,
                    loaded = true,
                    eventSink = { event ->
                      if (event is HomeScreen.Event.OpenItem) {
                        navigator.goTo(ItemScreen(event.itemId))
                      }
                    },
                  )
              }
            is CollectionScreen ->
              object : Presenter<CollectionScreen.State> {
                @Composable
                override fun present(): CollectionScreen.State =
                  CollectionScreen.State(
                    tab = CollectionTab.ALL,
                    kind = null,
                    query = "",
                    sort = SortOrder.LAST_UPDATED,
                    viewMode = CollectionViewMode.GRID,
                    counts = mapOf(CollectionTab.ALL to collectionEntries.size),
                    entries = collectionEntries,
                    refreshing = false,
                    loaded = true,
                    eventSink = { event ->
                      if (event is CollectionScreen.Event.OpenItem) {
                        navigator.goTo(ItemScreen(event.itemId))
                      }
                    },
                  )
              }
            is SearchScreen ->
              object : Presenter<SearchScreen.State> {
                @Composable
                override fun present(): SearchScreen.State =
                  SearchScreen.State(
                    kind = Kind.ANIME,
                    pinned = listOf(TrackerId.BANGUMI),
                    query = "Silver",
                    recents = emptyList(),
                    results = searchResults,
                    failures = emptyMap(),
                    signedOut = emptyList(),
                    searching = false,
                    searched = true,
                    eventSink = { event ->
                      if (event is SearchScreen.Event.Open) {
                        val row = searchResults.first {
                          it.tracker == event.tracker && it.remoteId == event.remoteId
                        }
                        navigator.goTo(row.openTarget(emptyMap()))
                      }
                    },
                  )
              }
            is ExploreScreen ->
              object : Presenter<ExploreScreen.State> {
                @Composable
                override fun present(): ExploreScreen.State {
                  val base = checkNotNull(exploreState)
                  return base.copy(
                    eventSink = { event ->
                      if (event is ExploreScreen.Event.Open) {
                        val row =
                          base.calendar.days.values.flatten().firstOrNull {
                            it.tracker == event.tracker && it.remoteId == event.remoteId
                          }
                            ?: base.cards.first {
                              it.tracker == event.tracker && it.remoteId == event.remoteId
                            }
                        navigator.goTo(row.openTarget(emptyMap()))
                      }
                    },
                  )
                }
              }
            is ItemScreen ->
              object : Presenter<ItemScreen.State> {
                @Composable
                override fun present(): ItemScreen.State {
                  val title =
                    cardsById[screen.itemId]?.title
                      ?: collectionById[screen.itemId]?.title
                      ?: "Clockwork Harbor"
                  return itemState(
                    itemId = screen.itemId,
                    title = title,
                    related =
                      if (screen.itemId == "item-1") relatedForFirst else ItemScreen.Related(),
                    navigator = navigator,
                  )
                }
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
            is SearchScreen -> SearchUi()
            is ExploreScreen -> ExploreUi()
            is ItemScreen -> ItemUi()
            is WorkScreen -> WorkUi()
            else -> null
          })
            as Ui<CircuitUiState>?
        }
        .build()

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
          val stack = rememberSaveableNavStack(root = root)
          navStack = stack
          ShellUi()
            .Content(
              ShellScreen.State(
                selected = if (root == ExploreScreen) Destination.EXPLORE else Destination.HOME,
                sync = SyncPill.SYNCED,
                signedIn = emptySet(),
                navStack = stack,
                eventSink = {},
              ),
              Modifier.fillMaxSize(),
            )
        }
      }
    }
    compose.waitForIdle()
  }

  private fun homeCard(id: String, title: String) =
    HomeScreen.Card(
      id = id,
      title = title,
      coverUrl = "file:///hako-fixture/cover.jpg",
      kind = Kind.ANIME,
      progress = 3,
      total = 12,
      progressLabel = "3 / 12",
      needsAttention = false,
    )

  private fun exploreRow(id: String, title: String) =
    SearchScreen.Row(
      tracker = TrackerId.BANGUMI,
      remoteId = id,
      kind = Kind.ANIME,
      title = title,
      originalTitle = null,
      pickTitle = title,
      coverUrl = null,
      total = 12,
    )

  private fun itemState(
    itemId: String,
    title: String,
    related: ItemScreen.Related = ItemScreen.Related(),
    navigator: Navigator,
  ) =
    ItemScreen.State(
      gone = false,
      loaded = true,
      title = title,
      coverUrl = null,
      otherTitles = emptyList(),
      kind = Kind.ANIME,
      status = Status.CURRENT,
      progress = 3,
      total = if (related.shown) null else 12,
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
      related = related,
      correcting = null,
      eventSink = { event ->
        when (event) {
          ItemScreen.Event.Back -> navigator.pop()
          is ItemScreen.Event.OpenRelated -> navigator.goTo(ItemScreen("item-2"))
          else -> {}
        }
      },
    )
}
