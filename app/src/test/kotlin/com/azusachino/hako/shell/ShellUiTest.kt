package com.azusachino.hako.shell

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.home.HomeScreen
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.search.SearchScreen
import com.azusachino.hako.settings.SettingsScreen
import com.slack.circuit.foundation.Circuit
import com.slack.circuit.foundation.LocalCircuit
import com.slack.circuit.foundation.navstack.rememberSaveableNavStack
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.navigation.NavStack
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.screen.CircuitSaver
import com.slack.circuit.runtime.screen.LocalCircuitSaver
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.runtime.ui.Ui
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-57 from the shell Ui's side, at a phone width (411dp, below the 600dp rail break): the
 * five-tab `NavigationBar` with no rail, the flat top bar carrying the tab's title and the tonal
 * Sync pill and nothing else, that bar stepping aside for a pushed screen's own, and the selected
 * tab's content under them. The screen is driven from a state the tests build, the way the
 * presenter hands one, over a Circuit whose screens draw a marker. Source:
 * <https://developer.android.com/develop/ui/compose/testing>.
 */
@RunWith(RobolectricTestRunner::class)
class ShellUiTest {
  @get:Rule val compose = createComposeRule()

  private val events = mutableListOf<ShellScreen.Event>()

  /** The stack `show()` builds, so a test can push a screen the way a tab's content does. */
  private lateinit var navStack: NavStack<out NavStack.Record>

  private lateinit var view: View

  /** One state for every fake screen; the markers, not the states, are what this test reads. */
  private object FakeState : CircuitUiState

  private fun marker(screen: Screen): String =
    when (screen) {
      HomeScreen -> "HOME_CONTENT"
      CollectionScreen -> "COLLECTION_CONTENT"
      StatsScreen -> "STATS_CONTENT"
      SearchScreen -> "SEARCH_CONTENT"
      SettingsScreen -> "SETTINGS_CONTENT"
      else -> "OTHER_CONTENT"
    }

  private fun show(signedIn: Set<TrackerId> = setOf(TrackerId.ANILIST)) {
    val circuit =
      Circuit.Builder()
        .addPresenterFactory { _, _, _ ->
          object : Presenter<CircuitUiState> {
            @Composable override fun present(): CircuitUiState = FakeState
          }
        }
        .addUiFactory { screen, _ ->
          object : Ui<CircuitUiState> {
            @Composable
            override fun Content(state: CircuitUiState, modifier: Modifier) {
              view = LocalView.current
              // Search is the screen that pads for the keyboard.
              if (screen == SearchScreen) {
                Box(modifier.fillMaxSize().imePadding().testTag("search.content"))
              } else {
                Text(marker(screen), modifier)
              }
            }
          }
        }
        .build()
    compose.setContent {
      CompositionLocalProvider(
        LocalCircuit provides circuit,
        LocalCircuitSaver provides CircuitSaver.NoOp,
      ) {
        val navStack = rememberSaveableNavStack(root = Destination.HOME.screen)
        this@ShellUiTest.navStack = navStack
        Box(Modifier) {
          ShellUi()
            .Content(
              ShellScreen.State(
                selected = Destination.HOME,
                sync = SyncPill.SYNCED,
                signedIn = signedIn,
                navStack = navStack,
                eventSink = events::add,
              ),
              Modifier,
            )
        }
      }
    }
  }

  /** AC-57: below 600dp the shell is a five-tab bottom bar and no rail. */
  @Test
  fun theBottomBarHasFiveTabsAndNoRail() {
    show()

    compose.onNodeWithTag("shell.navigationBar").assertIsDisplayed()
    // The top bar titles the selected tab, so "Home" is both the title and the tab label.
    compose.onAllNodesWithText("Home")[0].assertIsDisplayed()
    for (label in listOf("Collection", "Explore", "Stats", "Settings")) {
      compose.onNodeWithText(label).assertIsDisplayed()
    }
    compose.onNodeWithTag("shell.navigationRail").assertDoesNotExist()
    compose.onNodeWithTag("shell.searchFab").assertDoesNotExist()
  }

  /**
   * AC-57 as decided on 2026-12-19: the top bar carries the tab's title and the Sync pill, and no
   * Search or Settings action — they are tabs now; Home's content shows under it.
   */
  @Test
  fun theTopBarCarriesTheTitleAndTheSyncPillAlone() {
    show()

    compose.onNodeWithTag("shell.topBar").assertIsDisplayed()
    compose.onNodeWithTag("shell.search").assertDoesNotExist()
    compose.onNodeWithTag("shell.settings").assertDoesNotExist()
    compose.onNodeWithTag("shell.syncPill").assertIsDisplayed()
    compose.onNodeWithText("Synced").assertIsDisplayed()
    compose.onNodeWithText("HOME_CONTENT").assertIsDisplayed()
  }

  /**
   * The owner's defect of 2026-12-19: a pushed screen's own title rendered under the tab's. The
   * shell's bar steps aside while a screen sits above the root — the screen's own bar is the one
   * shown — and comes back on the root; the tabs stay throughout.
   */
  @Test
  fun theTopBarStepsAsideForAPushedScreenAndReturnsAtTheRoot() {
    show()

    compose.runOnIdle { navStack.push(ItemScreen("a1")) }

    compose.onNodeWithText("OTHER_CONTENT").assertIsDisplayed()
    compose.onNodeWithTag("shell.topBar").assertDoesNotExist()
    compose.onNodeWithTag("shell.syncPill").assertDoesNotExist()
    compose.onNodeWithTag("shell.navigationBar").assertIsDisplayed()

    compose.runOnIdle { navStack.pop() }

    compose.onNodeWithText("HOME_CONTENT").assertIsDisplayed()
    compose.onNodeWithTag("shell.topBar").assertIsDisplayed()
    compose.onNodeWithTag("shell.syncPill").assertIsDisplayed()
  }

  /**
   * A pushed screen that pads for the keyboard ends where the keyboard starts: the tab bar's height
   * is already behind the keyboard and must not be counted a second time.
   */
  @Test
  fun aScreenPaddedForTheKeyboardEndsAtTheKeyboardsTop() {
    show()
    compose.runOnIdle { navStack.push(SearchScreen) }
    compose.waitForIdle()

    compose.runOnIdle {
      view.dispatchApplyWindowInsets(
        android.view.WindowInsets.Builder()
          .setInsets(
            android.view.WindowInsets.Type.ime(),
            android.graphics.Insets.of(0, 0, 0, KEYBOARD),
          )
          .build(),
      )
    }
    compose.waitForIdle()

    val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
    val content = compose.onNodeWithTag("search.content").fetchSemanticsNode().boundsInRoot
    assertEquals(root.bottom - KEYBOARD, content.bottom, 1f)
  }

  /**
   * AC-37 (2026-12-20): the pill's tap opens the per-tracker sheet, whose *Sync now* is what sends
   * the pull-and-drain event the tap itself used to send.
   */
  @Test
  fun thePillOpensTheSheetWhoseSyncNowSendsTheSync() {
    show()

    compose.onNodeWithTag("shell.syncPill").performClick()

    compose.onNodeWithText("Sync status").assertIsDisplayed()
    compose.onNodeWithText("AniList — synced").assertIsDisplayed()
    compose.onNodeWithText("Sync now").performClick()

    assertEquals(listOf(ShellScreen.Event.Sync), events)
  }

  /** AC-37 (2026-12-20): with no tracker signed in, the bar carries no pill at all. */
  @Test
  fun thePillHidesWhenNoTrackerIsSignedIn() {
    show(signedIn = emptySet())

    compose.onNodeWithTag("shell.topBar").assertIsDisplayed()
    compose.onNodeWithTag("shell.syncPill").assertDoesNotExist()
  }

  /**
   * AC-57: the bar and the pill sheet send the presenter their events, and nothing navigates
   * itself.
   */
  @Test
  fun theBarAndThePillSendTheirEvents() {
    show()

    compose.onNodeWithText("Collection").performClick()
    compose.onNodeWithText("Explore").performClick()
    compose.onNodeWithText("Settings").performClick()
    compose.onNodeWithTag("shell.syncPill").performClick()

    assertEquals(
      listOf(
        ShellScreen.Event.Select(Destination.COLLECTION),
        ShellScreen.Event.Select(Destination.EXPLORE),
        ShellScreen.Event.Select(Destination.SETTINGS),
      ),
      events,
    )
  }

  private companion object {
    /** The dispatched keyboard height in pixels, taller than the tab bar. */
    private const val KEYBOARD = 200
  }
}
