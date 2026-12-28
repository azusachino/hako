package com.azusachino.hako.search

import android.view.View
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import com.azusachino.hako.core.model.Kind
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The owner's phone review of 74ce72c from the screen's side: the stock search field sits inside
 * the status-bar insets (the hand-made outlined pill drew its focused border across the clock), a
 * query in flight shows the progress bar rather than a bare *Create local item*, and typing reaches
 * the presenter as `ChangeQuery` with a trailing clear. The screen is driven from a state the tests
 * build, the way the presenter hands it one. Source:
 * <https://developer.android.com/develop/ui/compose/testing>.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h1200dp")
class SearchUiTest {
  @get:Rule val compose = createComposeRule()

  /**
   * The field's top edge sits at or below the status-bar inset the screen itself reads. The test
   * window carries no real insets (Robolectric hands the window an empty `InsetsState`), so the
   * review's status bar is dispatched straight into the composed view — the same insets
   * `statusBarsPadding()` consumes.
   */
  @Test
  fun theSearchFieldSitsBelowTheStatusBarInset() {
    var statusBarTop = -1
    var view: View? = null
    compose.setContent {
      statusBarTop = WindowInsets.statusBars.getTop(LocalDensity.current)
      view = LocalView.current
      SearchUi().Content(state(), Modifier)
    }
    compose.waitForIdle()
    view!!.dispatchApplyWindowInsets(
      android.view.WindowInsets.Builder()
        .setInsets(
          android.view.WindowInsets.Type.statusBars(),
          android.graphics.Insets.of(0, STATUS_BAR, 0, 0),
        )
        .build(),
    )
    compose.waitForIdle()

    assertTrue(
      "expected a status-bar inset in the test window, got $statusBarTop",
      statusBarTop > 0,
    )
    val field = compose.onNodeWithTag("search.field").fetchSemanticsNode().boundsInRoot
    assertTrue(
      "search field top ${field.top} sits below the status bar $statusBarTop",
      field.top >= statusBarTop,
    )
  }

  /** AC-59: a query in flight shows the progress bar above the pre-search surface. */
  @Test
  fun aQueryInFlightShowsProgress() {
    compose.setContent { SearchUi().Content(state(searching = true), Modifier) }

    compose.onNodeWithTag("search.progress").assertIsDisplayed()
    compose.onNodeWithText("Create local item").assertIsDisplayed()
  }

  /** AC-59: nothing in flight, no progress bar. */
  @Test
  fun noProgressWhenNothingIsInFlight() {
    compose.setContent { SearchUi().Content(state(), Modifier) }

    compose.onNodeWithTag("search.progress").assertDoesNotExist()
  }

  /** AC-59: typing echoes `ChangeQuery` to the presenter and offers a trailing clear. */
  @Test
  fun typingEchoesToThePresenterAndOffersAClear() {
    val events = mutableListOf<SearchScreen.Event>()
    var query by mutableStateOf("")
    compose.setContent {
      // The presenter's contract: `State.query` is the last query it was told, which is what the
      // trailing clear's visibility reads.
      SearchUi()
        .Content(
          state(
            query = query,
            onEvent = {
              if (it is SearchScreen.Event.ChangeQuery) query = it.query
              events.add(it)
            },
          ),
          Modifier,
        )
    }
    compose.onNodeWithTag("search.field").performTextInput("sakamoto")
    compose.waitForIdle()

    assertTrue(events.contains(SearchScreen.Event.ChangeQuery("sakamoto")))
    compose.onNodeWithContentDescription("Clear").assertIsDisplayed()

    compose.onNodeWithContentDescription("Clear").performClick()

    assertEquals(SearchScreen.Event.ChangeQuery(""), events.last())
  }

  /**
   * The clear button empties the query — the presenter clears the results with it — and keeps the
   * focus in the field, so the next query costs no tap on the field.
   */
  @Test
  fun theClearButtonClearsTheQueryAndKeepsTheFieldFocused() {
    val events = mutableListOf<SearchScreen.Event>()
    var query by mutableStateOf("")
    compose.setContent {
      SearchUi()
        .Content(
          state(
            query = query,
            onEvent = {
              if (it is SearchScreen.Event.ChangeQuery) query = it.query
              events.add(it)
            },
          ),
          Modifier,
        )
    }
    compose.onNodeWithTag("search.field").performTextInput("frieren")
    compose.waitForIdle()
    compose.onNodeWithContentDescription("Clear").assertIsDisplayed()

    compose.onNodeWithContentDescription("Clear").performClick()
    compose.waitForIdle()

    assertEquals(SearchScreen.Event.ChangeQuery(""), events.last())
    compose.onNodeWithContentDescription("Clear").assertDoesNotExist()
    compose.onNodeWithTag("search.field").assertIsFocused()
  }

  /**
   * AC-59: Search opens ready to type — the field takes focus once and asks the platform for the
   * keyboard. `performTextInput` bypasses the keyboard, so this watches the session request itself:
   * the stock state-based `SearchBar` swallows it before it leaves the field.
   */
  @Test
  fun openingSearchFocusesTheFieldAndAsksForTheKeyboard() {
    var keyboardRequests = 0
    compose.setContent {
      CountKeyboardRequests({ keyboardRequests++ }) { SearchUi().Content(state(), Modifier) }
    }
    compose.waitForIdle()

    compose.onNodeWithTag("search.field").assertIsFocused()
    assertTrue("the field never asked for the keyboard", keyboardRequests > 0)
  }

  /** AC-59: coming back to Search (Back, a rotation) steals no focus; a tap still asks. */
  @Test
  fun aRestoredSearchLeavesTheKeyboardClosedUntilTheFieldIsTapped() {
    var keyboardRequests = 0
    val restoration = StateRestorationTester(compose)
    restoration.setContent {
      CountKeyboardRequests({ keyboardRequests++ }) { SearchUi().Content(state(), Modifier) }
    }
    compose.waitForIdle()
    restoration.emulateSavedInstanceStateRestore()
    compose.waitForIdle()
    compose.onNodeWithTag("search.field").assertIsNotFocused()
    keyboardRequests = 0

    compose.onNodeWithTag("search.field").performClick()
    compose.waitForIdle()

    compose.onNodeWithTag("search.field").assertIsFocused()
    assertTrue("a tap never asked for the keyboard", keyboardRequests > 0)
  }

  /** AC-59: the keyboard's Search key searches and puts the keyboard away, off the results. */
  @Test
  fun theSearchKeySearchesAndHidesTheKeyboard() {
    val events = mutableListOf<SearchScreen.Event>()
    var hides = 0
    val keyboard =
      object : SoftwareKeyboardController {
        override fun show() = Unit

        override fun hide() {
          hides++
        }
      }
    compose.setContent {
      CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
        SearchUi().Content(state(query = "frieren", onEvent = events::add), Modifier)
      }
    }

    compose.onNodeWithTag("search.field").performImeAction()
    compose.waitForIdle()

    assertTrue(events.contains(SearchScreen.Event.Search))
    assertEquals(1, hides)
  }

  @OptIn(ExperimentalComposeUiApi::class)
  @Composable
  private fun CountKeyboardRequests(onRequest: () -> Unit, content: @Composable () -> Unit) {
    InterceptPlatformTextInput(
      interceptor = { _, _ ->
        onRequest()
        awaitCancellation()
      },
      content = content,
    )
  }

  private fun state(
    query: String = "",
    searching: Boolean = false,
    onEvent: (SearchScreen.Event) -> Unit = {},
  ): SearchScreen.State =
    SearchScreen.State(
      kind = Kind.ANIME,
      pinned = emptyList(),
      query = query,
      recents = emptyList(),
      results = emptyList(),
      failures = emptyMap(),
      signedOut = emptyList(),
      searching = searching,
      searched = false,
      eventSink = onEvent,
    )

  private companion object {
    /** The dispatched status-bar height, in pixels at the test's density. */
    private const val STATUS_BAR = 48
  }
}
