package com.azusachino.hako.item

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.LinkSync
import com.azusachino.hako.tracking.TrackingSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * AC-31's tracker cards: each card says what that tracker itself holds — its own status beside its
 * own progress — and not just the name it has for the work. A link that has confirmed no status yet
 * falls back to the progress line alone rather than printing nothing. Sources:
 * <https://developer.android.com/develop/ui/compose/testing> for the rule and
 * <https://robolectric.org/device-configuration/> for the window, Robolectric's default screen
 * being too short for the header and both cards to share it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h1200dp")
class ItemUiTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun aTrackerCardShowsThatTrackersOwnStatusBesideItsProgress() {
    compose.setContent {
      ItemUi()
        .Content(
          state(
            ItemScreen.TrackerRow(
              tracker = TrackerId.BANGUMI,
              title = "Sousou no Frieren",
              status = Status.CURRENT,
              progress = 4,
              state = LinkSync.Synced,
            ),
            ItemScreen.TrackerRow(
              tracker = TrackerId.ANILIST,
              title = "Frieren: Beyond Journey's End",
              status = Status.PAUSED,
              progress = 7,
              state = LinkSync.Pending,
            ),
          ),
          Modifier,
        )
    }

    compose.onNodeWithText("Current · Episode 4").assertIsDisplayed()
    compose.onNodeWithText("Paused · Episode 7").assertIsDisplayed()
  }

  @Test
  fun aTrackerThatConfirmedNoStatusFallsBackToItsProgress() {
    compose.setContent {
      ItemUi()
        .Content(
          state(
            ItemScreen.TrackerRow(
              tracker = TrackerId.HARDCOVER,
              title = null,
              status = null,
              progress = null,
              state = LinkSync.Missing,
            ),
          ),
          Modifier,
        )
    }

    compose.onNodeWithText("No progress read yet").assertIsDisplayed()
  }

  /**
   * AC-32: a related card draws the tracker's own relation label under the title, and a card the
   * library already links carries a badge saying so.
   */
  @Test
  fun aRelatedCardShowsItsTitleItsRelationAndItsInLibraryBadge() {
    compose.setContent {
      ItemUi()
        .Content(
          state(
            related =
              ItemScreen.Related(
                cards =
                  listOf(
                    ItemScreen.RelatedCard(
                      tracker = TrackerId.BANGUMI,
                      remoteId = "2001",
                      kind = Kind.ANIME,
                      title = "续集标题",
                      relation = "续集",
                      coverUrl = null,
                      inLibrary = true,
                    ),
                  ),
              ),
          ),
          Modifier,
        )
    }

    compose.onNodeWithText("Related").assertIsDisplayed()
    compose.onNodeWithText("续集标题").assertIsDisplayed()
    compose.onNodeWithText("续集").assertIsDisplayed()
    compose.onNodeWithContentDescription("In your library").assertIsDisplayed()
  }

  /** AC-32: a failed read is one line and a Retry, and nothing else on the page changes. */
  @Test
  fun aFailedRelatedReadShowsOneLineAndRetry() {
    compose.setContent {
      ItemUi().Content(state(related = ItemScreen.Related(failed = true)), Modifier)
    }

    compose.onNodeWithText("Couldn't load related works").assertIsDisplayed()
    compose.onNodeWithText("Retry").assertIsDisplayed()
  }

  /** AC-32: no related works is no section at all — not an empty heading. */
  @Test
  fun anItemWithNoRelatedWorksDrawsNoSection() {
    compose.setContent { ItemUi().Content(state(), Modifier) }

    compose.onNodeWithText("Related").assertDoesNotExist()
  }

  /**
   * The owner's phone review (2026-12-20, round 3): before the library's first emission the page
   * draws an empty header frame — no "(untitled)" headline, no first-letter poster, no *gone*
   * ghost.
   */
  @Test
  fun aPreLoadFrameDrawsNoTitleNoPosterAndNoGoneGhost() {
    compose.setContent { ItemUi().Content(state().copy(loaded = false), Modifier) }

    compose.onNodeWithText("Sousou no Frieren").assertDoesNotExist()
    compose.onNodeWithText("(untitled)").assertDoesNotExist()
    compose.onNodeWithTag("item.poster").assertDoesNotExist()
    compose.onNodeWithText("This item is no longer in the library.").assertDoesNotExist()
  }

  /**
   * AC-63's hero: the app's title, the sharp `0.65` poster, the multi-language names under it, the
   * `Tracking` summary button, and the remove control in the overflow.
   */
  @Test
  fun theHeroDrawsTheTitlesThePosterAndTheTrackingButton() {
    compose.setContent {
      ItemUi()
        .Content(
          state(
            otherTitles = listOf("葬送のフリーレン", "Frieren: Beyond Journey's End"),
            trackingSummary = "2 trackers · Synced",
          ),
          Modifier,
        )
    }

    compose.onNodeWithText("Sousou no Frieren").assertIsDisplayed()
    compose.onNodeWithText("葬送のフリーレン").assertIsDisplayed()
    compose.onNodeWithText("Frieren: Beyond Journey's End").assertIsDisplayed()
    compose.onNodeWithTag("item.poster").assertIsDisplayed()
    compose.onNodeWithTag("item.tracking").assertIsDisplayed()
    compose.onNodeWithText("Tracking · 2 trackers · Synced").assertIsDisplayed()
    compose.onNodeWithTag("item.overflow").assertIsDisplayed()
  }

  /** AC-64: the `Tracking` button opens the sheet with its rows and 2-cell bars. */
  @Test
  fun theTrackingButtonOpensTheSheet() {
    compose.setContent { ItemUi().Content(state(), Modifier) }

    compose.onNodeWithTag("item.tracking").performClick()

    compose.onNodeWithText("Bangumi").assertIsDisplayed()
    compose.onNodeWithTag("tracking.bar", useUnmergedTree = true).assertExists()
    // The bar's second cell: the link's own progress over the total it reported.
    compose.onNodeWithText("5 / 12").assertIsDisplayed()
  }

  /** AC-63: the item's own activity rows draw their summary and their source badge. */
  @Test
  fun theActivityRowsDrawTheirSummaryAndBadge() {
    compose.setContent {
      ItemUi()
        .Content(
          state(
            activity =
              listOf(
                ItemScreen.ActivityRow(
                  summary = "+1 → 7",
                  badge = "Local",
                  source = com.azusachino.hako.core.activity.ActivitySource.LOCAL,
                  timestamp = java.time.Instant.EPOCH,
                ),
                ItemScreen.ActivityRow(
                  summary = "-1 → 6",
                  badge = "Pulled",
                  source = com.azusachino.hako.core.activity.ActivitySource.REMOTE_PULL,
                  timestamp = java.time.Instant.EPOCH,
                ),
              ),
          ),
          Modifier,
        )
    }

    compose.onNodeWithText("Activity").assertIsDisplayed()
    compose.onNodeWithText("+1 → 7").assertIsDisplayed()
    compose.onNodeWithText("-1 → 6").assertIsDisplayed()
    compose.onNodeWithText("Pulled").assertIsDisplayed()
  }

  /**
   * The owner's round-2 phone review (2026-12-20): the + control sits after the centered progress
   * label and sends AC-10's one event below a known total. `ItemScreen` carries no decrement event,
   * so there is no − control to drive.
   */
  @Test
  fun thePlusControlSendsIncrementBelowTheTotal() {
    val events = mutableListOf<ItemScreen.Event>()
    compose.setContent {
      ItemUi()
        .Content(
          state(progress = 27, total = 28).copy(eventSink = events::add),
          Modifier,
        )
    }

    compose.onNodeWithTag("item.increment").assertIsEnabled().performClick()

    assertEquals(listOf<ItemScreen.Event>(ItemScreen.Event.Increment), events)
  }

  /** At a known total the + disables: the count has nowhere to go. */
  @Test
  fun thePlusControlDisablesAtTheKnownTotal() {
    compose.setContent {
      ItemUi().Content(state(progress = 28, total = 28), Modifier)
    }

    compose.onNodeWithTag("item.increment").assertIsNotEnabled()
  }

  /**
   * The owner's round-2 phone review (2026-12-20): the status control is one full-width `Status:
   * <label>` row on the same grid as the Tracking row below it — one height, one start edge — while
   * the header's chip stays the status display.
   */
  @Test
  fun theStatusRowAndTheTrackingRowShareOneHeightAndStartEdge() {
    compose.setContent {
      ItemUi()
        .Content(
          state(status = Status.COMPLETED, trackingSummary = "2 trackers · Synced"),
          Modifier,
        )
    }

    compose.onNodeWithText("Status: Completed").assertIsDisplayed()
    compose.onNodeWithText("Tracking · 2 trackers · Synced").assertIsDisplayed()

    val status = compose.onNodeWithTag("item.status").fetchSemanticsNode().boundsInRoot
    val tracking = compose.onNodeWithTag("item.tracking").fetchSemanticsNode().boundsInRoot
    assertEquals(status.left, tracking.left, 0.5f)
    assertTrue(
      "status row ${status.height} and tracking row ${tracking.height} stand at one height",
      kotlin.math.abs(status.height - tracking.height) < 0.5f,
    )
  }

  private fun state(
    vararg trackers: ItemScreen.TrackerRow,
    status: Status = Status.CURRENT,
    progress: Int = 4,
    total: Int = 28,
    related: ItemScreen.Related = ItemScreen.Related(),
    otherTitles: List<String> = emptyList(),
    trackingSummary: String = "Local only",
    tracking: TrackingSheet.State =
      TrackingSheet.State(
        itemId = "item-1",
        kind = Kind.ANIME,
        rows =
          listOf(
            TrackingSheet.Row(
              tracker = TrackerId.BANGUMI,
              displayName = "Bangumi",
              bound = true,
              remoteId = "remote-bangumi",
              remoteTitle = null,
              status = Status.CURRENT,
              progress = 5,
              total = 12,
              offset = 0,
              sync = LinkSync.Synced,
            ),
          ),
        picking = null,
        eventSink = {},
      ),
    activity: List<ItemScreen.ActivityRow> = emptyList(),
  ) =
    ItemScreen.State(
      gone = false,
      title = "Sousou no Frieren",
      coverUrl = null,
      otherTitles = otherTitles,
      kind = Kind.ANIME,
      status = status,
      progress = progress,
      total = total,
      trackers = trackers.toList(),
      trackingSummary = trackingSummary,
      tracking = tracking,
      activity = activity,
      related = related,
      correcting = null,
      eventSink = {},
    )
}
