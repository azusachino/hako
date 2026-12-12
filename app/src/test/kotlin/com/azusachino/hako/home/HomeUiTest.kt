package com.azusachino.hako.home

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.settings.GridSize
import com.azusachino.hako.ui.CoverImagePlaceholderTag
import com.azusachino.hako.ui.CoverImageTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-29 and AC-30 from the screen's side: the grid draws a card's title and progress, the tabs say
 * what they hold, a tap opens the item and a long press logs one more — the card's only control, so
 * no +1 button is left to press. AC-47 adds the four display options' effect on what is drawn, and
 * AC-51 the import control the grid and its empty state no longer carry. The screen is driven from
 * a state the tests build, the way the presenter hands it one. Source:
 * <https://developer.android.com/develop/ui/compose/testing>.
 */
@RunWith(RobolectricTestRunner::class)
class HomeUiTest {
  @get:Rule val compose = createComposeRule()

  /** AC-29: the card's title sits over the cover, its progress is the badge, and no +1 exists. */
  @Test
  fun aCardShowsItsTitleAndProgressAndNoIncrementButton() {
    show(state(cards = listOf(card("a1", "First Title", progressLabel = "12 / 24"))))

    compose.onNodeWithText("First Title").assertIsDisplayed()
    compose.onNodeWithText("12 / 24").assertIsDisplayed()
    assertTrue(compose.onAllNodesWithText("+1").fetchSemanticsNodes().isEmpty())
  }

  /** AC-29: a card the trackers sent no cover for draws its letter, not a hole. */
  @Test
  fun aCardWithNoCoverDrawsItsPlaceholder() {
    show(state(cards = listOf(card("a1", "First Title"))))

    compose.onNodeWithTag(CoverImagePlaceholderTag, useUnmergedTree = true).assertIsDisplayed()
  }

  /** AC-30: the tabs count what they hold under the kind filter, in the owner's order. */
  @Test
  fun theTabsShowTheirCounts() {
    show(
      state(
        cards = listOf(card("a1", "First Title")),
        counts = mapOf(Status.CURRENT to 1, Status.PLANNING to 4, Status.COMPLETED to 2),
      ),
    )

    compose.onNodeWithText("Current 1").assertIsDisplayed()
    compose.onNodeWithText("Planning 4").assertExists()
    compose.onNodeWithText("Completed 2").assertExists()
    compose.onNodeWithText("Paused 0").assertExists()
    compose.onNodeWithText("Dropped 0").assertExists()
  }

  /** AC-30: the kind chips are here, with All selected while no kind is chosen. */
  @Test
  fun theKindChipsAreOnTheScreen() {
    show(state(cards = listOf(card("a1", "First Title"))))

    compose.onNodeWithText("All").assertIsDisplayed()
    compose.onNodeWithText("Anime").assertIsDisplayed()
    compose.onNodeWithText("Manga").assertIsDisplayed()
    compose.onNodeWithText("Book").assertIsDisplayed()
  }

  /** AC-29: a tap opens the item, through the one event the card sends for it. */
  @Test
  fun tappingACardOpensTheItem() {
    val events = mutableListOf<HomeScreen.Event>()
    show(state(cards = listOf(card("a1", "First Title")), onEvent = events::add))

    compose.onNodeWithText("First Title").performClick()

    assertEquals(listOf(HomeScreen.Event.OpenItem("a1")), events)
  }

  /** AC-9: a long press logs one more, which is the card's own +1. */
  @Test
  fun holdingACardLogsOneMore() {
    val events = mutableListOf<HomeScreen.Event>()
    show(state(cards = listOf(card("a1", "First Title")), onEvent = events::add))

    compose.onNodeWithTag(CoverImageTag).performTouchInput { longClick() }

    assertEquals(listOf(HomeScreen.Event.Increment("a1")), events)
  }

  /** AC-30: an empty tab says so, and an empty library still offers the way to add a title. */
  @Test
  fun anEmptyLibraryOffersAdd() {
    show(state(cards = emptyList(), emptyLibrary = true))

    compose.onNodeWithText("Nothing in Current").assertIsDisplayed()
    compose.onNodeWithText("Add a title").assertIsDisplayed()
  }

  /** AC-51: the empty state names where a collection is imported, and carries no import control. */
  @Test
  fun anEmptyLibraryPointsToSettingsAndOffersNoImport() {
    show(state(cards = emptyList(), emptyLibrary = true))

    compose.onNodeWithText("Settings → Trackers", substring = true).assertIsDisplayed()
    assertTrue(compose.onAllNodesWithText("Import from Bangumi").fetchSemanticsNodes().isEmpty())
  }

  /** AC-51: the app bar carries no import action either. */
  @Test
  fun theAppBarHasNoImportAction() {
    show(state(cards = listOf(card("a1", "First Title"))))

    assertTrue(compose.onAllNodesWithText("Import").fetchSemanticsNodes().isEmpty())
  }

  /** AC-47: with progress badges off, a card draws its cover and title and no badge. */
  @Test
  fun progressBadgesOffDrawsNoBadge() {
    show(
      state(
        cards = listOf(card("a1", "First Title", progressLabel = "12 / 24")),
        progressBadges = false,
      ),
    )

    compose.onNodeWithText("First Title").assertIsDisplayed()
    compose.onAllNodesWithText("12 / 24").assertCountEquals(0)
  }

  /**
   * AC-47: each grid size is one minimum cell width — compact 96.dp, comfortable 108.dp, large
   * 136.dp — which [androidx.compose.foundation.lazy.grid.GridCells.Adaptive] turns into columns.
   */
  @Test
  fun eachGridSizeIsOneMinimumCellWidth() {
    assertEquals(96.dp, GridSize.COMPACT.minCellWidth())
    assertEquals(108.dp, GridSize.COMFORTABLE.minCellWidth())
    assertEquals(136.dp, GridSize.LARGE.minCellWidth())
  }

  private fun show(state: HomeScreen.State) {
    compose.setContent { HomeUi().Content(state, Modifier) }
  }

  private fun card(
    id: String,
    title: String,
    progress: Int = 0,
    progressLabel: String = "0",
  ): HomeScreen.Card =
    HomeScreen.Card(
      id = id,
      title = title,
      coverUrl = null,
      kind = Kind.ANIME,
      progress = progress,
      progressLabel = progressLabel,
      needsAttention = false,
    )

  private fun state(
    cards: List<HomeScreen.Card>,
    status: Status = Status.CURRENT,
    kind: Kind? = null,
    counts: Map<Status, Int> = emptyMap(),
    emptyLibrary: Boolean = false,
    gridSize: GridSize = GridSize.COMFORTABLE,
    progressBadges: Boolean = true,
    onEvent: (HomeScreen.Event) -> Unit = {},
  ): HomeScreen.State =
    HomeScreen.State(
      status = status,
      kind = kind,
      gridSize = gridSize,
      progressBadges = progressBadges,
      counts = Status.entries.associateWith { counts[it] ?: 0 },
      cards = cards,
      emptyLibrary = emptyLibrary,
      refreshing = false,
      inboxCount = 0,
      eventSink = onEvent,
    )
}
