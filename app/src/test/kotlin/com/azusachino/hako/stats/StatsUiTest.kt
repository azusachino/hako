package com.azusachino.hako.stats

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.stats.FinishedMonth
import com.azusachino.hako.core.stats.FinishedStats
import com.azusachino.hako.core.stats.FinishedYear
import com.azusachino.hako.settings.ThemeMode
import com.azusachino.hako.shell.StatsScreen
import com.azusachino.hako.ui.theme.Appearance
import com.azusachino.hako.ui.theme.HakoTheme
import java.time.Month
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * AC-93 and AC-71 from the Stats screen's side: the year control steps between the first finished
 * year and the current one, tapping a month shows its per-kind counts as text, a future month is an
 * empty bar rather than a missing one, tapping a year row chooses that year in the chart, nothing
 * finished says so in place of the chart, In progress drops the unit total, and the page holds at
 * 412dp and 200% font scale in light and dark.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class StatsUiTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun theYearControlStepsBetweenTheFirstFinishedYearAndTheCurrentOne() {
    show(state())

    compose.onNodeWithTag("stats.chartYear").assertTextEquals("2026")
    compose.onNodeWithTag("stats.previousYear").assertIsEnabled()
    compose.onNodeWithTag("stats.nextYear").assertIsNotEnabled()
    compose.onNodeWithText("Anime 1").assertIsDisplayed()

    compose.onNodeWithContentDescription("Previous year").performClick()
    compose.onNodeWithTag("stats.chartYear").assertTextEquals("2025")
    compose.onNodeWithText("Anime 2").assertIsDisplayed()

    compose.onNodeWithContentDescription("Previous year").performClick()
    compose.onNodeWithTag("stats.chartYear").assertTextEquals("2024")
    compose.onNodeWithTag("stats.previousYear").assertIsNotEnabled()
    compose.onNodeWithTag("stats.nextYear").assertIsEnabled()
    compose.onNodeWithText("Manga 1").assertIsDisplayed()

    compose.onNodeWithContentDescription("Next year").performClick()
    compose.onNodeWithTag("stats.chartYear").assertTextEquals("2025")
  }

  @Test
  fun aMonthBarCarriesItsMonthAndCountsAndTappingItShowsThemAsText() {
    show(state())

    compose
      .onNodeWithTag("stats.monthBar.3")
      .assertContentDescriptionEquals("March 2026: Anime 0 · Manga 0 · Book 1")
    compose.onNodeWithTag("stats.monthDetail").assertDoesNotExist()

    compose.onNodeWithTag("stats.monthBar.3").performClick()

    compose
      .onNodeWithTag("stats.monthDetail")
      .assertIsDisplayed()
      .assertTextEquals("March 2026: Anime 0 · Manga 0 · Book 1")
  }

  @Test
  fun aFutureMonthIsAnEmptyBarNotMissing() {
    show(state())

    compose
      .onNodeWithTag("stats.monthBar.12")
      .assertContentDescriptionEquals("December 2026: Anime 0 · Manga 0 · Book 0")
    for (month in 1..12) {
      compose.onNodeWithTag("stats.monthBar.$month").assertIsDisplayed()
    }
  }

  @Test
  fun tappingAYearRowChoosesThatYearInTheChart() {
    show(state())

    compose.onNodeWithTag("stats.year.2025").performClick()

    compose.onNodeWithTag("stats.chartYear").assertTextEquals("2025")
    compose.onNodeWithText("Anime 2").assertIsDisplayed()
  }

  @Test
  fun nothingFinishedSaysSoInPlaceOfTheChart() {
    show(
      state(
        finished =
          FinishedStats(
            thisYear = 0,
            thisMonth = 0,
            allTime = 0,
            currentYear = 2026,
            firstYear = null,
            years = emptyList(),
            months = emptyMap(),
          ),
      ),
    )

    compose.onNodeWithText("Nothing finished yet.").assertIsDisplayed()
    compose.onNodeWithTag("stats.monthBar.1").assertDoesNotExist()
    compose.onNodeWithText("By year").assertDoesNotExist()
    compose.onNodeWithText("In progress").assertIsDisplayed()
  }

  @Test
  fun inProgressKeepsThePerKindCountsAndDropsTheUnitTotalsLine() {
    show(state())

    compose.onNodeWithTag("stats.inProgress.ANIME").assertTextEquals("1")
    compose.onNodeWithTag("stats.inProgress.MANGA").assertTextEquals("1")
    compose.onNodeWithTag("stats.inProgress.BOOK").assertTextEquals("0")
    assertTrue(
      "no unit total line across kinds",
      compose.onAllNodesWithText("units", substring = true).fetchSemanticsNodes().isEmpty(),
    )
  }

  @Test
  @Config(qualifiers = "w412dp-h4000dp")
  fun thePageHoldsAt412dpAnd200PercentFontScaleInLightAndDark() {
    val dark = mutableStateOf(false)
    compose.setContent {
      val base = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2f)) {
        HakoTheme(
          appearance = Appearance(mode = if (dark.value) ThemeMode.DARK else ThemeMode.LIGHT),
          systemDark = dark.value,
        ) {
          Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
          ) {
            StatsUi().Content(state(), Modifier.fillMaxSize())
          }
        }
      }
    }

    for (isDark in listOf(false, true)) {
      dark.value = isDark
      compose.waitForIdle()
      val root = compose.onRoot().getUnclippedBoundsInRoot()
      val content =
        compose
          .onAllNodes(
            SemanticsMatcher("text or description") { node ->
              node.config.contains(SemanticsProperties.Text) ||
                node.config.contains(SemanticsProperties.ContentDescription)
            },
            useUnmergedTree = true,
          )
          .fetchSemanticsNodes()
      assertTrue("the page draws text at dark=$isDark", content.isNotEmpty())
      for (i in content.indices) {
        val bounds =
          compose
            .onAllNodes(
              SemanticsMatcher("text or description") { node ->
                node.config.contains(SemanticsProperties.Text) ||
                  node.config.contains(SemanticsProperties.ContentDescription)
              },
              useUnmergedTree = true,
            )[i]
            .getUnclippedBoundsInRoot()
        if (bounds.right - bounds.left <= 0.dp) continue
        assertTrue("dark=$isDark node starts inside: $bounds", bounds.left >= root.left - 0.5.dp)
        assertTrue(
          "dark=$isDark node ends inside $root: $bounds",
          bounds.right <= root.right + 0.5.dp,
        )
      }
      compose.onNodeWithTag("stats.monthBar.12").assertIsDisplayed()
    }
  }

  private fun show(state: StatsScreen.State) {
    compose.setContent { StatsUi().Content(state, Modifier) }
  }

  private fun state(
    finished: FinishedStats = finishedStats(),
  ): StatsScreen.State =
    StatsScreen.State(
      finished = finished,
      inProgressByKind = mapOf(Kind.ANIME to 1, Kind.MANGA to 1, Kind.BOOK to 0),
      recent = emptyList(),
      eventSink = {},
    )

  private fun finishedStats(): FinishedStats =
    FinishedStats(
      thisYear = 3,
      thisMonth = 1,
      allTime = 6,
      currentYear = 2026,
      firstYear = 2024,
      years =
        listOf(
          FinishedYear(2026, 3, mapOf(Kind.ANIME to 1, Kind.MANGA to 1, Kind.BOOK to 1)),
          FinishedYear(2025, 2, mapOf(Kind.ANIME to 2, Kind.MANGA to 0, Kind.BOOK to 0)),
          FinishedYear(2024, 1, mapOf(Kind.ANIME to 0, Kind.MANGA to 1, Kind.BOOK to 0)),
        ),
      months =
        mapOf(
          2024 to months(anime = emptyMap(), manga = mapOf(1 to 1), book = emptyMap()),
          2025 to months(anime = mapOf(2 to 2), manga = emptyMap(), book = emptyMap()),
          2026 to months(anime = mapOf(1 to 1), manga = mapOf(2 to 1), book = mapOf(3 to 1)),
        ),
    )

  private fun months(
    anime: Map<Int, Int>,
    manga: Map<Int, Int>,
    book: Map<Int, Int>,
  ): List<FinishedMonth> =
    Month.entries.map { month ->
      val byKind =
        mapOf(
          Kind.ANIME to (anime[month.value] ?: 0),
          Kind.MANGA to (manga[month.value] ?: 0),
          Kind.BOOK to (book[month.value] ?: 0),
        )
      FinishedMonth(month, byKind.values.sum(), byKind)
    }
}
