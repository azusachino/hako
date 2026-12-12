package com.azusachino.hako.item

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.LinkSync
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

  private fun state(
    vararg trackers: ItemScreen.TrackerRow,
    related: ItemScreen.Related = ItemScreen.Related(),
  ) =
    ItemScreen.State(
      gone = false,
      title = "Sousou no Frieren",
      coverUrl = null,
      otherTitles = emptyList(),
      kind = Kind.ANIME,
      status = Status.CURRENT,
      progress = 4,
      total = 28,
      trackers = trackers.toList(),
      related = related,
      correcting = null,
      eventSink = {},
    )
}
