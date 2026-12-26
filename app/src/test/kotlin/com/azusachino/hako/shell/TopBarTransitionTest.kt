package com.azusachino.hako.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import com.azusachino.hako.home.HomeScreen
import com.azusachino.hako.item.ItemScreen
import com.slack.circuit.foundation.Circuit
import com.slack.circuit.foundation.CircuitCompositionLocals
import com.slack.circuit.foundation.navstack.rememberSaveableNavStack
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.navigation.NavStack
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.screen.CircuitSaver
import com.slack.circuit.runtime.screen.LocalCircuitSaver
import com.slack.circuit.runtime.ui.Ui
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #86: the shell's top bar leaves and returns with the page it belongs to, so neither page moves up
 * or down while one replaces the other.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class TopBarTransitionTest {
  @get:Rule val compose = createComposeRule()

  private lateinit var navStack: NavStack<out NavStack.Record>

  private object StubState : CircuitUiState

  @Test fun noPageMovesVerticallyWhileADetailPageOpensAndCloses() = openAndClose()

  @Test
  @Config(qualifiers = "w915dp-h412dp")
  fun neitherPageNorRailMovesVerticallyOnAWideScreen() = openAndClose(RAIL)

  private fun openAndClose(vararg fixed: String) {
    show()
    val bar = compose.onNodeWithTag(BAR).fetchSemanticsNode().boundsInRoot
    assertEquals("the root page starts below the bar", listOf(bar.bottom), tops(ROOT))

    val open = topsWhile(ROOT, PUSHED, BAR, *fixed) { push() }
    assertEquals("the root page while leaving", setOf(bar.bottom), open.getValue(ROOT))
    assertEquals("the detail page while arriving", setOf(0f), open.getValue(PUSHED))
    assertEquals("the bar while leaving", setOf(bar.top), open.getValue(BAR))
    compose.onNodeWithTag(BAR).assertDoesNotExist()

    val close = topsWhile(ROOT, PUSHED, BAR, *fixed) { navStack.pop() }
    assertEquals("the root page while arriving", setOf(bar.bottom), close.getValue(ROOT))
    assertEquals("the detail page while leaving", setOf(0f), close.getValue(PUSHED))
    compose.onNodeWithTag(BAR).assertExists()

    for (tag in fixed) assertEquals(tag, 1, (open.getValue(tag) + close.getValue(tag)).size)
  }

  private fun push() {
    assertTrue(navStack.push(ItemScreen("a1")))
  }

  /** Every distinct top each tag had, sampled on each frame of the transition [action] starts. */
  private fun topsWhile(vararg tags: String, action: () -> Unit): Map<String, Set<Float>> {
    compose.mainClock.autoAdvance = false
    compose.runOnUiThread { action() }
    val seen = tags.associateWith { mutableSetOf<Float>() }
    repeat(FRAMES) {
      compose.mainClock.advanceTimeByFrame()
      for (tag in tags) seen.getValue(tag) += tops(tag)
    }
    compose.mainClock.autoAdvance = true
    compose.waitForIdle()
    return seen
  }

  private fun tops(tag: String): List<Float> =
    compose.onAllNodesWithTag(tag).fetchSemanticsNodes().map { it.positionInRoot.y }

  private fun show() {
    val circuit =
      Circuit.Builder()
        .addPresenterFactory { _, _, _ ->
          object : Presenter<CircuitUiState> {
            @Composable override fun present(): CircuitUiState = StubState
          }
        }
        .addUiFactory { screen, _ ->
          object : Ui<CircuitUiState> {
            @Composable
            override fun Content(state: CircuitUiState, modifier: Modifier) {
              Box(modifier.fillMaxSize().testTag(if (screen == HomeScreen) ROOT else PUSHED))
            }
          }
        }
        .build()
    compose.setContent {
      CircuitCompositionLocals(circuit) {
        CompositionLocalProvider(LocalCircuitSaver provides CircuitSaver.NoOp) {
          val stack = rememberSaveableNavStack(root = HomeScreen)
          navStack = stack
          ShellUi()
            .Content(
              ShellScreen.State(
                selected = Destination.HOME,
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

  private companion object {
    const val ROOT = "stub.root"
    const val PUSHED = "stub.pushed"
    const val BAR = "shell.topBar"
    const val RAIL = "shell.navigationRail"

    /** 400 ms of 16 ms frames: longer than the 300 ms the transition takes. */
    const val FRAMES = 25
  }
}
