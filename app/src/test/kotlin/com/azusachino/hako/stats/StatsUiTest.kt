package com.azusachino.hako.stats

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.shell.StatsScreen
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Stats's Activity-over-time connected `ButtonGroup`: single-choice semantics (`selectableGroup` +
 * `Role.RadioButton`), checked state switching on tap, and at least 48dp touch targets.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class StatsUiTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun chartToggleUsesSingleChoiceSemanticsAnd48dpTouchTargets() {
    compose.setContent { StatsUi().Content(sampleState(), androidx.compose.ui.Modifier) }

    val hasRadioRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
    val hasSelectableGroup =
      SemanticsMatcher("has SelectableGroup") {
        it.config.contains(SemanticsProperties.SelectableGroup)
      }

    compose.onNodeWithTag("stats.chartToggle").assert(hasSelectableGroup)

    val bars = compose.onNodeWithText("14 days")
    val heatmap = compose.onNodeWithText("12 weeks")

    bars.assertIsDisplayed().assert(hasRadioRole).assertIsOn().assertHeightIsAtLeast(48.dp)
    heatmap.assertIsDisplayed().assert(hasRadioRole).assertIsOff().assertHeightIsAtLeast(48.dp)

    heatmap.performClick()

    bars.assertIsOff()
    heatmap.assertIsOn()
  }

  private fun sampleState(): StatsScreen.State {
    val today = LocalDate.of(2026, 12, 20)
    val days = (0..13).map { i -> StatsScreen.DayUnits(today.minusDays((13 - i).toLong()), i % 4) }
    val weeks =
      (11 downTo 0).map { w ->
        (6 downTo 0).map { d -> StatsScreen.DayUnits(today.minusDays(w * 7L + d), (w + d) % 3) }
      }
    return StatsScreen.State(
      completed = 10,
      completedByKind = mapOf(Kind.ANIME to 6, Kind.MANGA to 4),
      active = 2,
      thisMonth = 15,
      days = days,
      weeks = weeks,
      inProgressByKind = mapOf(Kind.ANIME to 1, Kind.MANGA to 1),
      inProgressUnits = 20,
      inProgressTotalUnits = 40,
      recent = emptyList(),
      eventSink = {},
    )
  }
}
