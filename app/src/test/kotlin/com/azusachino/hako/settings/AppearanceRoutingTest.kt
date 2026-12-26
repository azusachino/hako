package com.azusachino.hako.settings

import com.azusachino.hako.settings.appearance.AppearanceScreen
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-44 and AC-46: the Appearance section opens the screen slice 25 built. The other five sections
 * are checked by their own slices and by [SettingsPresenterTest.everySectionOpensItsOwnScreen].
 */
@RunWith(RobolectricTestRunner::class)
class AppearanceRoutingTest {
  @Test
  fun appearanceOpensTheAppearanceScreen() = runTest {
    val navigator = FakeNavigator(SettingsScreen)
    settingsIndexPresenter(navigator).test {
      awaitItem().eventSink(SettingsScreen.Event.Open(SettingsSection.APPEARANCE))

      assertEquals(AppearanceScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }
}
