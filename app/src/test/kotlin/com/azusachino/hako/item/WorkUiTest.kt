package com.azusachino.hako.item

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A remote work's page (owner request 2026-12-20): the shared Mihon-fashion page drawn from what
 * the tapped row carried, its first action the primary *Add to tracking* that opens the add flow —
 * and no status, no episode ticks: they belong to a work already in the collection.
 */
@RunWith(RobolectricTestRunner::class)
class WorkUiTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun thePageDrawsTheRowAndItsAddAction() {
    compose.setContent { WorkUi().Content(state(), Modifier) }

    // The title matches twice — the header's and Mihon's toolbar's, which composes faded until the
    // header scrolls away — so the claim is that it is drawn, not that it is drawn once.
    compose.onAllNodesWithText("SAKAMOTO DAYS").onFirst().assertIsDisplayed()
    compose.onNodeWithText("坂本日常").assertIsDisplayed()
    // The episode count as the header's info row, and the list itself, unticked.
    compose.onNodeWithText("Anime · 11 episodes").assertIsDisplayed()
    compose.onNodeWithText("11 episodes").assertIsDisplayed()
    compose.onNodeWithText("Episode 1").assertIsDisplayed()
    compose.onNodeWithContentDescription("Episode 1 watched").assertDoesNotExist()
    // Status and tracking belong to a tracked work; the add action is the page's first button.
    compose.onNodeWithTag("item.status").assertDoesNotExist()
    compose.onNodeWithTag("item.tracking").assertDoesNotExist()
    compose.onNodeWithTag("work.add").assertIsDisplayed()
  }

  @Test
  fun theAddActionOpensTheAddFlowWithTheTapSOwnPick() {
    val events = mutableListOf<WorkScreen.Event>()
    compose.setContent { WorkUi().Content(state().copy(eventSink = events::add), Modifier) }

    compose.onNodeWithTag("work.add").performClick()

    assertEquals(listOf<WorkScreen.Event>(WorkScreen.Event.Add), events)
  }

  /**
   * The owner's round-2 review: the pushed sheet drew a blank grey screen over the work — the add
   * sheet draws over the still-visible page instead.
   */
  @Test
  fun theAddSheetDrawsOverTheStillVisiblePage() {
    compose.setContent { WorkUi().Content(state().copy(add = ADD_STATE), Modifier) }

    compose.onNodeWithText("Add to Collection").assertIsDisplayed()
    compose.onNodeWithText("Mark Finished").assertIsDisplayed()
    // The page is still there behind the sheet.
    compose.onAllNodesWithText("SAKAMOTO DAYS").onFirst().assertIsDisplayed()
  }

  private fun state() =
    WorkScreen.State(
      title = "SAKAMOTO DAYS",
      coverUrl = null,
      otherNames = listOf("坂本日常"),
      kind = Kind.ANIME,
      total = 11,
      subject = null,
      bangumiId = "496617",
      eventSink = {},
    )

  private companion object {
    /** The sheet's state as an open hosted sheet carries it. */
    val ADD_STATE =
      AddScreen.State(
        kind = Kind.ANIME,
        picked =
          AddScreen.Row(
            tracker = TrackerId.BANGUMI,
            remoteId = "496617",
            title = "SAKAMOTO DAYS",
            alternateTitle = "坂本日常",
          ),
        total = 11,
        counterparts = emptyList(),
        loading = false,
        saving = false,
        message = null,
        eventSink = {},
      )
  }
}
