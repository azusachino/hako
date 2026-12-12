package com.azusachino.hako.item

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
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

  private fun state(vararg trackers: ItemScreen.TrackerRow) =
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
      correcting = null,
      eventSink = {},
    )
}
