package com.azusachino.hako.settings

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-46 and AC-57 from the index's side: the six sections in the owner's order, each row led by its
 * own Material glyph (drawn here, which inflates every vector the enum names), a tap sending `Open`
 * for that section alone, and no title of the index's own — the shell's top bar titles the Settings
 * tab. The screen is driven from a state the tests build, the way the presenter hands it one.
 * Source: <https://developer.android.com/develop/ui/compose/testing>.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsUiTest {
  @get:Rule val compose = createComposeRule()

  /** AC-46: every section leads with its own glyph, and no two sections share one. */
  @Test
  fun everySectionLeadsWithItsOwnGlyph() {
    show(mutableListOf())

    // The row is clickable and merges its children, so the glyph is a node only unmerged; the
    // phone-height window shows five rows, so each is scrolled into view before it is checked.
    for (section in SettingsSection.entries) {
      compose
        .onNodeWithTag("settings.icon.${section.name}", useUnmergedTree = true)
        .performScrollTo()
        .assertIsDisplayed()
    }
    val glyphs = SettingsSection.entries.map { it.icon }
    assertEquals(glyphs.size, glyphs.toSet().size)
  }

  /** AC-46: the rows read in the owner's order, and a tap opens that section alone. */
  @Test
  fun theRowsReadInOrderAndATapOpensThatSection() {
    val events = mutableListOf<SettingsScreen.Event>()
    show(events)

    val tops =
      SettingsSection.entries.map { section ->
        compose.onNodeWithText(section.title).fetchSemanticsNode().positionInRoot.y
      }
    assertEquals(tops, tops.sorted())

    compose.onNodeWithText("Trackers").performClick()

    assertEquals(listOf(SettingsScreen.Event.Open(SettingsSection.TRACKERS)), events)
  }

  /** AC-57: the index is the Settings tab's root, so the shell's bar above carries the title. */
  @Test
  fun theIndexDrawsNoTitleOfItsOwn() {
    show(mutableListOf())

    assertTrue(compose.onAllNodesWithText("Settings").fetchSemanticsNodes().isEmpty())
  }

  private fun show(events: MutableList<SettingsScreen.Event>) {
    compose.setContent {
      SettingsUi()
        .Content(
          SettingsScreen.State(
            sections = SettingsSection.entries.toList(),
            eventSink = events::add,
          ),
          Modifier,
        )
    }
  }
}
