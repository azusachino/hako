package com.azusachino.hako.settings

import com.azusachino.hako.BuildConfig
import com.azusachino.hako.settings.about.AboutPresenter
import com.azusachino.hako.settings.about.AboutScreen
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-56: Settings → About shows the version, the license and a link to the source repository. The
 * version is read from `BuildConfig`, so the assertion names the same value Gradle stamps into the
 * APK the owner installs; the license and the link are the constants the screen carries.
 */
@RunWith(RobolectricTestRunner::class)
class AboutPresenterTest {
  /** AC-56: the version row reads the build's own version name, not a copy of it. */
  @Test
  fun theScreenShowsTheBuildVersion() = runTest {
    AboutPresenter(FakeNavigator(AboutScreen)).test {
      val version = awaitItem().version

      assertEquals(BuildConfig.VERSION_NAME, version)
      assertTrue(version.isNotBlank())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-56: the license row names the license the repository offers the source under. */
  @Test
  fun theScreenShowsTheLicense() = runTest {
    AboutPresenter(FakeNavigator(AboutScreen)).test {
      assertEquals("MIT", awaitItem().license)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-56: the source row carries one repository URL, and it is the project's own. */
  @Test
  fun theScreenShowsTheSourceLink() = runTest {
    AboutPresenter(FakeNavigator(AboutScreen)).test {
      assertEquals("https://github.com/azusachino/hako", awaitItem().sourceUrl)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-56 and AC-46: Back returns to the Settings index this section was opened from. */
  @Test
  fun backReturnsToTheIndex() = runTest {
    val navigator = FakeNavigator(AboutScreen)
    AboutPresenter(navigator).test {
      awaitItem().eventSink(AboutScreen.Event.Back)

      navigator.awaitPop()
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-46 and AC-56: the index's About row opens this section's screen, not the placeholder. */
  @Test
  fun theAboutRowOpensTheAboutScreen() = runTest {
    val navigator = FakeNavigator(SettingsScreen)
    settingsIndexPresenter(navigator).test {
      awaitItem().eventSink(SettingsScreen.Event.Open(SettingsSection.ABOUT))

      assertEquals(AboutScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }
}
