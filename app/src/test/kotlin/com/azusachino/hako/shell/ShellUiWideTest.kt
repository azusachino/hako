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
import org.robolectric.annotation.Config

/**
 * AC-57 from the shell Ui's side, at a tablet width (800dp, at and above the 600dp rail break): a
 * `NavigationRail` with the three tabs and the leading flat Search FAB, no bottom bar, and the same
 * flat top bar with Search, the Sync pill and Settings. Source:
 * <https://developer.android.com/develop/ui/compose/testing>.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h1200dp")
class ShellUiWideTest {
  @get:Rule val compose = createComposeRule()

  private val events = mutableListOf<ShellScreen.Event>()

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

  /** AC-57: from 600dp up, the shell is a rail with a leading Search FAB and no bottom bar. */
  @Test
  fun theRailHasTheTabsAndTheSearchFabAndNoBottomBar() {
    show()

    compose.onNodeWithTag("shell.navigationRail").assertIsDisplayed()
    compose.onNodeWithTag("shell.searchFab").assertIsDisplayed()
    // The top bar titles the selected tab, so "Home" is both the title and the tab label.
    compose.onAllNodesWithText("Home")[0].assertIsDisplayed()
    compose.onNodeWithText("Collection").assertIsDisplayed()
    compose.onNodeWithText("Stats").assertIsDisplayed()
    compose.onNodeWithTag("shell.navigationBar").assertDoesNotExist()
  }

  /** AC-57: the top bar stays, the FAB opens Search, and the rail selects tabs. */
  @Test
  fun theFabAndTheRailSendTheirEvents() {
    show()

    compose.onNodeWithTag("shell.searchFab").performClick()
    compose.onNodeWithText("Stats").performClick()

    assertEquals(
      listOf(ShellScreen.Event.OpenSearch, ShellScreen.Event.Select(Destination.STATS)),
      events,
    )
  }
}
