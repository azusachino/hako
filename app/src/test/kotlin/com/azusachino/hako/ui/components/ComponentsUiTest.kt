package com.azusachino.hako.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The shared components' behavior, from the seams the screens use: the pill [TabBar]'s labels,
 * counts and selection events; [ConnectedButtonGroup]'s one-tap selection; [TonalCard] drawing its
 * content. Source: <https://developer.android.com/develop/ui/compose/testing>.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h1200dp")
class ComponentsUiTest {
  @get:Rule val compose = createComposeRule()

  /** AC-65's pill tabs: labels with live counts, and the selected pill marked selected. */
  @Test
  fun theTabBarShowsItsCountsAndSelects() {
    val selected = mutableListOf<Int>()
    compose.setContent {
      TabBar(
        tabs = listOf(PillTab("All", 4), PillTab("Current", 1), PillTab("Completed")),
        selectedTab = 1,
        onSelect = selected::add,
      )
    }

    compose.onNodeWithText("All 4").assertIsDisplayed()
    compose.onNodeWithText("Current 1").assertIsDisplayed()
    compose.onNodeWithText("Completed").assertIsDisplayed()
    compose.onNodeWithText("Current 1").assertIsSelected()

    compose.onNodeWithText("All 4").performClick()

    assertEquals(listOf(0), selected)
  }

  /** AC-66's Grid/List toggle: the segments carry their label and select on one tap. */
  @Test
  fun theConnectedButtonGroupSelectsOnOneTap() {
    val selected = mutableListOf<String>()
    compose.setContent {
      ConnectedButtonGroup(
        options = listOf(ConnectedOption("Grid", "Grid"), ConnectedOption("List", "List")),
        selected = "Grid",
        onSelect = selected::add,
      )
    }

    compose.onNodeWithContentDescription("Grid").assertIsSelected()
    compose.onNodeWithText("Grid").assertIsDisplayed()
    compose.onNodeWithText("List").assertIsDisplayed()

    compose.onNodeWithText("List").performClick()

    assertEquals(listOf("List"), selected)
  }

  /**
   * AC-76's tonal card: the content shows, and the card applies the theme's `surfaceContainerLow`
   * tier with `0.dp` elevation — the tone, not a shadow, raises it. The card publishes the color
   * and elevation it applies as semantics ([TonalCardContainerColorKey], [TonalCardElevationKey]),
   * so the test reads the drawn values instead of trusting a text node alone.
   */
  @Test
  fun theTonalCardShowsItsContentOnATonalZeroElevationSurface() {
    var themeContainer: Color? = null
    compose.setContent {
      themeContainer = MaterialTheme.colorScheme.surfaceContainerLow
      TonalCard { Text("card content") }
    }

    compose.onNodeWithText("card content").assertIsDisplayed()
    val card =
      compose
        .onNode(SemanticsMatcher("the tonal card") { it.config.contains(TonalCardElevationKey) })
        .fetchSemanticsNode()
    assertEquals(themeContainer, card.config[TonalCardContainerColorKey])
    assertEquals(0.dp, card.config[TonalCardElevationKey])
  }
}
