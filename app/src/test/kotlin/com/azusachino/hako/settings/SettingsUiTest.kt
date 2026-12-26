package com.azusachino.hako.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.azusachino.hako.ui.components.TonalCardContainerColorKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * AC-46, AC-57 and AC-92 from the index's side: three groups (Display, Sync, App), each a header
 * over one `TonalCard` of rows; every row leads with its own Material glyph, shows its title and
 * current value, holds at 412dp wide and 200% font scale with at least 48dp touch targets, and a
 * tap opens that section alone. The shell's top bar titles the Settings tab, so the index draws no
 * title of its own. Source: <https://developer.android.com/develop/ui/compose/testing>.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h1200dp")
class SettingsUiTest {
  @get:Rule val compose = createComposeRule()

  private val values =
    mapOf(
      SettingsSection.APPEARANCE to "System · Green",
      SettingsSection.TRACKERS to "2 of 3 signed in",
      SettingsSection.SYNC to "Every 6 hours · Wi-Fi only",
      SettingsSection.BACKUP to "Every day · Last run failed: Folder permission was lost",
      SettingsSection.ABOUT to "1.2.3",
    )

  /** AC-46: every section leads with its own glyph, and no two sections share one. */
  @Test
  fun everySectionLeadsWithItsOwnGlyph() {
    show(mutableListOf())

    for (section in SettingsSection.entries) {
      compose
        .onNodeWithTag("settings.icon.${section.name}", useUnmergedTree = true)
        .performScrollTo()
        .assertIsDisplayed()
    }
    val glyphs = SettingsSection.entries.map { it.icon }
    assertEquals(glyphs.size, glyphs.toSet().size)
  }

  /** AC-92: three group headers over three tonal cards, in the owner's order. */
  @Test
  fun theIndexDrawsThreeGroupsOverThreeTonalCards() {
    show(mutableListOf())

    val titles =
      listOf("Display", "Sync", "App").map { title ->
        compose.onNodeWithTag("settings.group.$title").fetchSemanticsNode().positionInRoot.y
      }
    assertEquals(titles, titles.sorted())
    for (title in listOf("Display", "Sync", "App")) {
      val card = compose.onNodeWithTag("settings.card.$title").fetchSemanticsNode()
      assertTrue("$title sits on a tonal card", card.config.contains(TonalCardContainerColorKey))
    }
  }

  /** AC-92: rows read the current values, in group order, and a tap opens that section alone. */
  @Test
  fun theRowsShowTheirValuesInOrderAndATapOpensThatSection() {
    val events = mutableListOf<SettingsScreen.Event>()
    show(events)

    for (section in SettingsSection.entries) {
      compose.onNodeWithText(values.getValue(section)).assertIsDisplayed()
    }
    val tops =
      SettingsSection.entries.map { section ->
        compose.onNodeWithTag("settings.row.${section.name}").fetchSemanticsNode().positionInRoot.y
      }
    assertEquals(tops, tops.sorted())

    compose.onNodeWithTag("settings.row.TRACKERS").performClick()

    assertEquals(listOf(SettingsScreen.Event.Open(SettingsSection.TRACKERS)), events)
  }

  /** AC-57: the index is the Settings tab's root, so the shell's bar above carries the title. */
  @Test
  fun theIndexDrawsNoTitleOfItsOwn() {
    show(mutableListOf())

    assertTrue(compose.onAllNodesWithText("Settings").fetchSemanticsNodes().isEmpty())
  }

  /**
   * AC-92: every row stays inside a 412dp-wide screen at 200% font scale and meets the 48dp touch
   * target.
   */
  @Test
  fun theRowsFitAt412dpAnd200PercentFontScaleWith48dpTargets() {
    var density = Density(1f)
    compose.setContent {
      density = LocalDensity.current
      val base = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2f)) {
        SettingsUi()
          .Content(
            SettingsScreen.State(
              groups = groups(),
              eventSink = {},
            ),
            Modifier,
          )
      }
    }

    val rootWidth = compose.onRoot().fetchSemanticsNode().boundsInRoot.width
    val minHeight = with(density) { 48.dp.toPx() }
    for (section in SettingsSection.entries) {
      val bounds = compose.onNodeWithTag("settings.row.${section.name}").getUnclippedBoundsInRoot()
      assertTrue("${section.name} stays inside the screen: $bounds", bounds.right <= 412.dp)
      assertTrue(
        "${section.name} has a 48dp touch target: $bounds",
        bounds.bottom - bounds.top >= 48.dp,
      )
    }
    assertTrue("root has a width: $rootWidth", rootWidth > 0f)
    assertTrue("minimum row height is positive: $minHeight", minHeight > 0f)
  }

  private fun groups(): List<SettingsScreen.Group> =
    SettingsGroup.entries.map { group ->
      SettingsScreen.Group(
        title = group.title,
        rows =
          SettingsSection.entries
            .filter { it.group == group }
            .map { section ->
              SettingsScreen.Row(section, section.title, values.getValue(section))
            },
      )
    }

  private fun show(events: MutableList<SettingsScreen.Event>) {
    compose.setContent {
      SettingsUi()
        .Content(
          SettingsScreen.State(groups = groups(), eventSink = events::add),
          Modifier,
        )
    }
  }
}
