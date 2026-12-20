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
import com.azusachino.hako.core.model.TrackerId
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
 * `NavigationRail` with the five tabs and no leading Search FAB — Explore is one of them — no
 * bottom bar, and the same flat top bar with the tab's title and the Sync pill. Source:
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

  /** AC-57: from 600dp up, the shell is a rail with the five tabs and no bottom bar. */
  @Test
  fun theRailHasTheFiveTabsAndNoBottomBar() {
    show()

    compose.onNodeWithTag("shell.navigationRail").assertIsDisplayed()
    compose.onNodeWithTag("shell.searchFab").assertDoesNotExist()
    // The top bar titles the selected tab, so "Home" is both the title and the tab label.
    compose.onAllNodesWithText("Home")[0].assertIsDisplayed()
    for (label in listOf("Collection", "Explore", "Stats", "Settings")) {
      compose.onNodeWithText(label).assertIsDisplayed()
    }
    compose.onNodeWithTag("shell.navigationBar").assertDoesNotExist()
    compose.onNodeWithTag("shell.search").assertDoesNotExist()
    compose.onNodeWithTag("shell.settings").assertDoesNotExist()
    compose.onNodeWithTag("shell.syncPill").assertIsDisplayed()
  }

  /** AC-57: the rail selects tabs and the pill opens the per-tracker sheet (2026-12-20). */
  @Test
  fun theRailAndThePillSendTheirEvents() {
    show()

    compose.onNodeWithText("Stats").performClick()
    compose.onNodeWithText("Explore").performClick()
    compose.onNodeWithTag("shell.syncPill").performClick()

    assertEquals(
      listOf(
        ShellScreen.Event.Select(Destination.STATS),
        ShellScreen.Event.Select(Destination.EXPLORE),
      ),
      events,
    )
    compose.onNodeWithText("Sync now").assertIsDisplayed()
  }
}
