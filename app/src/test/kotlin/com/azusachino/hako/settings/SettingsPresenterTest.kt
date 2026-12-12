package com.azusachino.hako.settings

import com.azusachino.hako.accounts.AccountsScreen
import com.azusachino.hako.importer.ImportScreen
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-46 from the settings side: the index lists the six sections in order and opens each one, and
 * the Trackers section keeps Accounts (AC-1 to AC-4) and the Bangumi import (AC-19 to AC-21) one
 * tap away, where the removed Me tab used to hold them.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsPresenterTest {
  /** AC-46: Appearance, Library, Sync, Trackers, Backup and About, in that order. */
  @Test
  fun theIndexListsTheSixSections() = runTest {
    SettingsPresenter(FakeNavigator(SettingsScreen)).test {
      assertEquals(SettingsSection.entries, awaitItem().sections)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-46: a section without its own screen still opens the placeholder its slice replaces. */
  @Test
  fun openingAPlaceholderSectionPushesItsScreen() = runTest {
    val navigator = FakeNavigator(SettingsScreen)
    SettingsPresenter(navigator).test {
      awaitItem().eventSink(SettingsScreen.Event.Open(SettingsSection.LIBRARY))

      assertEquals(SettingsSectionScreen(SettingsSection.LIBRARY), navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-46 and AC-1 to AC-4: the Trackers section opens the existing accounts screen. */
  @Test
  fun trackersOpensTheAccountsScreen() = runTest {
    val screen = SettingsSectionScreen(SettingsSection.TRACKERS)
    val navigator = FakeNavigator(screen)
    SettingsSectionPresenter(navigator, screen).test {
      val state = awaitItem()
      assertEquals(SettingsSection.TRACKERS, state.section)
      state.eventSink(SettingsSectionScreen.Event.OpenAccounts)

      assertEquals(AccountsScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-46 and AC-19 to AC-21: and the import that was a row on the removed Me tab. */
  @Test
  fun trackersOpensTheBangumiImport() = runTest {
    val screen = SettingsSectionScreen(SettingsSection.TRACKERS)
    val navigator = FakeNavigator(screen)
    SettingsSectionPresenter(navigator, screen).test {
      awaitItem().eventSink(SettingsSectionScreen.Event.OpenImport)

      assertEquals(ImportScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }
}
