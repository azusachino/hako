package com.azusachino.hako.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.azusachino.hako.home.HomeScreen
import com.azusachino.hako.search.SearchScreen
import com.azusachino.hako.settings.SettingsScreen
import com.slack.circuit.foundation.Circuit
import com.slack.circuit.foundation.LocalCircuit
import com.slack.circuit.foundation.navstack.rememberSaveableNavStack
import com.slack.circuit.runtime.CircuitUiState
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
 * AC-57 from the shell Ui's side, at a phone width (411dp, below the 600dp rail break): the 3-tab
 * `NavigationBar` with no rail and no Search FAB, the flat top bar carrying Search, the tonal Sync
 * pill and Settings, and the selected tab's content under them. The screen is driven from a state
 * the tests build, the way the presenter hands one, over a Circuit whose screens draw a marker.
 * Source: <https://developer.android.com/develop/ui/compose/testing>.
 */
@RunWith(RobolectricTestRunner::class)
class ShellUiTest {
  @get:Rule val compose = createComposeRule()

  private val events = mutableListOf<ShellScreen.Event>()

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

  private fun show() {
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
              Text(marker(screen), modifier)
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
        Box(Modifier) {
          ShellUi()
            .Content(
              ShellScreen.State(
                selected = Destination.HOME,
                sync = SyncPill.SYNCED,
                navStack = navStack,
                eventSink = events::add,
              ),
              Modifier,
            )
        }
      }
    }
  }

  /** AC-57: below 600dp the shell is a 3-tab bottom bar and no rail. */
  @Test
  fun theBottomBarHasThreeTabsAndNoRail() {
    show()

    compose.onNodeWithTag("shell.navigationBar").assertIsDisplayed()
    // The top bar titles the selected tab, so "Home" is both the title and the tab label.
    compose.onAllNodesWithText("Home")[0].assertIsDisplayed()
    compose.onNodeWithText("Collection").assertIsDisplayed()
    compose.onNodeWithText("Stats").assertIsDisplayed()
    compose.onNodeWithTag("shell.navigationRail").assertDoesNotExist()
    compose.onNodeWithTag("shell.searchFab").assertDoesNotExist()
  }

  /**
   * AC-57: the top bar carries Search, the Sync pill and Settings; Home's content shows under it.
   */
  @Test
  fun theTopBarCarriesSearchTheSyncPillAndSettings() {
    show()

    compose.onNodeWithTag("shell.search").assertIsDisplayed()
    compose.onNodeWithTag("shell.syncPill").assertIsDisplayed()
    compose.onNodeWithText("Synced").assertIsDisplayed()
    compose.onNodeWithTag("shell.settings").assertIsDisplayed()
    compose.onNodeWithText("HOME_CONTENT").assertIsDisplayed()
  }

  /**
   * AC-57: the bar and the top bar send the presenter their events, and nothing navigates itself.
   */
  @Test
  fun theBarAndTheTopBarSendTheirEvents() {
    show()

    compose.onNodeWithText("Collection").performClick()
    compose.onNodeWithTag("shell.search").performClick()
    compose.onNodeWithTag("shell.syncPill").performClick()
    compose.onNodeWithTag("shell.settings").performClick()

    assertEquals(
      listOf(
        ShellScreen.Event.Select(Destination.COLLECTION),
        ShellScreen.Event.OpenSearch,
        ShellScreen.Event.Sync,
        ShellScreen.Event.OpenSettings,
      ),
      events,
    )
  }
}
