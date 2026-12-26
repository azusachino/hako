package com.azusachino.hako.shell

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeSettingsStore
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.ItemEntity
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.data.newTokenStore
import com.azusachino.hako.explore.ExploreCalendar
import com.azusachino.hako.explore.ExplorePresenter
import com.azusachino.hako.explore.ExploreScreen
import com.azusachino.hako.explore.ExploreSessionCache
import com.azusachino.hako.explore.TrendingSource
import com.azusachino.hako.home.HomePresenter
import com.azusachino.hako.home.HomeScreen
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.item.WorkScreen
import com.azusachino.hako.search.SearchScreen
import com.slack.circuit.foundation.Circuit
import com.slack.circuit.foundation.CircuitCompositionLocals
import com.slack.circuit.foundation.navstack.rememberSaveableNavStack
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.navigation.NavStack
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.screen.CircuitSaver
import com.slack.circuit.runtime.screen.LocalCircuitSaver
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.runtime.ui.Ui
import java.time.Clock
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-85 and AC-86: returning to Explore or Home after leaving while a read or rate-limit countdown
 * was cancelled in flight reads again and settles, while a read that already finished is not
 * repeated. Runs the real presenters over plain fakes through the shell's
 * `NavigableCircuitContent`.
 */
@RunWith(RobolectricTestRunner::class)
class CancelledLoadReturnTest {
  @get:Rule val compose = createComposeRule()

  private lateinit var database: HakoDatabase
  private lateinit var repository: HakoRepository
  private lateinit var scheduler: FakeScheduler
  private lateinit var settingsStore: FakeSettingsStore
  private lateinit var navStack: NavStack<out NavStack.Record>

  private var explore: ExploreScreen.State? = null
  private var home: HomeScreen.State? = null
  private var pushedDrawn = false

  private object PushedState : CircuitUiState

  @Before
  fun setUp() {
    val context: Context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    scheduler = FakeScheduler()
    settingsStore = FakeSettingsStore()
    val tokens = newTokenStore(context)
    val trackers =
      mapOf(
        TrackerId.BANGUMI to FakeTracker(TrackerId.BANGUMI),
        TrackerId.ANILIST to FakeTracker(TrackerId.ANILIST),
      )
    repository = newRepository(database, scheduler, trackers, tokens)
  }

  @After
  fun tearDown() {
    database.close()
  }

  @Test
  fun exploreLeftWhileFirstPageIsHeldLoadsGridOnBack() {
    val firstStarted = CompletableDeferred<Unit>()
    val trendingCalls = AtomicInteger(0)
    val source =
      ScriptedTrending(
        onTrending = {
          if (trendingCalls.incrementAndGet() == 1) {
            firstStarted.complete(Unit)
            CompletableDeferred<Unit>().await()
          }
          TrackerResult.Ok(listOf(Candidate("1001", "Starlit Harbor")))
        },
        onCalendar = { TrackerResult.Ok(emptyMap()) },
      )

    show(ExploreScreen, source)
    compose.waitUntil(TIMEOUT) { firstStarted.isCompleted }

    pushAndReturn { navStack.push(SearchScreen) }

    val loaded = awaitExplore { !it.loading && it.cards.any { c -> c.remoteId == "1001" } }
    assertEquals(listOf("1001"), loaded.cards.map { it.remoteId })
    assertEquals(2, trendingCalls.get())
  }

  @Test
  fun exploreLeftWhileCalendarIsHeldLoadsCalendarOnBack() {
    val calendarStarted = CompletableDeferred<Unit>()
    val trendingCalls = AtomicInteger(0)
    val calendarCalls = AtomicInteger(0)
    val source =
      ScriptedTrending(
        onTrending = {
          trendingCalls.incrementAndGet()
          TrackerResult.Ok(listOf(Candidate("1001", "Starlit Harbor")))
        },
        onCalendar = {
          if (calendarCalls.incrementAndGet() == 1) {
            calendarStarted.complete(Unit)
            CompletableDeferred<Unit>().await()
          }
          TrackerResult.Ok(mapOf(SATURDAY to listOf(Candidate("5001", "Saturday Airing"))))
        },
      )

    show(ExploreScreen, source)
    val initial = awaitExplore { it.cards.any { c -> c.remoteId == "1001" } }
    compose.waitUntil(TIMEOUT) { calendarStarted.isCompleted }

    pushAndReturn { initial.eventSink(ExploreScreen.Event.Open(TrackerId.BANGUMI, "1001")) }

    val loaded = awaitExplore {
      !it.calendar.loading && it.calendar.days[SATURDAY]?.any { c -> c.remoteId == "5001" } == true
    }
    assertEquals(listOf("5001"), loaded.calendar.days[SATURDAY]?.map { it.remoteId })
    assertEquals(2, calendarCalls.get())
    assertEquals("finished grid read is not repeated", 1, trendingCalls.get())
  }

  @Test
  fun exploreLeftWhileTagChangeIsHeldLoadsTagOnBack() {
    val tagStarted = CompletableDeferred<Unit>()
    val trendingCalls = AtomicInteger(0)
    val taggedCalls = AtomicInteger(0)
    val source =
      ScriptedTrending(
        onTrending = {
          trendingCalls.incrementAndGet()
          TrackerResult.Ok(listOf(Candidate("1001", "Starlit Harbor")))
        },
        onTagged = {
          if (taggedCalls.incrementAndGet() == 1) {
            tagStarted.complete(Unit)
            CompletableDeferred<Unit>().await()
          }
          TrackerResult.Ok(listOf(Candidate("2001", "Daily Slice")))
        },
        onCalendar = { TrackerResult.Ok(emptyMap()) },
      )

    show(ExploreScreen, source)
    val initial = awaitExplore { !it.loading && it.cards.any { c -> c.remoteId == "1001" } }

    act { initial.eventSink(ExploreScreen.Event.SelectTag("日常")) }
    compose.waitUntil(TIMEOUT) { tagStarted.isCompleted }

    pushAndReturn { navStack.push(SearchScreen) }

    val loaded = awaitExplore {
      it.selectedTag == "日常" && !it.loading && it.cards.any { c -> c.remoteId == "2001" }
    }
    assertEquals(listOf("2001"), loaded.cards.map { it.remoteId })
    assertEquals(2, taggedCalls.get())
    assertEquals(1, trendingCalls.get())
  }

  @Test
  fun exploreLeftDuringRateLimitCountdownRetriesOnceOnBack() {
    val trendingCalls = AtomicInteger(0)
    val source =
      ScriptedTrending(
        onTrending = {
          if (trendingCalls.incrementAndGet() == 1) {
            TrackerResult.Failed(TrackerFailure.RateLimited(5.seconds))
          } else {
            TrackerResult.Ok(listOf(Candidate("1001", "Recovered Show")))
          }
        },
        onCalendar = { TrackerResult.Ok(emptyMap()) },
      )

    show(ExploreScreen, source)
    awaitExplore { it.failed && it.error?.autoRetrying == true }

    pushAndReturn { navStack.push(SearchScreen) }

    val recovered = awaitExplore {
      !it.failed && !it.loading && it.cards.any { c -> c.remoteId == "1001" }
    }
    assertEquals(listOf("1001"), recovered.cards.map { it.remoteId })
    assertEquals(2, trendingCalls.get())
  }

  @Test
  fun homeLeftWhileCalendarReadIsHeldShowsAiringMarkOnBack() {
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
    val calendarStarted = CompletableDeferred<Unit>()
    val calendarCalls = AtomicInteger(0)
    val source =
      ScriptedTrending(
        onCalendar = {
          if (calendarCalls.incrementAndGet() == 1) {
            calendarStarted.complete(Unit)
            CompletableDeferred<Unit>().await()
          }
          TrackerResult.Ok(mapOf(SATURDAY to listOf(Candidate("5001", "Clockwork Harbor"))))
        },
      )

    show(HomeScreen, source)
    val initial = awaitHome { it.loaded && it.cards.size == 1 }
    compose.waitUntil(TIMEOUT) { calendarStarted.isCompleted }

    pushAndReturn { initial.eventSink(HomeScreen.Event.OpenItem("item-1")) }

    val marked = awaitHome { it.cards.singleOrNull()?.airingToday == true }
    assertTrue(marked.cards.single().airingToday)
    assertEquals(2, calendarCalls.get())
  }

  private fun act(event: () -> Unit) {
    compose.runOnIdle { Snapshot.withMutableSnapshot(event) }
  }

  private fun pushAndReturn(push: () -> Unit) {
    pushedDrawn = false
    act(push)
    compose.waitUntil(TIMEOUT) { pushedDrawn }
    compose.waitForIdle()
    explore = null
    home = null
    act { navStack.pop() }
  }

  private fun awaitExplore(matches: (ExploreScreen.State) -> Boolean): ExploreScreen.State {
    compose.waitUntil(TIMEOUT) { explore?.let(matches) == true }
    return checkNotNull(explore)
  }

  private fun awaitHome(matches: (HomeScreen.State) -> Boolean): HomeScreen.State {
    compose.waitUntil(TIMEOUT) { home?.let(matches) == true }
    return checkNotNull(home)
  }

  private fun seed(items: List<Item>) {
    runBlocking {
      database
        .hakoDao()
        .insertItems(
          items.map { item ->
            ItemEntity(
              id = item.id,
              title = item.titles.original ?: item.id,
              kind = item.kind,
              status = item.status,
              progress = item.progress,
              total = item.total,
              statusChangedAt = item.statusChangedAt,
              updatedAt = item.updatedAt,
            )
          },
        )
      repository.update { SyncState(items = items) }
    }
  }

  private fun show(root: Screen, source: TrendingSource) {
    val clock = Clock.fixed(NOW, ZoneOffset.UTC)
    val session = ExploreSessionCache()
    val calendar = ExploreCalendar(source, session)
    val circuit =
      Circuit.Builder()
        .addPresenterFactory { screen, navigator, _ ->
          when (screen) {
            is ExploreScreen ->
              ExplorePresenter(navigator, source, repository, clock, session, calendar)
            is HomeScreen ->
              HomePresenter(navigator, repository, scheduler, settingsStore, calendar, clock)
            is SearchScreen,
            is WorkScreen,
            is ItemScreen ->
              object : Presenter<CircuitUiState> {
                @Composable override fun present(): CircuitUiState = PushedState
              }
            else -> null
          }
        }
        .addUiFactory { _, _ ->
          object : Ui<CircuitUiState> {
            @Composable
            override fun Content(state: CircuitUiState, modifier: Modifier) {
              when (state) {
                is ExploreScreen.State -> explore = state
                is HomeScreen.State -> home = state
                is PushedState -> pushedDrawn = true
              }
              Box(modifier)
            }
          }
        }
        .build()

    compose.setContent {
      CircuitCompositionLocals(circuit) {
        CompositionLocalProvider(LocalCircuitSaver provides CircuitSaver.NoOp) {
          val stack = rememberSaveableNavStack(root = root)
          navStack = stack
          ShellUi()
            .Content(
              ShellScreen.State(
                selected = if (root == HomeScreen) Destination.HOME else Destination.EXPLORE,
                sync = SyncPill.SYNCED,
                signedIn = emptySet(),
                navStack = stack,
                eventSink = {},
              ),
              Modifier,
            )
        }
      }
    }
  }

  private class ScriptedTrending(
    private val onTrending: suspend () -> TrackerResult<List<Candidate>> = {
      TrackerResult.Ok(emptyList())
    },
    private val onTagged: suspend () -> TrackerResult<List<Candidate>> = {
      TrackerResult.Ok(emptyList())
    },
    private val onCalendar: suspend () -> TrackerResult<Map<Int, List<Candidate>>> = {
      TrackerResult.Ok(emptyMap())
    },
  ) : TrendingSource {
    override suspend fun trending(limit: Int, offset: Int) = onTrending()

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
    ) = onTagged()

    override suspend fun calendar() = onCalendar()
  }

  private companion object {
    const val TIMEOUT = 8_000L

    /** [NOW] is a Saturday (ISO / Bangumi day 6). */
    const val SATURDAY = 6
  }
}
