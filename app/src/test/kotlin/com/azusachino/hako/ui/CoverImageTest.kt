package com.azusachino.hako.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-29, AC-31, AC-34: a tracker that sends no cover URL must still leave a cover-shaped hole the
 * grid, the detail page and search can lay out around. Sources:
 * <https://developer.android.com/develop/ui/compose/testing> for the rule, and
 * <https://coil-kt.github.io/coil/compose/> for the states the composable answers.
 */
@RunWith(RobolectricTestRunner::class)
class CoverImageTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun aCoverWithNoUrlShowsThePlaceholder() {
    compose.setContent { CoverImage(url = null, contentDescription = "Sousou no Frieren") }

    compose.onNodeWithTag(CoverImageTag).assertIsDisplayed()
    compose.onNodeWithTag(CoverImagePlaceholderTag).assertIsDisplayed()
  }

  @Test
  fun aCoverWithNoUrlIsStillDescribed() {
    compose.setContent { CoverImage(url = null, contentDescription = "Sousou no Frieren") }

    compose.onNodeWithContentDescription("Sousou no Frieren").assertIsDisplayed()
  }

  /** AC-94: a non-blank cover address keeps the box and placeholder while it loads or fails. */
  @Test
  fun aCoverThatIsLoadingOrFailedKeepsItsBoxAndPlaceholder() {
    compose.setContent {
      CoverImage(url = "file:///missing/hako-cover.jpg", contentDescription = "Sousou no Frieren")
    }

    compose.onNodeWithTag(CoverImageTag).assertIsDisplayed()
    compose.onNodeWithTag(CoverImagePlaceholderTag).assertIsDisplayed()
  }
}
