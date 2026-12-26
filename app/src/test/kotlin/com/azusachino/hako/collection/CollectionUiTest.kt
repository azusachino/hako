package com.azusachino.hako.collection

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.PeriodFilter
import com.azusachino.hako.core.model.Season
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.settings.CollectionTab
import com.azusachino.hako.settings.CollectionViewMode
import com.azusachino.hako.settings.GridSize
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
import org.robolectric.annotation.GraphicsMode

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
@Config(qualifiers = "w412dp-h1200dp")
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
        is CollectionScreen.Event.SelectGridSize -> current.value.copy(gridSize = event.gridSize)
        is CollectionScreen.Event.SetProgressBadges ->
          current.value.copy(progressBadges = event.enabled)
        is CollectionScreen.Event.SetShowCompleted -> current.value.copy(showCompleted = event.show)
        is CollectionScreen.Event.SelectPeriod -> current.value.copy(period = event.period)
        is CollectionScreen.Event.SelectKind -> current.value.copy(kind = event.kind)
        else -> current.value
      }
  }

  private fun state(
    viewMode: CollectionViewMode = CollectionViewMode.GRID,
    tab: CollectionTab = CollectionTab.ALL,
    gridSize: GridSize = GridSize.COMFORTABLE,
    progressBadges: Boolean = true,
    showCompleted: Boolean = false,
    entries: List<CollectionScreen.Entry> = listOf(covered, uncovered),
    hiddenCompletedMatches: Int = 0,
    needsShowCompletedAndClearPeriod: Boolean = false,
    query: String = "",
    kind: Kind? = null,
    period: PeriodFilter? = null,
    years: List<Int> = listOf(2026, 2024),
    hasUndated: Boolean = false,
    emptyByPeriod: Boolean = false,
  ): CollectionScreen.State =
    CollectionScreen.State(
      tab = tab,
      kind = kind,
      query = query,
      sort = SortOrder.LAST_UPDATED,
      viewMode = viewMode,
      gridSize = gridSize,
      progressBadges = progressBadges,
      showCompleted = showCompleted,
      hiddenCompletedMatches = hiddenCompletedMatches,
      needsShowCompletedAndClearPeriod = needsShowCompletedAndClearPeriod,
      period = period,
      years = years,
      hasUndated = hasUndated,
      emptyByPeriod = emptyByPeriod,
      counts =
        mapOf(
          CollectionTab.ALL to 2,
          CollectionTab.CURRENT to 1,
          CollectionTab.PLANNING to 0,
          CollectionTab.COMPLETED to 0,
          CollectionTab.PAUSED to 1,
          CollectionTab.DROPPED to 0,
        ),
      entries = entries,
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
    val secondCovered = covered.copy(id = "a2", title = "Cosmos Two")
    show(state(viewMode = CollectionViewMode.GRID, entries = listOf(covered, secondCovered)))

    val covers =
      compose
        .onAllNodesWithTag("collection.cover", useUnmergedTree = true)
        .fetchSemanticsNodes()
        .map { it.boundsInRoot }
    assertEquals(2, covers.size)

    for (title in listOf("Cosmos", "Cosmos Two")) {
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
   * AC-94: a poster tile with no cover shows its title in the art area, not repeated below, and
   * keeps its progress and status menu in the footer; its row-mates stay one height.
   */
  @Test
  fun aTileWithoutACoverShowsItsTitleInTheArtAreaAndNotBelow() {
    val uncoveredTile = uncovered.copy(title = "Beta", progressLabel = "21 / 42")
    show(state(viewMode = CollectionViewMode.GRID, entries = listOf(covered, uncoveredTile)))

    compose.onAllNodesWithText("Beta", useUnmergedTree = true).assertCountEquals(1)
    compose.onNodeWithText("21 / 42", useUnmergedTree = true).assertIsDisplayed()
    compose.onNodeWithContentDescription("Status of Beta").assertIsDisplayed()

    val beta =
      compose.onNodeWithText("Beta", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    val covers =
      compose.onAllNodesWithTag("collection.cover", useUnmergedTree = true).fetchSemanticsNodes()
    val artBox =
      covers
        .map { it.boundsInRoot }
        .firstOrNull { box ->
          beta.left >= box.left &&
            beta.right <= box.right &&
            beta.top >= box.top &&
            beta.bottom <= box.bottom
        }
    assertTrue("the title sits inside a tile's art area: $beta in $covers", artBox != null)

    val heights =
      compose
        .onAllNodesWithTag("collection.posterCard", useUnmergedTree = true)
        .fetchSemanticsNodes()
        .map { it.boundsInRoot.height }
    assertEquals(2, heights.size)
    assertEquals("a no-cover tile matches its covered row-mate", 1, heights.toSet().size)
  }

  /** AC-94: a list row with no cover drops the box and its gap, starting text at row padding. */
  @Test
  fun aListRowWithNoCoverLeavesOutTheCoverAndItsSpace() {
    val uncoveredRow = uncovered.copy(title = "Beta", progressLabel = "21 / 42")
    show(state(viewMode = CollectionViewMode.LIST, entries = listOf(covered, uncoveredRow)))

    compose.onAllNodesWithTag("collection.cover", useUnmergedTree = true).assertCountEquals(1)
    compose.onNodeWithText("Beta").assertIsDisplayed()
    compose.onNodeWithText("Anime · 4 / 12", useUnmergedTree = true).assertIsDisplayed()
    compose.onNodeWithText("Book · 21 / 42", useUnmergedTree = true).assertIsDisplayed()

    val rows =
      compose.onAllNodesWithTag("collection.listTile", useUnmergedTree = true).fetchSemanticsNodes()
    val coveredTitle =
      compose.onNodeWithText("Cosmos", useUnmergedTree = true).getUnclippedBoundsInRoot()
    val uncoveredTitle =
      compose.onNodeWithText("Beta", useUnmergedTree = true).getUnclippedBoundsInRoot()
    assertEquals(80.dp + 12.dp, coveredTitle.left - uncoveredTitle.left)
    val uncoveredRowBounds = rows.last().boundsInRoot
    val uncoveredTitlePx =
      compose.onNodeWithText("Beta", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    val metaPx =
      compose
        .onNodeWithText("Book · 21 / 42", useUnmergedTree = true)
        .fetchSemanticsNode()
        .boundsInRoot
    val padding = with(density) { 12.dp.toPx() }
    assertEquals(
      uncoveredRowBounds.left + padding,
      uncoveredTitlePx.left,
      0.5f,
    )
    assertTrue(
      "text starts at the row padding",
      kotlin.math.abs(uncoveredTitlePx.top - uncoveredRowBounds.top - padding) < 1f,
    )
    assertTrue(
      "the row ends at the row padding after the text",
      kotlin.math.abs(uncoveredRowBounds.bottom - metaPx.bottom - padding) < 1f,
    )
  }

  /** AC-94: a no-cover list row holds at 412dp wide and 200% font scale. */
  @Test
  fun noCoverListRowsHoldAt412dpAnd200PercentFontScale() {
    current.value =
      state(
        viewMode = CollectionViewMode.LIST,
        entries =
          listOf(
            covered.copy(id = "a1", title = "A Long Covered Title That Wraps"),
            uncovered.copy(
              id = "b1",
              title = "A Long Uncovered Title That Wraps",
              progressLabel = "21 / 42",
            ),
          ),
      )
    compose.setContent {
      density = LocalDensity.current
      val base = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2f)) {
        CollectionUi().Content(current.value, Modifier)
      }
    }

    val rows =
      compose.onAllNodesWithTag("collection.listTile", useUnmergedTree = true).fetchSemanticsNodes()
    assertEquals(2, rows.size)
    for (row in rows) {
      assertTrue("row starts inside the screen: ${row.boundsInRoot}", row.boundsInRoot.left >= 0f)
      assertTrue(
        "row ends inside 412dp: ${row.boundsInRoot}",
        with(density) { row.boundsInRoot.right.toDp() } <= 412.dp,
      )
    }
    val uncoveredTitle =
      compose
        .onNodeWithText("A Long Uncovered Title That Wraps", useUnmergedTree = true)
        .getUnclippedBoundsInRoot()
    val uncoveredProgress =
      compose.onNodeWithText("Book · 21 / 42", useUnmergedTree = true).getUnclippedBoundsInRoot()
    assertTrue(
      "title fits: $uncoveredTitle",
      uncoveredTitle.left >= 0.dp && uncoveredTitle.right <= 412.dp,
    )
    assertTrue(
      "progress fits: $uncoveredProgress",
      uncoveredProgress.left >= 0.dp && uncoveredProgress.right <= 412.dp,
    )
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

  /**
   * AC-47 and AC-89: the grid really changes column count with the grid size — Compact 4 columns,
   * Comfortable 3, Large 2 on a 412dp-wide phone.
   */
  @Test
  fun theGridSizeChangesTheColumnCount() {
    val many =
      (1..6).map { index ->
        covered.copy(id = "e$index", title = "Title $index", coverUrl = null)
      }
    show(state(gridSize = GridSize.COMFORTABLE, entries = many))

    fun firstRowCount(): Int {
      val tops =
        compose
          .onAllNodesWithTag("collection.posterCard", useUnmergedTree = true)
          .fetchSemanticsNodes()
          .map { it.boundsInRoot.top }
      val first = tops.minOrNull() ?: return 0
      return tops.count { kotlin.math.abs(it - first) < 1f }
    }

    assertEquals(3, firstRowCount())

    compose.onNodeWithContentDescription("Display options").performClick()
    compose.onNodeWithText("Compact").performClick()
    assertEquals(GridSize.COMPACT, current.value.gridSize)
    assertEquals(4, firstRowCount())

    compose.onNodeWithContentDescription("Display options").performClick()
    compose.onNodeWithText("Large").performClick()
    assertEquals(GridSize.LARGE, current.value.gridSize)
    assertEquals(2, firstRowCount())
  }

  /** AC-47 and AC-89: badges off removes progress from grid cards; the list keeps its text. */
  @Test
  fun progressBadgesOffHidesTheGridProgressButNotTheListText() {
    show(state(viewMode = CollectionViewMode.GRID, progressBadges = true))
    compose.onNodeWithText("4 / 12", substring = true, useUnmergedTree = true).assertIsDisplayed()

    compose.onNodeWithContentDescription("Display options").performClick()
    compose.onNodeWithText("Progress badges").performClick()

    assertEquals(false, current.value.progressBadges)
    compose.onNodeWithText("4 / 12", substring = true, useUnmergedTree = true).assertDoesNotExist()

    compose.onNodeWithContentDescription("List").performClick()
    compose.onNodeWithText("4 / 12", substring = true, useUnmergedTree = true).assertIsDisplayed()
  }

  /** AC-89: the display menu's sizes are disabled in list view, where there is no grid. */
  @Test
  fun gridSizesAreDisabledInListView() {
    show(state(viewMode = CollectionViewMode.LIST))

    compose.onNodeWithContentDescription("Display options").performClick()
    compose.onNodeWithText("Compact").assertIsNotEnabled()
    compose.onNodeWithText("Comfortable").assertIsNotEnabled()
    compose.onNodeWithText("Large").assertIsNotEnabled()
  }

  /** AC-89: one filter chip brings completed works back in *All*. */
  @Test
  fun theShowCompletedChipTogglesIt() {
    show(state(showCompleted = false))

    compose.onNodeWithTag("collection.showCompleted").performClick()
    assertEquals(
      listOf(CollectionScreen.Event.SetShowCompleted(true)),
      events.filterIsInstance<CollectionScreen.Event.SetShowCompleted>(),
    )
  }

  /**
   * AC-89: an empty search that only matches hidden completed works says so and offers to show
   * them.
   */
  @Test
  fun anEmptySearchMatchingOnlyCompletedWorksOffersToShowThem() {
    show(
      state(
        showCompleted = false,
        entries = emptyList(),
        hiddenCompletedMatches = 2,
        query = "Lantern",
      ),
    )
    compose.onNodeWithText("Only completed works match this search").assertIsDisplayed()
    compose.onNodeWithText("Show completed works").performClick()
    assertEquals(
      listOf(CollectionScreen.Event.SetShowCompleted(true)),
      events.filterIsInstance<CollectionScreen.Event.SetShowCompleted>(),
    )
  }

  /**
   * AC-96: when completed works match only outside the period, one message says so and its action
   * both shows completed works and clears the period.
   */
  @Test
  fun aSearchEmptyForCompletedWorksOutsideThePeriodDoesBoth() {
    show(
      state(
        showCompleted = false,
        entries = emptyList(),
        needsShowCompletedAndClearPeriod = true,
        query = "Lantern",
        period = PeriodFilter.Year(2026),
      ),
    )
    compose.onNodeWithText("Completed works outside 2026 match this search").assertIsDisplayed()
    compose.onNodeWithText("Show completed works and clear period").performClick()
    assertEquals(
      listOf(
        CollectionScreen.Event.SetShowCompleted(true),
        CollectionScreen.Event.SelectPeriod(null),
      ),
      events.filter {
        it is CollectionScreen.Event.SetShowCompleted || it is CollectionScreen.Event.SelectPeriod
      },
    )
  }

  /**
   * AC-89: the *Completed* chip fits whole inside a 412dp screen and keeps its show-completed name.
   */
  @Test
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  fun theCompletedChipFitsWholeAt412dp() {
    show(state(showCompleted = false))

    val chipRight =
      compose.onNodeWithTag("collection.showCompleted").getUnclippedBoundsInRoot().right
    assertTrue("Completed chip right edge $chipRight stays inside 412dp", chipRight <= 412.dp)
    compose.onNodeWithContentDescription("Show completed").assertIsDisplayed()
  }

  /** AC-89: grid cards show the progress alone with badges on, the kind with badges off. */
  @Test
  fun gridCardsShowProgressAloneAndKindWithoutBadges() {
    val entries =
      listOf(
        covered.copy(id = "a1", title = "Alpha", progressLabel = "8 / 12"),
        covered.copy(id = "b1", title = "Beta", progressLabel = "142 / 320"),
        covered.copy(id = "c1", title = "Gamma", progressLabel = "0"),
      )
    show(state(progressBadges = true, entries = entries))

    compose.onNodeWithText("8 / 12", useUnmergedTree = true).assertIsDisplayed()
    compose.onNodeWithText("142 / 320", useUnmergedTree = true).assertIsDisplayed()
    compose.onNodeWithText("0", useUnmergedTree = true).assertIsDisplayed()
    compose.onNodeWithText("Anime · 8 / 12", useUnmergedTree = true).assertDoesNotExist()

    compose.onNodeWithContentDescription("Display options").performClick()
    compose.onNodeWithText("Progress badges").performClick()

    assertEquals(false, current.value.progressBadges)
    compose.onNodeWithText("8 / 12", useUnmergedTree = true).assertDoesNotExist()
    compose.onNodeWithText("142 / 320", useUnmergedTree = true).assertDoesNotExist()
    compose.onNodeWithText("0", useUnmergedTree = true).assertDoesNotExist()
    // Three cards draw "Anime" plus the Anime kind chip: four nodes in total.
    compose.onAllNodesWithText("Anime", useUnmergedTree = true).assertCountEquals(4)
  }

  /** AC-89: the grid progress label never overflows visually or ellipsizes at any grid size. */
  @Test
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  fun theGridProgressLabelHasNoVisualOverflowAtEverySize() {
    val entries =
      listOf(
        covered.copy(id = "a1", title = "Alpha", progressLabel = "8 / 12"),
        covered.copy(id = "b1", title = "Beta", progressLabel = "142 / 320"),
        covered.copy(id = "c1", title = "Gamma", progressLabel = "0"),
      )
    show(state(gridSize = GridSize.COMFORTABLE, entries = entries))

    for (size in GridSize.entries) {
      current.value = state(gridSize = size, entries = entries)
      compose.waitForIdle()
      for (label in listOf("8 / 12", "142 / 320", "0")) {
        val node = compose.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        assertTrue("$label has a layout at $size", results.isNotEmpty())
        val result = results.first()
        assertTrue("$label has no visual overflow at $size", !result.hasVisualOverflow)
        assertTrue(
          "$label is never ellipsized at $size",
          (0 until result.lineCount).none { result.isLineEllipsized(it) },
        )
        assertTrue("$label stays within two lines at $size", result.lineCount <= 2)
      }
    }
  }

  /**
   * AC-47 and AC-89: the display menu's button meets the 48dp touch target, and the whole filter
   * row fits a 412dp-wide screen at 200% font scale without clipping.
   */
  @Test
  fun theDisplayOptionsButtonIs48dpAndTheRowFitsAt200PercentFontScale() {
    current.value = state()
    compose.setContent {
      density = LocalDensity.current
      val base = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2f)) {
        CollectionUi().Content(current.value, Modifier)
      }
    }

    val options =
      compose.onNodeWithContentDescription("Display options").fetchSemanticsNode().boundsInRoot
    val target = with(density) { 48.dp.toPx() }
    assertTrue("touch target width ${options.width} >= $target", options.width >= target)
    assertTrue("touch target height ${options.height} >= $target", options.height >= target)

    val periodLeft =
      compose.onNodeWithContentDescription("Release period").getUnclippedBoundsInRoot().left
    assertTrue("period button starts at the 16dp gutter: $periodLeft", periodLeft >= 16.dp)
    compose.onNodeWithText("2 titles", useUnmergedTree = true).assertDoesNotExist()
    val rootWidth = compose.onRoot().fetchSemanticsNode().boundsInRoot.width
    val nodes =
      listOf(
          compose.onNodeWithTag("collection.search").fetchSemanticsNode(),
          compose.onNodeWithTag("collection.options").fetchSemanticsNode(),
          compose.onNodeWithTag("collection.sort").fetchSemanticsNode(),
          compose.onNodeWithContentDescription("Grid").fetchSemanticsNode(),
          compose.onNodeWithContentDescription("List").fetchSemanticsNode(),
        )
        .map { it.boundsInRoot }
    for (bounds in nodes) {
      assertTrue("node starts inside the screen: $bounds", bounds.left >= -0.5f)
      assertTrue(
        "node ends inside $rootWidth: $bounds",
        bounds.right <= rootWidth + 0.5f,
      )
      assertTrue("node has visible width: $bounds", bounds.width > 0f)
    }
  }

  /**
   * AC-96: the 48dp calendar button replaces the count, and the sort button reads only the order
   * while its content description keeps *Sort:*.
   */
  @Test
  fun thePeriodButtonReplacesTheCountAndTheSortReadsOnlyTheOrder() {
    show(state())

    val period =
      compose.onNodeWithContentDescription("Release period").fetchSemanticsNode().boundsInRoot
    val target = with(density) { 48.dp.toPx() }
    assertTrue("period button width ${period.width} >= $target", period.width >= target)
    assertTrue("period button height ${period.height} >= $target", period.height >= target)
    compose.onNodeWithText("2 titles", useUnmergedTree = true).assertDoesNotExist()
    compose.onNodeWithText("Last updated", useUnmergedTree = true).assertIsDisplayed()
    compose.onNodeWithText("Sort: Last updated", useUnmergedTree = true).assertDoesNotExist()
    compose.onNodeWithContentDescription("Sort: Last updated").assertIsDisplayed()
  }

  /**
   * AC-96: the menu offers *Any time*, only the library's years under the chosen kind, newest
   * first, and *No date*; with a non-Anime kind a year applies at once.
   */
  @Test
  fun thePeriodMenuOffersTheLibraryYearsThenNoDateAndAppliesAtOnceForOtherKinds() {
    show(state(kind = Kind.MANGA, years = listOf(2026, 2024), hasUndated = true))

    compose.onNodeWithContentDescription("Release period").performClick()
    compose.onNodeWithText("Any time").assertIsDisplayed()
    compose.onNodeWithTag("collection.period.year.2026").assertIsDisplayed()
    compose.onNodeWithTag("collection.period.year.2024").assertIsDisplayed()
    compose.onNodeWithTag("collection.period.year.2025").assertDoesNotExist()
    compose.onNodeWithTag("collection.period.noDate").assertIsDisplayed()

    compose.onNodeWithTag("collection.period.year.2026").performClick()

    assertEquals(
      listOf(CollectionScreen.Event.SelectPeriod(PeriodFilter.Year(2026))),
      events.filterIsInstance<CollectionScreen.Event.SelectPeriod>(),
    )
    compose.onNodeWithTag("collection.periodChip").assertIsDisplayed()
    compose.onNodeWithText("2026").assertIsDisplayed()
  }

  /** AC-96: with *Anime* chosen, picking a year offers *All year* and the four seasons. */
  @Test
  fun withAnimeChosenAYearOffersAllYearAndTheSeasons() {
    show(state(kind = Kind.ANIME, years = listOf(2026)))

    compose.onNodeWithContentDescription("Release period").performClick()
    compose.onNodeWithTag("collection.period.year.2026").performClick()

    compose.onNodeWithTag("collection.period.allYear").assertIsDisplayed()
    Season.entries.forEach { season ->
      compose.onNodeWithTag("collection.period.season.${season.name}").assertIsDisplayed()
    }
    compose.onNodeWithTag("collection.period.season.FALL").performClick()
    assertEquals(
      listOf(CollectionScreen.Event.SelectPeriod(PeriodFilter.Year(2026, Season.FALL))),
      events.filterIsInstance<CollectionScreen.Event.SelectPeriod>(),
    )
  }

  /**
   * AC-96: a set period leads the chip row naming it with a clear mark, and tapping it clears the
   * period.
   */
  @Test
  fun thePeriodChipComesFirstNamesThePeriodAndClearsIt() {
    show(state(period = PeriodFilter.Year(2026, Season.FALL)))

    val chip = compose.onNodeWithTag("collection.periodChip")
    chip.assertIsDisplayed()
    compose.onNodeWithText("Fall 2026").assertIsDisplayed()
    val chipLeft = chip.getUnclippedBoundsInRoot().left
    val allLeft = compose.onNodeWithText("All").getUnclippedBoundsInRoot().left
    assertTrue("period chip leads the row: $chipLeft vs $allLeft", chipLeft < allLeft)
    compose.onNodeWithContentDescription("Clear period").assertIsDisplayed()

    chip.performClick()
    assertEquals(
      listOf(CollectionScreen.Event.SelectPeriod(null)),
      events.filterIsInstance<CollectionScreen.Event.SelectPeriod>(),
    )
  }

  /** AC-96: an empty tab or search left empty by the period says so and offers to clear it. */
  @Test
  fun anEmptyPeriodSaysSoAndOffersToClearIt() {
    show(state(entries = emptyList(), period = PeriodFilter.Year(2026), emptyByPeriod = true))

    compose.onNodeWithText("Nothing in 2026").assertIsDisplayed()
    compose.onNodeWithText("Clear period").performClick()
    assertEquals(
      listOf(CollectionScreen.Event.SelectPeriod(null)),
      events.filterIsInstance<CollectionScreen.Event.SelectPeriod>(),
    )
  }

  /** AC-96: opening the shelf's search focuses its field so typing starts at once. */
  @Test
  fun openingSearchFocusesTheField() {
    show(state())

    compose.onNodeWithTag("collection.searchField").assertDoesNotExist()
    compose.onNodeWithContentDescription("Search").performClick()
    compose.onNodeWithTag("collection.searchField").assertIsDisplayed()
    compose.onNodeWithTag("collection.searchField").assertIsFocused()
  }

  /** Every node that draws text — the titles, the metadata lines, the chips and pills. */
  private fun hasTextContent(): SemanticsMatcher =
    SemanticsMatcher("has text content") { node ->
      node.config.getOrNull(SemanticsProperties.Text)?.isNotEmpty() == true
    }
}
