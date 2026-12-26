package com.azusachino.hako.shell

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.azusachino.hako.accounts.AccountSignIn
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeSettingsStore
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.data.newTokenStore
import com.azusachino.hako.explore.ExploreCalendar
import com.azusachino.hako.explore.ExploreScreen
import com.azusachino.hako.explore.ExploreSessionCache
import com.azusachino.hako.explore.TrendingSource
import com.azusachino.hako.home.HomePresenter
import com.azusachino.hako.home.HomeScreen
import com.azusachino.hako.home.HomeUi
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.slack.circuit.foundation.Circuit
import com.slack.circuit.foundation.CircuitCompositionLocals
import com.slack.circuit.foundation.CircuitContent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.ui.Ui
import com.slack.circuit.serialization.CircuitSerializerRegistration
import com.slack.circuit.serialization.SerializableCircuitSaver
import java.time.Clock
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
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
 * AC-14: the app-open pull runs once per app start, and an app start is a new activity (#88). The
 * shell and Home are the real presenters and Uis, drawn as `MainActivity` draws them, because what
 * ends a start is decided by what survives a tab switch and an activity's recreation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PORTRAIT)
class AppStartPullTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private lateinit var database: HakoDatabase
  private val scheduler = FakeScheduler()

  /** What [draw] draws, kept so a new activity can draw it again. */
  private lateinit var content: @Composable () -> Unit

  private object ExploreState : CircuitUiState

  @Before
  fun setUp() {
    database = newDatabase(RuntimeEnvironment.getApplication())
  }

  @After
  fun tearDown() {
    // The rule finishes the activity after this method, so its flows would read a closed database.
    compose.activityRule.scenario.close()
    database.close()
  }

  @Test
  fun aTabSwitchAndBackPullsOnce() {
    show()
    assertPulls(1)

    select("Explore")
    compose.onNodeWithTag(EXPLORE).assertExists()
    select("Home")
    compose.onNodeWithTag(EXPLORE).assertDoesNotExist()

    assertPulls(1)
  }

  @Test
  fun aRotationPullsOnce() {
    show()
    assertPulls(1)

    recreate(LANDSCAPE)
    compose.onNodeWithTag("shell.navigationRail").assertExists()
    assertPulls(1)

    recreate(LANDSCAPE)
    assertPulls(1)
  }

  /**
   * The settings read has not answered when the activity is recreated, so the start is not done.
   */
  @Test
  fun aRotationDuringTheSettingsReadStillPullsOnce() {
    val answer = CompletableDeferred<Unit>()
    show(settings = HeldSettingsStore(answer))

    recreate(LANDSCAPE)
    assertPulls(0)

    answer.complete(Unit)
    assertPulls(1)
  }

  @Test
  fun aNewActivityInTheSameProcessPullsAgain() {
    show()
    assertPulls(1)
    compose.activityRule.scenario.onActivity { it.finish() }
    compose.waitForIdle()

    ActivityScenario.launch(ComponentActivity::class.java).use { second ->
      second.onActivity { it.setContent { content() } }

      assertPulls(2)
    }
  }

  /** As after process death: the saved state comes back and nothing retained does. */
  @Test
  fun aRestoreWithoutRetainedStatePullsAgain() {
    show()
    select("Explore")
    assertPulls(1)

    // Circuit retains in a ViewModel, so an emptied store gives the next activity none of it.
    compose.activityRule.scenario.onActivity { it.viewModelStore.clear() }
    recreate(PORTRAIT)

    compose.onNodeWithTag(EXPLORE).assertExists()
    assertPulls(2)
  }

  private fun select(tab: String) {
    compose.onNodeWithText(tab).performClick()
    compose.waitForIdle()
  }

  /** Lets the app settle first, so a late pull would be counted. */
  private fun assertPulls(count: Int) {
    compose.waitForIdle()
    compose.mainClock.advanceTimeBy(2_000)
    compose.waitForIdle()
    assertEquals(count, scheduler.pullsNow)
  }

  private fun recreate(qualifiers: String) {
    compose.waitForIdle()
    RuntimeEnvironment.setQualifiers(qualifiers)
    compose.activityRule.scenario.recreate()
    draw()
  }

  /** Draws [content] the way `MainActivity` does; the wait runs the looper that attaches it. */
  private fun draw() {
    compose.activityRule.scenario.onActivity { it.setContent { content() } }
    compose.waitForIdle()
  }

  private fun show(settings: SettingsStore = FakeSettingsStore()) {
    val context: Context = RuntimeEnvironment.getApplication()
    val tokens = newTokenStore(context)
    val repository = newRepository(database, scheduler)
    val accountSignIn = AccountSignIn(emptyMap(), tokens, repository, aniListClientId = null)
    val calendar = ExploreCalendar(NoTrending, ExploreSessionCache())
    val circuit =
      Circuit.Builder()
        .addPresenterFactory { screen, navigator, _ ->
          when (screen) {
            is ShellScreen -> ShellPresenter(repository, tokens, accountSignIn, scheduler, settings)
            is HomeScreen ->
              HomePresenter(
                navigator,
                repository,
                scheduler,
                settings,
                calendar,
                Clock.fixed(NOW, ZoneOffset.UTC),
              )
            is ExploreScreen ->
              object : Presenter<CircuitUiState> {
                @Composable override fun present(): CircuitUiState = ExploreState
              }
            else -> null
          }
        }
        .addUiFactory { screen, _ ->
          @Suppress("UNCHECKED_CAST")
          (when (screen) {
            is ShellScreen -> ShellUi()
            is HomeScreen -> HomeUi()
            is ExploreScreen ->
              object : Ui<CircuitUiState> {
                @Composable
                override fun Content(state: CircuitUiState, modifier: Modifier) {
                  Box(modifier.testTag(EXPLORE))
                }
              }
            else -> null
          })
            as Ui<CircuitUiState>?
        }
        // The app's own kind of saver: with a no-op one a recreated activity starts a new stack.
        .setCircuitSaver(
          SerializableCircuitSaver(
            listOf(
              CircuitSerializerRegistration {
                it.subclass(HomeScreen::class, HomeScreen.serializer())
                it.subclass(ExploreScreen::class, ExploreScreen.serializer())
              },
            ),
          ),
        )
        .build()
    content = {
      CircuitCompositionLocals(circuit) {
        CircuitContent(screen = ShellScreen, modifier = Modifier)
      }
    }
    draw()
  }

  /**
   * Answers its one settings read only once [answer] completes, as a disk read does when it is
   * slow.
   */
  private class HeldSettingsStore(private val answer: CompletableDeferred<Unit>) : SettingsStore {
    override val settings: Flow<Settings> = flow {
      answer.await()
      emit(Settings())
    }

    override suspend fun update(transform: (Settings) -> Settings) = error("unread")
  }

  /** No desk here holds an anime, so Home never reads the calendar. */
  private object NoTrending : TrendingSource {
    override suspend fun trending(limit: Int, offset: Int) = error("unread")

    override suspend fun trendingAniList(
      page: Int,
      perPage: Int,
      season: String?,
      seasonYear: Int?,
    ) = error("unread")

    override suspend fun tagged(
      tag: String?,
      limit: Int,
      offset: Int,
      airDateFrom: String?,
      airDateTo: String?,
    ) = error("unread")

    override suspend fun calendar() = error("unread")
  }

  private companion object {
    const val EXPLORE = "explore.stub"
  }
}

private const val PORTRAIT = "w412dp-h915dp-port"
private const val LANDSCAPE = "w915dp-h412dp-land"
