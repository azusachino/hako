package com.azusachino.hako.collection

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.settings.CollectionTab
import com.azusachino.hako.settings.CollectionViewMode
import com.azusachino.hako.settings.SortOrder
import com.azusachino.hako.shell.CollectionScreen
import com.azusachino.hako.ui.CoverImagePlaceholderTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * AC-65 and AC-66 from the shelf's side, in Robolectric Compose: the pill tabs carry their live
 * counts and select, the `ConnectedButtonGroup` Grid/List toggle switches the shelf between the
 * poster grid and the tonal list tiles, and no text is drawn over a cover in grid mode — AC-66's
 * clean-cover rule, read off the layout geometry. The Ui is driven from states the test builds, the
 * way the presenter hands them; events are recorded and echoed back as the next state, so the
 * layout follows the toggle the way it follows the store. Source:
 * <https://developer.android.com/develop/ui/compose/testing>.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h1200dp")
class CollectionUiTest {
  @get:Rule val compose = createComposeRule()

  private var density = Density(1f)

  private val events = mutableListOf<CollectionScreen.Event>()

  /** One entry with a cover URL, so the art path — not the placeholder letter — is what is read. */
  private val covered =
    CollectionScreen.Entry(
      id = "a1",
      title = "Cosmos",
      coverUrl = "https://example.test/cosmos.jpg",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      progress = 4,
      progressLabel = "4 / 12",
    )

  private val uncovered =
    CollectionScreen.Entry(
      id = "b1",
      title = "Beta",
      coverUrl = null,
      kind = Kind.BOOK,
      status = Status.PAUSED,
      progress = 21,
      // One unbreakable token, far longer than the card: the footer's meta line wraps to many
      // lines wherever the footer lets text drive height, so the fixed-footer invariant below has
      // a real regression to catch.
      progressLabel = "123456789012345678901234567890123456789012345678901234567890",
    )

  /** The presenter's answers, echoed mechanically: the layout follows the toggle and the tabs. */
  private val current = mutableStateOf(state())

  private fun sink(event: CollectionScreen.Event) {
    events += event
    current.value =
      when (event) {
        is CollectionScreen.Event.SelectView -> current.value.copy(viewMode = event.mode)
        is CollectionScreen.Event.SelectTab -> current.value.copy(tab = event.tab)
        else -> current.value
      }
  }

  private fun state(
    viewMode: CollectionViewMode = CollectionViewMode.GRID,
    tab: CollectionTab = CollectionTab.ALL,
  ): CollectionScreen.State =
    CollectionScreen.State(
      tab = tab,
      kind = null,
      query = "",
      sort = SortOrder.LAST_UPDATED,
      viewMode = viewMode,
      counts =
        mapOf(
          CollectionTab.ALL to 2,
          CollectionTab.CURRENT to 1,
          CollectionTab.PLANNING to 0,
          CollectionTab.COMPLETED to 0,
          CollectionTab.PAUSED to 1,
          CollectionTab.DROPPED to 0,
        ),
      entries = listOf(covered, uncovered),
      refreshing = false,
      eventSink = ::sink,
    )

  private fun show(state: CollectionScreen.State) {
    current.value = state
    compose.setContent {
      density = LocalDensity.current
      CollectionUi().Content(current.value, Modifier)
    }
  }

  /** AC-65: every pill tab reads its label with its live kind-filtered count, and one selects. */
  @Test
  fun thePillTabsCarryTheirLiveCountsAndSelect() {
    show(state())

    compose.onNodeWithText("All 2").assertIsDisplayed()
    compose.onNodeWithText("Current 1").assertIsDisplayed()
    compose.onNodeWithText("Planning 0").assertIsDisplayed()
    compose.onNodeWithText("Completed 0").assertIsDisplayed()
    compose.onNodeWithText("Paused 1").assertIsDisplayed()
    compose.onNodeWithText("Dropped 0").assertIsDisplayed()

    compose.onNodeWithText("Current 1").performClick()

    assertEquals(listOf(CollectionScreen.Event.SelectTab(CollectionTab.CURRENT)), events)
  }

  /** AC-66: the Grid/List toggle switches the shelf between the poster grid and the list tiles. */
  @Test
  fun theViewToggleSwitchesBetweenTheGridAndTheList() {
    show(state(viewMode = CollectionViewMode.GRID))

    compose.onAllNodesWithTag("collection.posterCard").assertCountEquals(2)
    compose.onAllNodesWithTag("collection.listTile").assertCountEquals(0)

    compose.onNodeWithContentDescription("List").performClick()

    assertEquals(listOf(CollectionScreen.Event.SelectView(CollectionViewMode.LIST)), events)
    compose.onAllNodesWithTag("collection.listTile").assertCountEquals(2)
    compose.onAllNodesWithTag("collection.posterCard").assertCountEquals(0)
  }

  /**
   * #74's Explore answer, on the shelf's own toggle: the selected segment draws no ✓ — the stock
   * icon slot is emptied — so each segment's icon sits centred in it, not shoved aside by the check
   * the M3 default draws beside the label.
   */
  @Test
  fun theSelectedSegmentCentresItsIconWithoutACheckMark() {
    show(state(viewMode = CollectionViewMode.GRID))

    val tolerance = with(density) { 2.dp.toPx() }
    for ((description, tag) in
      listOf("Grid" to "collection.viewIcon.grid", "List" to "collection.viewIcon.list")) {
      val segment =
        compose.onNodeWithContentDescription(description).fetchSemanticsNode().boundsInRoot
      val icon =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
      assertEquals(
        "$description icon centred in its segment",
        segment.center.x,
        icon.center.x,
        tolerance,
      )
    }
  }

  /**
   * AC-66's clean-cover rule: in grid mode no text draws over a cover. Each entry's title sits in
   * the footer below the art — its bounds start at or below the cover's bottom edge — and no text
   * node in the tree intersects a cover's bounds, the no-scrim promise read off the geometry. The
   * no-cover placeholder's letter is its own surface, not text over art, so it is excluded.
   */
  @Test
  fun noTextIsDrawnOverACoverInTheGrid() {
    show(state(viewMode = CollectionViewMode.GRID))

    val covers =
      compose
        .onAllNodesWithTag("collection.cover", useUnmergedTree = true)
        .fetchSemanticsNodes()
        .map { it.boundsInRoot }
    assertEquals(2, covers.size)

    for (title in listOf("Cosmos", "Beta")) {
      // Both cards sit in one grid row, so their covers end at one edge; every title must start
      // at or below it — the footer-below-art ordering, not a scrim on top.
      val coverBottom = covers.minOf { it.bottom }
      // The unmerged tree: the merged tree folds the title into the clickable card, whose bounds
      // include the cover — the text node's own bounds are what the ordering is read from.
      val titleTop =
        compose.onNodeWithText(title, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
      assertTrue("\"$title\" must draw below the cover", titleTop >= coverBottom)
    }

    val textNodes =
      compose.onAllNodes(hasTextContent(), useUnmergedTree = true).fetchSemanticsNodes().filter {
        it.config.getOrNull(SemanticsProperties.TestTag) != CoverImagePlaceholderTag
      }
    assertTrue(textNodes.isNotEmpty())
    for (node in textNodes) {
      val bounds = node.boundsInRoot
      for (cover in covers) {
        val overlaps =
          bounds.left < cover.right &&
            bounds.right > cover.left &&
            bounds.top < cover.bottom &&
            bounds.bottom > cover.top
        assertTrue("text at $bounds overlaps a cover at $cover", !overlaps)
      }
    }
  }

  /**
   * The owner's return-to-Collection ghost (review of 2026-12-20): a shelf whose library has not
   * delivered its first load yet draws nothing — not "Nothing on the shelf yet" over a load in
   * flight, and not the per-tab empty line either.
   */
  @Test
  fun theShelfDrawsNoEmptyStateBeforeItsFirstLoad() {
    val preLoad =
      state()
        .copy(
          entries = emptyList(),
          counts = CollectionTab.entries.associateWith { 0 },
          loaded = false,
        )
    show(preLoad)

    compose.onNodeWithText("Nothing on the shelf yet").assertDoesNotExist()
    compose.onNodeWithText("Nothing in All").assertDoesNotExist()
  }

  /**
   * The owner's round-2 phone review (2026-12-20): cards in one grid row stand at one height. The
   * poster card's footer is fixed — two reserved title lines over one `40dp` meta row — so the
   * stress label above, which wraps wherever text may drive height, cannot stretch its card past
   * its row-mate's; the equality is read off the geometry.
   */
  @Test
  fun theGridRowCardsStandAtOneHeight() {
    show(state(viewMode = CollectionViewMode.GRID))

    val heights =
      compose
        .onAllNodesWithTag("collection.posterCard", useUnmergedTree = true)
        .fetchSemanticsNodes()
        .map { it.boundsInRoot.height }
    assertEquals(2, heights.size)
    assertTrue("both cards in the row measure one height: $heights", heights.toSet().size == 1)
  }

  /** Every node that draws text — the titles, the metadata lines, the chips and pills. */
  private fun hasTextContent(): SemanticsMatcher =
    SemanticsMatcher("has text content") { node ->
      node.config.getOrNull(SemanticsProperties.Text)?.isNotEmpty() == true
    }
}
