package com.azusachino.hako.ui.components

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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

  /** AC-76's tonal card draws its content on the card surface, with nothing else to read. */
  @Test
  fun theTonalCardShowsItsContent() {
    compose.setContent { TonalCard { Text("card content") } }

    compose.onNodeWithText("card content").assertIsDisplayed()
  }
}
