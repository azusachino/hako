package com.azusachino.hako.shell

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.azusachino.hako.add.ItemSetup
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeSettingsStore
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.data.newTokenStore
import com.azusachino.hako.explore.ExploreCalendar
import com.azusachino.hako.explore.ExplorePresenter
import com.azusachino.hako.explore.ExploreScreen
import com.azusachino.hako.explore.ExploreSessionCache
import com.azusachino.hako.explore.TrendingSource
import com.azusachino.hako.item.WorkScreen
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.azusachino.hako.search.SearchPresenter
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Back from a work's page returns to the screen the owner left. The presenters are the real ones
 * over the shell's own `NavigableCircuitContent`, because what survives under a pushed screen is
 * decided there: a presenter tested alone never leaves the composition. Source:
 * <https://slackhq.github.io/circuit/docs/presenter/>.
 */
@RunWith(RobolectricTestRunner::class)
class BackKeepsStateTest {
  @get:Rule val compose = createComposeRule()

  private lateinit var database: HakoDatabase
  private lateinit var navStack: NavStack<out NavStack.Record>
  private val bangumi = FakeTracker(TrackerId.BANGUMI)
  private val aniList = FakeTracker(TrackerId.ANILIST)
  private val trending = CountingTrending()

  /** The state each screen drew last, or `null` while it has not drawn since [leaveAndReturn]. */
  private var search: SearchScreen.State? = null
  private var explore: ExploreScreen.State? = null
  private var workDrawn = false

  private object WorkState : CircuitUiState

  @Before
  fun setUp() {
    database = newDatabase(RuntimeEnvironment.getApplication())
  }

  @After
  fun tearDown() {
    database.close()
  }

  @Test
  fun backToSearchKeepsTheQueryAndItsAnswerAndAsksNothing() {
    bangumi.searchResults = mapOf(QUERY to listOf(Candidate("1001", "作品一")))
    show(SearchScreen)
    val first = awaitSearch { true }
    act { first.eventSink(SearchScreen.Event.ChooseKind(Kind.MANGA)) }
    val manga = awaitSearch { it.kind == Kind.MANGA }
    act { manga.eventSink(SearchScreen.Event.ChangeQuery(QUERY)) }
    val answered = awaitSearch { it.searched && it.results.isNotEmpty() }
    val asked = bangumi.searches.size + aniList.searches.size

    leaveAndReturn { answered.eventSink(SearchScreen.Event.Open(TrackerId.BANGUMI, "1001")) }

    val back = awaitSearch { true }
    assertEquals(QUERY, back.query)
    assertEquals(Kind.MANGA, back.kind)
    assertEquals(listOf("1001"), back.results.map { it.remoteId })
    assertEquals(listOf(QUERY), back.recents)
    assertTrue(back.searched)
    // Past the debounce, the answered query is still not asked again.
    compose.mainClock.advanceTimeBy(2_000)
    compose.waitForIdle()
    assertEquals(asked, bangumi.searches.size + aniList.searches.size)
    assertFalse(checkNotNull(search).searching)
  }

  @Test
  fun backToExploreKeepsTheSourceTheTagAndTheDay() {
    show(ExploreScreen)
    val first = awaitExplore { it.cards.isNotEmpty() }
    act { first.eventSink(ExploreScreen.Event.SelectTag("日常")) }
    val tagged = awaitExplore { it.selectedTag == "日常" }
    act { tagged.eventSink(ExploreScreen.Event.SelectDay(OTHER_DAY)) }
    val dated = awaitExplore { it.calendar.selectedDay == OTHER_DAY }
    act { dated.eventSink(ExploreScreen.Event.SelectSource(ExploreScreen.Source.ANILIST)) }
    val chosen = awaitExplore {
      it.source == ExploreScreen.Source.ANILIST && it.cards.map { card -> card.remoteId } == ANILIST
    }
    val asked = trending.asks

    leaveAndReturn { chosen.eventSink(ExploreScreen.Event.Open(TrackerId.ANILIST, ANILIST[0])) }

    val back = awaitExplore { it.cards.isNotEmpty() }
    assertEquals(ExploreScreen.Source.ANILIST, back.source)
    assertEquals("日常", back.selectedTag)
    assertEquals(OTHER_DAY, back.calendar.selectedDay)
    assertEquals(ANILIST, back.cards.map { it.remoteId })
    assertEquals("the session's pages answer a return", asked, trending.asks)
  }

  /**
   * Runs [event] in a snapshot of its own, because a direct call has no input event to publish its
   * writes the way a tap does: whether they arrive otherwise depends on the tests that ran before.
   */
  private fun act(event: () -> Unit) {
    compose.runOnIdle { Snapshot.withMutableSnapshot(event) }
  }

  /** Runs [open], waits for the work's page, then pops it and forgets what was drawn before. */
  private fun leaveAndReturn(open: () -> Unit) {
    act(open)
    compose.waitUntil(TIMEOUT) { workDrawn }
    compose.waitForIdle()
    search = null
    explore = null
    act { navStack.pop() }
  }

  private fun awaitSearch(matches: (SearchScreen.State) -> Boolean): SearchScreen.State {
    compose.waitUntil(TIMEOUT) { search?.let(matches) == true }
    return checkNotNull(search)
  }

  private fun awaitExplore(matches: (ExploreScreen.State) -> Boolean): ExploreScreen.State {
    compose.waitUntil(TIMEOUT) { explore?.let(matches) == true }
    return checkNotNull(explore)
  }

  private fun show(root: Screen) {
    val context: Context = RuntimeEnvironment.getApplication()
    val tokens = newTokenStore(context)
    val trackers = mapOf(bangumi.id to bangumi, aniList.id to aniList)
    val repository = newRepository(database, FakeScheduler(), trackers, tokens)
    val registry = TrackerPluginRegistry(FakeSettingsStore())
    val session = ExploreSessionCache()
    val circuit =
      Circuit.Builder()
        .addPresenterFactory { screen, navigator, _ ->
          when (screen) {
            is SearchScreen ->
              SearchPresenter(
                navigator,
                ItemSetup(trackers, tokens, repository),
                tokens,
                registry,
                repository,
              )
            is ExploreScreen ->
              ExplorePresenter(
                navigator,
                trending,
                repository,
                Clock.fixed(NOW, ZoneOffset.UTC),
                session,
                ExploreCalendar(trending, session),
              )
            is WorkScreen ->
              object : Presenter<CircuitUiState> {
                @Composable override fun present(): CircuitUiState = WorkState
              }
            else -> null
          }
        }
        .addUiFactory { _, _ ->
          object : Ui<CircuitUiState> {
            @Composable
            override fun Content(state: CircuitUiState, modifier: Modifier) {
              when (state) {
                is SearchScreen.State -> search = state
                is ExploreScreen.State -> explore = state
                is WorkState -> workDrawn = true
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
                selected = Destination.EXPLORE,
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

  /** Answers every Explore read from memory and counts them. */
  private class CountingTrending : TrendingSource {
    var asks = 0

    private fun <T> answer(value: T): TrackerResult<T> {
      asks += 1
      return TrackerResult.Ok(value)
    }

    override suspend fun trending(limit: Int, offset: Int) = answer(listOf(Candidate("1", "作品甲")))

    override suspend fun trendingAniList(page: Int, perPage: Int) =
      answer(ANILIST.map { Candidate(it, "作品乙") })

    override suspend fun tagged(tag: String, limit: Int, offset: Int) =
      answer(listOf(Candidate("2", "作品丙")))

    override suspend fun calendar() = answer(emptyMap<Int, List<Candidate>>())
  }

  private companion object {
    const val QUERY = "test-query"
    const val TIMEOUT = 20_000L

    /** [NOW] is a Saturday, so Monday is never the default day. */
    const val OTHER_DAY = 1
    val ANILIST = listOf("21")
  }
}
