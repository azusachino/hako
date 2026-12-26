package com.azusachino.hako.explore

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.search.SearchScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The owner's phone review of 74ce72c from the screen's side: the selected source segment draws no
 * ✓ — M3's default icon slot emptied — so its label is centred, and the week selector never cuts a
 * day mid-glyph (the scrolled `ScrollableTabRow` slid a half-cut "hu" under the rounded container).
 * The screen is driven from a state the tests build, the way the presenter hands it one. Source:
 * <https://developer.android.com/develop/ui/compose/testing>.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h1200dp")
class ExploreUiTest {
  @get:Rule val compose = createComposeRule()

  private var density = Density(1f)

  /** Selection reads only from the container colour, so the label is centred in its segment. */
  @Test
  fun theSelectedSegmentCentresItsLabel() {
    show(state())

    val tolerance = with(density) { 2.dp.toPx() }
    val bangumi = compose.onNodeWithTag("explore.sourceBangumi").fetchSemanticsNode().boundsInRoot
    val aniList = compose.onNodeWithTag("explore.sourceAniList").fetchSemanticsNode().boundsInRoot
    assertEquals(
      bangumi.center.x,
      compose
        .onNodeWithText("Bangumi", useUnmergedTree = true)
        .fetchSemanticsNode()
        .boundsInRoot
        .center
        .x,
      tolerance,
    )
    assertEquals(
      aniList.center.x,
      compose
        .onNodeWithText("AniList", useUnmergedTree = true)
        .fetchSemanticsNode()
        .boundsInRoot
        .center
        .x,
      tolerance,
    )
  }

  /**
   * Every day pill on screen sits inside its rounded container: a day is never cut mid-glyph, and
   * *Today* — the selected, scrolled-into-view day — is one of them.
   */
  @Test
  fun noDayIsCutByTheSelector() {
    show(state())

    val container = compose.onNodeWithTag("explore.daySelector").fetchSemanticsNode().boundsInRoot
    val labels = DAY_LABELS + "Today"
    val onScreen = labels.mapNotNull { label ->
      compose.onAllNodesWithTag("explore.dayTab.$label").fetchSemanticsNodes().firstOrNull()?.let {
        label to it.boundsInRoot
      }
    }
    // The seventh-width days (`1f / DAYS_PER_WEEK`) put all seven on screen at this width — Today
    // scrolled into view among them.
    assertTrue("expected days on screen", onScreen.size >= 2)
    assertTrue("expected Today on screen", onScreen.any { it.first == "Today" })
    val tolerance = with(density) { 1.dp.toPx() }
    onScreen.forEach { (label, bounds) ->
      assertTrue(
        "$label at $bounds sits inside $container",
        bounds.left >= container.left - tolerance &&
          bounds.right <= container.right + tolerance &&
          bounds.top >= container.top - tolerance &&
          bounds.bottom <= container.bottom + tolerance,
      )
    }
  }

  /**
   * AC-91: the period button opens the years newest first, and choosing a year shows *All year* and
   * the four seasons for it.
   */
  @Test
  fun thePeriodMenuOffersYearsThenTheChosenYearsSeasons() {
    show(state(period = ExploreScreen.Period(2026, ExploreScreen.Season.FALL)))
    compose.onNodeWithText("Fall 2026").assertIsDisplayed()

    compose.onNodeWithTag("explore.periodMenu").performClick()
    compose.onNodeWithTag("explore.period.anyTime").assertIsDisplayed()
    listOf("explore.period.year.2026", "explore.period.year.2025", "explore.period.year.1990")
      .forEach { tag ->
        val found = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        assertTrue("expected $tag in the year menu", found)
      }

    compose.onNodeWithTag("explore.period.year.2025").performClick()
    compose.onNodeWithTag("explore.period.allYear").assertIsDisplayed()
    ExploreScreen.Season.entries.forEach { season ->
      compose.onNodeWithTag("explore.period.season.${season.name}").assertIsDisplayed()
    }
  }

  /**
   * AC-91: at a 412dp width and 200% font scale the period button fits beside the 48dp tag menu
   * without overlap, and the title keeps the rest of the row.
   */
  @Test
  fun thePeriodButtonFitsBesideTheTagMenuAt200PercentFontScale() {
    compose.setContent {
      CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
        ExploreUi()
          .Content(
            state(period = ExploreScreen.Period(2026, ExploreScreen.Season.FALL)),
            androidx.compose.ui.Modifier,
          )
      }
    }
    val root = compose.onNodeWithTag("explore.grid").fetchSemanticsNode().boundsInRoot
    val title = compose.onNodeWithTag("explore.sectionHeader").fetchSemanticsNode().boundsInRoot
    val period = compose.onNodeWithTag("explore.periodMenu").fetchSemanticsNode().boundsInRoot
    val tag = compose.onNodeWithTag("explore.tagMenu").fetchSemanticsNode().boundsInRoot
    assertTrue("title overlaps period: $title vs $period", title.right <= period.left + 0.5f)
    assertTrue("period overlaps tag: $period vs $tag", period.right <= tag.left + 0.5f)
    assertTrue("tag leaves the screen: $tag vs $root", tag.right <= root.right + 0.5f)
  }

  private fun show(state: ExploreScreen.State) {
    compose.setContent {
      density = LocalDensity.current
      ExploreUi().Content(state, androidx.compose.ui.Modifier)
    }
  }

  private fun row(day: Int): SearchScreen.Row =
    SearchScreen.Row(
      tracker = TrackerId.BANGUMI,
      remoteId = "$day",
      kind = Kind.ANIME,
      title = "Title $day",
      originalTitle = null,
      pickTitle = "Title $day",
      coverUrl = null,
    )

  private fun state(period: ExploreScreen.Period? = null): ExploreScreen.State =
    ExploreScreen.State(
      cards = emptyList(),
      period = period,
      years = listOf(2026, 2025, 1990),
      // 2026-12-20 is a Sunday: the selected Today is the strip's last day, the case the screenshot
      // showed cut — the scroll puts Thu..Sun whole on screen.
      calendar =
        ExploreScreen.State.Calendar(
          days = (1..7).associateWith { listOf(row(it)) },
          selectedDay = 7,
          today = 7,
        ),
      loading = false,
      loadingMore = false,
      failed = false,
      eventSink = {},
    )

  private companion object {
    /** §5.2's day labels, the day pills' tag suffixes. */
    private val DAY_LABELS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
  }
}
