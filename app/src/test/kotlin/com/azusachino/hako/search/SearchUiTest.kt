package com.azusachino.hako.search

import android.view.View
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.azusachino.hako.core.model.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The owner's phone review of 74ce72c from the screen's side: the stock `SearchBar` sits inside the
 * status-bar insets (the hand-made outlined pill drew its focused border across the clock), a query
 * in flight shows the progress bar rather than a bare *Create local item*, and typing reaches the
 * presenter as `ChangeQuery` with a trailing clear. The screen is driven from a state the tests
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
