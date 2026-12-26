package com.azusachino.hako.stats

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.stats.FinishedMonth
import com.azusachino.hako.core.stats.FinishedStats
import com.azusachino.hako.core.stats.FinishedYear
import com.azusachino.hako.settings.ThemeMode
import com.azusachino.hako.shell.StatsScreen
import com.azusachino.hako.ui.theme.Appearance
import com.azusachino.hako.ui.theme.HakoTheme
import com.azusachino.hako.ui.theme.ThemePresets
import com.azusachino.hako.ui.theme.schemeFor
import java.time.Instant
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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
  fun aMonthBarCarriesItsMonthAndCountsAndTappingItShowsThemAndMarksItSelected() {
    show(state())

    compose
      .onNodeWithTag("stats.monthBar.3")
      .assertContentDescriptionEquals("March 2026: Anime 0 · Manga 0 · Book 1")
      .assertIsNotSelected()
    compose.onNodeWithTag("stats.monthDetail").assertDoesNotExist()

    compose.onNodeWithTag("stats.monthBar.3").performClick()

    compose.onNodeWithTag("stats.monthBar.3").assertIsSelected()
    compose
      .onNodeWithTag("stats.monthDetail")
      .assertIsDisplayed()
      .assertTextEquals("March 2026: Anime 0 · Manga 0 · Book 1")

    compose.onNodeWithTag("stats.monthBar.3").performClick()
    compose.onNodeWithTag("stats.monthBar.3").assertIsNotSelected()
    compose.onNodeWithTag("stats.monthDetail").assertDoesNotExist()
  }

  @Test
  fun theHeroSaysItCountsFinishedWorks() {
    show(state())

    compose.onNodeWithTag("stats.heroHeading").assertTextEquals("Finished")
  }

  @Test
  fun monthLabelsUseTheLocalesShortNamesAtNormalFontScale() {
    show(state())

    val locale = Locale.getDefault()
    for (month in Month.entries) {
      compose
        .onNodeWithTag("stats.monthLabel.${month.value}", useUnmergedTree = true)
        .assertTextEquals(month.getDisplayName(TextStyle.SHORT, locale))
    }
  }

  @Test
  fun monthLabelsAndBarDescriptionsFollowTheComposeConfigurationLocale() {
    compose.setContent {
      val base = LocalConfiguration.current
      val config = Configuration(base).apply { setLocale(Locale.FRANCE) }
      CompositionLocalProvider(LocalConfiguration provides config) {
        StatsUi().Content(state(), Modifier)
      }
    }

    val french = Locale.FRANCE
    compose
      .onNodeWithTag("stats.monthLabel.1", useUnmergedTree = true)
      .assertTextEquals(Month.JANUARY.getDisplayName(TextStyle.SHORT, french))
    val january =
      "${Month.JANUARY.getDisplayName(TextStyle.FULL, french)} 2026: Anime 1 · Manga 1 · Book 0"
    compose.onNodeWithTag("stats.monthBar.1").assertContentDescriptionEquals(january)
    compose.onNodeWithTag("stats.monthBar.1").performClick()
    compose.onNodeWithTag("stats.monthDetail").assertTextEquals(january)
  }

  @Test
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  @Config(qualifiers = "w412dp-h1200dp")
  fun monthLabelsStayReadableWithoutOverlapAt200PercentFontScale() {
    compose.setContent {
      val base = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2f)) {
        HakoTheme(appearance = Appearance(mode = ThemeMode.LIGHT), systemDark = false) {
          Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
          ) {
            StatsUi().Content(state(), Modifier.fillMaxSize())
          }
        }
      }
    }

    val locale = Locale.getDefault()
    val bounds =
      (1..12).map { value ->
        val node =
          compose
            .onNodeWithTag("stats.monthLabel.$value", useUnmergedTree = true)
            .fetchSemanticsNode()
        val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
        val month = Month.of(value)
        val allowed =
          setOf(
            month.getDisplayName(TextStyle.SHORT, locale),
            month.getDisplayName(TextStyle.NARROW, locale),
          )
        assertTrue("month $value label '$text' is short or narrow", text in allowed)
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult]?.action?.invoke(layouts)
        assertTrue("month $value has a text layout", layouts.isNotEmpty())
        assertTrue("month $value has no visual overflow", !layouts.first().hasVisualOverflow)
        compose
          .onNodeWithTag("stats.monthLabel.$value", useUnmergedTree = true)
          .getUnclippedBoundsInRoot()
      }
    for (row in listOf(0 until 6, 6 until 12)) {
      for (index in row.start until row.endInclusive) {
        assertTrue(
          "label ${index + 1} at ${bounds[index]} does not overlap ${index + 2} at ${bounds[index + 1]}",
          bounds[index].right <= bounds[index + 1].left + 0.5.dp,
        )
      }
    }
  }

  @Test
  fun monthTouchAreasAreAtLeast48dpAt412dpAndFormTwoRows() {
    show(state())

    assertMonthTouchAreas()
    val firstRow = boundsOfMonth(1).top
    assertEquals("six months in the first row", 0f, abs((boundsOfMonth(6).top - firstRow).value))
    val secondRow = boundsOfMonth(7).top
    assertTrue("the second row starts below the first", secondRow > firstRow)
    assertEquals("six months in the second row", 0f, abs((boundsOfMonth(12).top - secondRow).value))
  }

  @Test
  @Config(qualifiers = "w360dp-h915dp")
  fun monthTouchAreasAreAtLeast48dpAt360dp() {
    show(state())

    assertMonthTouchAreas()
    assertTrue("two rows at 360dp", boundsOfMonth(7).top > boundsOfMonth(1).top)
  }

  @Test
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  @Config(qualifiers = "w412dp-h1200dp")
  fun monthTouchAreasAreAtLeast48dpAt200PercentFontScale() {
    compose.setContent {
      val base = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2f)) {
        HakoTheme(appearance = Appearance(mode = ThemeMode.LIGHT), systemDark = false) {
          Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
          ) {
            StatsUi().Content(state(), Modifier.fillMaxSize())
          }
        }
      }
    }

    assertMonthTouchAreas()
  }

  @Test
  @Config(qualifiers = "w800dp-h1200dp")
  fun monthTouchAreasUseOneRowWhenEachCanBe48dp() {
    show(state())

    assertMonthTouchAreas()
    val top = boundsOfMonth(1).top
    for (month in 1..12) {
      assertEquals(
        "month $month shares the single row",
        0f,
        abs((boundsOfMonth(month).top - top).value),
      )
    }
  }

  @Test
  fun eachMonthWritesItsTotalAboveItsBarAndAnEmptyMonthWritesNothing() {
    show(state())

    compose.onNodeWithTag("stats.monthTotal.1", useUnmergedTree = true).assertTextEquals("2")
    compose.onNodeWithTag("stats.monthTotal.3", useUnmergedTree = true).assertTextEquals("1")
    compose.onNodeWithTag("stats.monthTotal.12", useUnmergedTree = true).assertDoesNotExist()

    val total =
      compose.onNodeWithTag("stats.monthTotal.3", useUnmergedTree = true).getUnclippedBoundsInRoot()
    val bar =
      compose.onNodeWithTag("stats.monthStack.3", useUnmergedTree = true).getUnclippedBoundsInRoot()
    assertTrue("the total $total sits above the bar $bar", total.bottom <= bar.top + 0.5.dp)
  }

  @Test
  fun stackedPartsLeaveATwoDpGapBetweenKinds() {
    show(state())

    val anime =
      compose
        .onNodeWithTag("stats.monthSegment.1.ANIME", useUnmergedTree = true)
        .getUnclippedBoundsInRoot()
    val manga =
      compose
        .onNodeWithTag("stats.monthSegment.1.MANGA", useUnmergedTree = true)
        .getUnclippedBoundsInRoot()
    val upper = if (anime.top <= manga.top) anime else manga
    val lower = if (anime.top <= manga.top) manga else anime
    val gap = lower.top - upper.bottom
    assertTrue("stacked parts leave a 2dp gap, got $gap", gap >= 1.5.dp)
  }

  @Test
  fun theThreeKindColorsStayDistinct() {
    // Stated threshold: every pair stays at least 70 apart in 0..255 sRGB Euclidean distance.
    val threshold = 70.0
    val colors = Kind.entries.map { kindColor(it) }
    for (i in colors.indices) {
      for (j in i + 1 until colors.size) {
        val distance = rgbDistance(colors[i], colors[j])
        assertTrue(
          "${Kind.entries[i]} vs ${Kind.entries[j]} distance $distance < $threshold",
          distance >= threshold,
        )
      }
    }
  }

  @Test
  fun theSelectedMonthOutlineKeepsThreeToOneContrastOnTheCardInEveryPresetAndMode() {
    val threshold = 3.0
    val modes =
      listOf(
        Triple("light", false, false),
        Triple("dark", true, false),
        Triple("pure black", true, true),
      )
    for (preset in ThemePresets.all) {
      for ((label, dark, pureBlack) in modes) {
        val scheme = schemeFor(preset, dark, pureBlack)
        val ratio = contrastRatio(selectedMonthOutlineColor(scheme), scheme.surfaceContainerLow)
        assertTrue(
          "${preset.id} $label outline contrast $ratio < $threshold against card" +
            " ${scheme.surfaceContainerLow}",
          ratio >= threshold,
        )
      }
    }
  }

  @Test
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  fun markingAMonthDrawsNoFillBehindItsBarsAndMovesNothing() {
    compose.setContent {
      HakoTheme(appearance = Appearance(mode = ThemeMode.LIGHT), systemDark = false) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          StatsUi().Content(state(), Modifier.fillMaxSize())
        }
      }
    }
    compose.waitForIdle()
    val totalBefore =
      compose.onNodeWithTag("stats.monthTotal.3", useUnmergedTree = true).getUnclippedBoundsInRoot()
    val stackBefore =
      compose.onNodeWithTag("stats.monthStack.3", useUnmergedTree = true).getUnclippedBoundsInRoot()
    val labelBefore =
      compose.onNodeWithTag("stats.monthLabel.3", useUnmergedTree = true).getUnclippedBoundsInRoot()

    compose.onNodeWithTag("stats.monthBar.3").performClick()
    compose.waitForIdle()
    compose.onNodeWithTag("stats.monthBar.3").assertIsSelected()

    assertSameBounds(
      "total",
      totalBefore,
      compose
        .onNodeWithTag("stats.monthTotal.3", useUnmergedTree = true)
        .getUnclippedBoundsInRoot(),
    )
    assertSameBounds(
      "bar",
      stackBefore,
      compose
        .onNodeWithTag("stats.monthStack.3", useUnmergedTree = true)
        .getUnclippedBoundsInRoot(),
    )
    assertSameBounds(
      "month label",
      labelBefore,
      compose
        .onNodeWithTag("stats.monthLabel.3", useUnmergedTree = true)
        .getUnclippedBoundsInRoot(),
    )

    val outline =
      compose
        .onNodeWithTag("stats.monthOutline.3", useUnmergedTree = true)
        .getUnclippedBoundsInRoot()
    val stack =
      compose.onNodeWithTag("stats.monthStack.3", useUnmergedTree = true).getUnclippedBoundsInRoot()
    val total =
      compose.onNodeWithTag("stats.monthTotal.3", useUnmergedTree = true).getUnclippedBoundsInRoot()
    val clearance = 1.5.dp
    assertTrue("bar clears the outline left", stack.left - outline.left >= clearance)
    assertTrue("bar clears the outline right", outline.right - stack.right >= clearance)
    assertTrue("bar clears the outline bottom", outline.bottom - stack.bottom >= clearance)
    assertTrue("total clears the outline top", total.top - outline.top >= clearance)
    assertTrue("total clears the outline left", total.left - outline.left >= clearance)
    assertTrue("total clears the outline right", outline.right - total.right >= clearance)

    // At 412dp the surfaceContainerLow card shows through above the tapped month's bar stack.
    val density = compose.density.density
    val pixelMap = compose.onRoot().captureToImage().toPixelMap()
    val x = (((outline.left + outline.right).value / 2f) * density).toInt()
    val y = ((outline.top.value + 8f) * density).toInt()
    val pixel = pixelMap[x, y]
    val scheme = schemeFor(ThemePresets.green, dark = false, pureBlack = false)
    assertColorClose("no fill: card shows through", pixel, scheme.surfaceContainerLow)
    assertTrue(
      "the tapped month draws no surfaceContainerHighest fill: $pixel",
      !colorClose(pixel, scheme.surfaceContainerHighest, 0.02f),
    )
  }

  @Test
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  fun theSelectedMonthOutlineClearsTheTallestBarAndTotalAt360dp412dpAnd200PercentFontScale() {
    val width = mutableStateOf(412.dp)
    val fontScale = mutableStateOf(1f)
    compose.setContent {
      val base = LocalDensity.current
      CompositionLocalProvider(
        LocalDensity provides Density(base.density, fontScale = fontScale.value),
      ) {
        Box(Modifier.width(width.value)) { StatsUi().Content(state(), Modifier) }
      }
    }
    compose.waitForIdle()
    // Month 1 has 2026's tallest total (2), so it is the bar and total that must still fit.
    compose.onNodeWithTag("stats.monthBar.1").performClick()
    compose.waitForIdle()
    compose.onNodeWithTag("stats.monthBar.1").assertIsSelected()

    for ((label, w, scale) in
      listOf(
        Triple("412dp", 412.dp, 1f),
        Triple("360dp", 360.dp, 1f),
        Triple("412dp at 200% font scale", 412.dp, 2f),
      )) {
      width.value = w
      fontScale.value = scale
      compose.waitForIdle()
      compose.onNodeWithTag("stats.monthBar.1").assertIsSelected()
      val context = "${label} (fontScale=$scale)"
      val outline =
        compose
          .onNodeWithTag("stats.monthOutline.1", useUnmergedTree = true)
          .getUnclippedBoundsInRoot()
      val stack =
        compose
          .onNodeWithTag("stats.monthStack.1", useUnmergedTree = true)
          .getUnclippedBoundsInRoot()
      val total =
        compose
          .onNodeWithTag("stats.monthTotal.1", useUnmergedTree = true)
          .getUnclippedBoundsInRoot()
      for ((name, rect) in listOf("bar" to stack, "total" to total)) {
        val corners =
          listOf(
            rect.left.value to rect.top.value,
            rect.right.value to rect.top.value,
            rect.left.value to rect.bottom.value,
            rect.right.value to rect.bottom.value,
          )
        for ((x, y) in corners) {
          val clearance = clearanceFromStrokeInnerEdge(x, y, outline)
          assertTrue(
            "$context: $name corner ($x,$y) keeps only $clearance dp from the stroke's inner" +
              " edge; outline=$outline, $name=$rect",
            clearance >= 1f,
          )
        }
      }
    }
  }

  @Test
  fun theThreeKindColorsKeepThreeToOneContrastOnTheCardInEveryPresetAndMode() {
    val threshold = 3.0
    val modes =
      listOf(
        Triple("light", false, false),
        Triple("dark", true, false),
        Triple("pure black", true, true),
      )
    for (preset in ThemePresets.all) {
      for ((label, dark, pureBlack) in modes) {
        val card = schemeFor(preset, dark, pureBlack).surfaceContainerLow
        for (kind in Kind.entries) {
          val ratio = contrastRatio(kindColor(kind), card)
          assertTrue(
            "${preset.id} $label ${kind.name} contrast $ratio < $threshold against card $card",
            ratio >= threshold,
          )
        }
      }
    }
  }

  private fun contrastRatio(a: Color, b: Color): Double {
    val la = luminance(a)
    val lb = luminance(b)
    return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
  }

  private fun luminance(color: Color): Double {
    fun channel(value: Float): Double {
      val v = value.toDouble()
      return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(color.red) +
      0.7152 * channel(color.green) +
      0.0722 * channel(color.blue)
  }

  private fun rgbDistance(a: Color, b: Color): Double {
    val dr = (a.red - b.red) * 255.0
    val dg = (a.green - b.green) * 255.0
    val db = (a.blue - b.blue) * 255.0
    return sqrt(dr * dr + dg * dg + db * db)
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
    compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag("stats.year.2025"))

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
    compose.onNode(hasScrollAction()).performScrollToNode(hasText("In progress"))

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

  @Test
  fun theChartFollowsTheCurrentYearUntilTheOwnerPicksOneThenKeepsIt() {
    val current = mutableStateOf(state())
    compose.setContent { StatsUi().Content(current.value, Modifier) }

    compose.onNodeWithTag("stats.chartYear").assertTextEquals("2026")
    current.value = state(finished = finishedStats(currentYear = 2027))
    compose.waitForIdle()
    compose.onNodeWithTag("stats.chartYear").assertTextEquals("2027")

    compose.onNodeWithContentDescription("Previous year").performClick()
    compose.onNodeWithTag("stats.chartYear").assertTextEquals("2026")
    current.value = state(finished = finishedStats(currentYear = 2028))
    compose.waitForIdle()
    compose.onNodeWithTag("stats.chartYear").assertTextEquals("2026")
  }

  @Test
  fun theRecentLogShowsTheDeviceZoneSoAnEntryCanFallOnAnotherDay() {
    val original = TimeZone.getDefault()
    try {
      TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
      val entry =
        StatsScreen.RecentEntry(
          itemId = "a1",
          title = "Alpha",
          coverUrl = null,
          kind = Kind.ANIME,
          summary = "+1 → 1",
          badge = "Local",
          // 23:30 UTC on December 20 is 08:30 on December 21 in Tokyo.
          timestamp = Instant.parse("2026-12-20T23:30:00Z"),
        )
      compose.setContent {
        val base = LocalConfiguration.current
        val config = Configuration(base).apply { setLocale(Locale.US) }
        CompositionLocalProvider(LocalConfiguration provides config) {
          StatsUi().Content(state(recent = listOf(entry)), Modifier)
        }
      }
      compose.onNode(hasScrollAction()).performScrollToNode(hasText("Recent log"))

      assertTrue(
        "Tokyo day 12/21 shown",
        compose.onAllNodesWithText("12/21", substring = true).fetchSemanticsNodes().isNotEmpty(),
      )
      assertTrue(
        "UTC day 12/20 is not shown",
        compose.onAllNodesWithText("12/20", substring = true).fetchSemanticsNodes().isEmpty(),
      )
    } finally {
      TimeZone.setDefault(original)
    }
  }

  private fun assertSameBounds(label: String, before: DpRect, after: DpRect) {
    assertTrue("$label top moved: $before -> $after", abs((after.top - before.top).value) < 0.01f)
    assertTrue(
      "$label left moved: $before -> $after",
      abs((after.left - before.left).value) < 0.01f,
    )
    assertTrue(
      "$label right moved: $before -> $after",
      abs((after.right - before.right).value) < 0.01f,
    )
    assertTrue(
      "$label bottom moved: $before -> $after",
      abs((after.bottom - before.bottom).value) < 0.01f,
    )
  }

  /**
   * Clearance inside the stroke's inner edge of a rounded border drawn inside [outline], positive
   * inside: AC-93's 1.5dp stroke on a 4dp rounded box, measuring from the inner rounded edge.
   */
  private fun clearanceFromStrokeInnerEdge(x: Float, y: Float, outline: DpRect): Float {
    val stroke = 1.5f
    val outerRadius = 4f
    val innerLeft = outline.left.value + stroke
    val innerTop = outline.top.value + stroke
    val innerRight = outline.right.value - stroke
    val innerBottom = outline.bottom.value - stroke
    val radius = (outerRadius - stroke).coerceAtLeast(0f)
    val centerX = (innerLeft + innerRight) / 2f
    val centerY = (innerTop + innerBottom) / 2f
    val coreHalfWidth = ((innerRight - innerLeft) / 2f - radius).coerceAtLeast(0f)
    val coreHalfHeight = ((innerBottom - innerTop) / 2f - radius).coerceAtLeast(0f)
    val dx = abs(x - centerX) - coreHalfWidth
    val dy = abs(y - centerY) - coreHalfHeight
    val noX = maxOf(dx, 0f)
    val noY = maxOf(dy, 0f)
    val toCore = sqrt(noX * noX + noY * noY) + minOf(maxOf(dx, dy), 0f)
    return radius - toCore
  }

  private fun assertColorClose(label: String, actual: Color, expected: Color) {
    assertTrue("$label: expected $expected, got $actual", colorClose(actual, expected, 0.02f))
  }

  private fun colorClose(actual: Color, expected: Color, tolerance: Float): Boolean =
    abs(actual.red - expected.red) <= tolerance &&
      abs(actual.green - expected.green) <= tolerance &&
      abs(actual.blue - expected.blue) <= tolerance &&
      abs(actual.alpha - expected.alpha) <= tolerance

  private fun boundsOfMonth(month: Int) =
    compose.onNodeWithTag("stats.monthBar.$month").getUnclippedBoundsInRoot()

  private fun assertMonthTouchAreas() {
    val bounds = (1..12).map { boundsOfMonth(it) }
    for ((index, b) in bounds.withIndex()) {
      val width = b.right - b.left
      val height = b.bottom - b.top
      assertTrue("month ${index + 1} touch width $width >= 48dp", width >= 47.9.dp)
      assertTrue("month ${index + 1} touch height $height >= 48dp", height >= 47.9.dp)
    }
    for (i in bounds.indices) {
      for (j in i + 1 until bounds.size) {
        val overlapX =
          minOf(bounds[i].right, bounds[j].right) - maxOf(bounds[i].left, bounds[j].left)
        val overlapY =
          minOf(bounds[i].bottom, bounds[j].bottom) - maxOf(bounds[i].top, bounds[j].top)
        assertTrue(
          "month touch areas ${i + 1} and ${j + 1} do not overlap: ${bounds[i]} vs ${bounds[j]}",
          overlapX <= 0.5.dp || overlapY <= 0.5.dp,
        )
      }
    }
  }

  private fun show(state: StatsScreen.State) {
    compose.setContent { StatsUi().Content(state, Modifier) }
  }

  private fun state(
    finished: FinishedStats = finishedStats(),
    recent: List<StatsScreen.RecentEntry> = emptyList(),
  ): StatsScreen.State =
    StatsScreen.State(
      finished = finished,
      inProgressByKind = mapOf(Kind.ANIME to 1, Kind.MANGA to 1, Kind.BOOK to 0),
      recent = recent,
      eventSink = {},
    )

  private fun finishedStats(currentYear: Int = 2026): FinishedStats =
    FinishedStats(
      thisYear = 3,
      thisMonth = 1,
      allTime = 6,
      currentYear = currentYear,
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
          2026 to months(anime = mapOf(1 to 1), manga = mapOf(1 to 1), book = mapOf(3 to 1)),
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
