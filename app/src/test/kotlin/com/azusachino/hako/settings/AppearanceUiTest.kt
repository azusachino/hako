package com.azusachino.hako.settings

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.azusachino.hako.settings.appearance.AppearanceScreen
import com.azusachino.hako.settings.appearance.AppearanceUi
import com.azusachino.hako.settings.appearance.title
import com.azusachino.hako.ui.theme.ThemePresets
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * AC-92 from the Appearance page's side: the tab the Collection opens on sits there under the label
 * *Open Collection on*, with all six choices and a tap sending that tab.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h1200dp")
class AppearanceUiTest {
  @get:Rule val compose = createComposeRule()

  /** AC-92: the label and the six tabs are on the page, and a tap chooses one. */
  @Test
  fun theOpenCollectionTabLivesOnAppearanceUnderItsLabel() {
    val events = mutableListOf<AppearanceScreen.Event>()
    compose.setContent {
      AppearanceUi()
        .Content(
          AppearanceScreen.State(
            presets =
              ThemePresets.all.map { preset ->
                AppearanceScreen.State.Preset(
                  preset.id,
                  preset.name,
                  preset.light.primary,
                  preset.dark.primary,
                )
              },
            chosenPresetId = ThemePresets.default.id,
            dynamic = false,
            dynamicAvailable = true,
            mode = ThemeMode.SYSTEM,
            pureBlack = false,
            collectionTab = CollectionTab.ALL,
            eventSink = events::add,
          ),
          Modifier,
        )
    }

    compose.onNode(hasScrollAction()).performScrollToNode(hasText("Open Collection on"))
    compose.onNodeWithText("Open Collection on").assertIsDisplayed()

    for (tab in CollectionTab.entries) {
      compose.onNode(hasScrollAction()).performScrollToNode(hasText(tab.title()))
      compose.onNodeWithText(tab.title()).assertIsDisplayed()
    }

    compose.onNodeWithText("Completed").performClick()

    assertEquals(listOf(AppearanceScreen.Event.SetCollectionTab(CollectionTab.COMPLETED)), events)
  }
}
