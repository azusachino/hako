package com.azusachino.hako.tracking

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.add.details
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.LinkSync
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * AC-64 as the owner asked for it on 2026-12-26: the sheet is quiet about syncing unless they have
 * to act, and its search says what each result is.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h1200dp")
class TrackingSheetUiTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun aSyncedPendingOrRetryingTrackerSaysNothing() {
    show(
      rows =
        listOf(
          row(TrackerId.BANGUMI, LinkSync.Synced),
          row(TrackerId.ANILIST, LinkSync.Pending),
          row(TrackerId.HARDCOVER, LinkSync.Failed("no answer, retrying", retrying = true)),
        ),
    )

    compose.onAllNodesWithTag("tracking.bar", useUnmergedTree = true).assertCountEquals(3)
    compose.onAllNodesWithTag("tracking.problem", useUnmergedTree = true).assertCountEquals(0)
    listOf("synced", "pending", "Retry").forEach {
      compose.onAllNodesWithText(it, substring = true).assertCountEquals(0)
    }
  }

  @Test
  fun aTrackerThatNeedsTheOwnerSaysWhy() {
    show(
      rows =
        listOf(
          row(TrackerId.BANGUMI, LinkSync.SignedOut),
          row(TrackerId.ANILIST, LinkSync.Missing),
          row(TrackerId.HARDCOVER, LinkSync.Failed("page out of range")),
        ),
    )

    compose.onNodeWithText("Signed out. Sign in again in Settings.").assertIsDisplayed()
    compose.onNodeWithText("No longer on ANILIST.").assertIsDisplayed()
    compose
      .onNodeWithText("HARDCOVER refused the last change: page out of range")
      .assertIsDisplayed()
  }

  /** The list alone: a dialog holding a text field never goes idle under Robolectric. */
  @Test
  fun eachMatchSaysWhatItIsAndBindsOnTap() {
    val events = mutableListOf<TrackingSheet.Event>()
    val picking =
      AddScreen.Counterpart(
        plugin = TrackerId.ANILIST,
        query = "Kino",
        candidates =
          listOf(
            candidate("31", "Kino's Journey", format = "Light novel", year = 2000),
            candidate("32", "Kino's Journey (manga)", total = 40),
          ),
        selected = "31",
        searching = false,
        message = null,
      )
    compose.setContent { Column { MatchResults(Kind.MANGA, picking, events::add) } }

    compose.onNodeWithText("Light novel · 2000").assertIsDisplayed()
    // No form and no year: the item's own kind still says what it is.
    compose.onNodeWithText("Manga").assertIsDisplayed()

    compose.onNodeWithText("Kino's Journey (manga)").performClick()

    assertEquals(listOf(TrackingSheet.Event.Bind(TrackerId.ANILIST, "32")), events)
  }

  @Test
  fun aMatchesDetailsCountOnlyWhatTheTrackerCountsClearly() {
    val row = candidate("1", "Title", format = "TV", year = 2024, total = 12)

    assertEquals("TV · 2024 · 12 episodes", row.details(Kind.ANIME))
    assertEquals(
      "Movie · 1 episode",
      row.copy(format = "Movie", year = null, total = 1).details(Kind.ANIME),
    )
    assertEquals(
      "Book · 412 pages",
      row.copy(format = null, year = null, total = 412).details(Kind.BOOK),
    )
    // Chapters or volumes: the tracker does not say which, so neither does the row.
    assertEquals("Manga", row.copy(format = "Manga", year = null, total = 40).details(Kind.MANGA))
  }

  private fun show(
    rows: List<TrackingSheet.Row>,
  ) = compose.setContent {
    TrackingSheet(TrackingSheet.State("item-1", Kind.ANIME, rows, null) {}, onDismiss = {})
  }

  private fun row(tracker: TrackerId, sync: LinkSync) =
    TrackingSheet.Row(
      tracker = tracker,
      displayName = tracker.name,
      bound = true,
      remoteId = "1",
      remoteTitle = "Title on ${tracker.ordinal}",
      status = Status.CURRENT,
      progress = 5,
      total = 12,
      offset = 0,
      sync = sync,
    )

  private fun candidate(
    id: String,
    title: String,
    format: String? = null,
    year: Int? = null,
    total: Int? = null,
  ) =
    AddScreen.Row(
      tracker = TrackerId.ANILIST,
      remoteId = id,
      title = title,
      alternateTitle = null,
      total = total,
      format = format,
      year = year,
    )
}
