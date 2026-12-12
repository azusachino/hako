package com.azusachino.hako.settings

import com.azusachino.hako.settings.about.AboutScreen
import com.azusachino.hako.settings.appearance.AppearanceScreen
import com.azusachino.hako.settings.backup.BackupScreen
import com.azusachino.hako.settings.library.LibrarySettingsScreen
import com.azusachino.hako.settings.sync.SyncSettingsScreen
import com.azusachino.hako.settings.trackers.TrackersScreen
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-46 from the settings side: the index lists the six sections in order and every one of them
 * opens its own screen. There is no shared section route left to fall back to, so this is the test
 * that no section is a placeholder.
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

  /** AC-46: each of the six sections opens the screen its own slice built. */
  @Test
  fun everySectionOpensItsOwnScreen() = runTest {
    assertEquals(
      mapOf(
        SettingsSection.APPEARANCE to AppearanceScreen,
        SettingsSection.LIBRARY to LibrarySettingsScreen,
        SettingsSection.SYNC to SyncSettingsScreen,
        SettingsSection.TRACKERS to TrackersScreen,
        SettingsSection.BACKUP to BackupScreen,
        SettingsSection.ABOUT to AboutScreen,
      ),
      SettingsSection.entries.associateWith { section ->
        val navigator = FakeNavigator(SettingsScreen)
        SettingsPresenter(navigator).test {
          awaitItem().eventSink(SettingsScreen.Event.Open(section))
          cancelAndIgnoreRemainingEvents()
        }
        navigator.awaitNextScreen()
      },
    )
  }
}
