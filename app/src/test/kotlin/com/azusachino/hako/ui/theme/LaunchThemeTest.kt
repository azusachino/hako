package com.azusachino.hako.ui.theme

import android.app.UiModeManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import com.azusachino.hako.HakoApplication
import com.azusachino.hako.MainActivity
import com.azusachino.hako.R
import com.azusachino.hako.applyStoredSyncSchedule
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.settings.ThemeMode
import com.azusachino.hako.sync.PeriodicPullScheduling
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-81: the day/night launch theme matches the default preset's light and dark backgrounds,
 * `ThemeMode` maps onto `UiModeManager.setApplicationNightMode`, the stored mode is applied at
 * start and on change without re-applying an equal mode, and `MainActivity` handles `uiMode`
 * configuration changes in place so switching mode never drops the screen or scroll position.
 */
@RunWith(RobolectricTestRunner::class)
class LaunchThemeTest {
  /** AC-81: Light, Dark, and System map to `MODE_NIGHT_NO`, `MODE_NIGHT_YES`, `MODE_NIGHT_AUTO`. */
  @Test
  fun themeModeMapsToThePlatformNightMode() {
    assertEquals(UiModeManager.MODE_NIGHT_NO, ThemeMode.LIGHT.toPlatformNightMode())
    assertEquals(UiModeManager.MODE_NIGHT_YES, ThemeMode.DARK.toPlatformNightMode())
    assertEquals(UiModeManager.MODE_NIGHT_AUTO, ThemeMode.SYSTEM.toPlatformNightMode())
  }

  /** AC-81: applying a mode calls the platform once; repeating the same mode does nothing. */
  @Test
  fun appNightModeAppliesAtStartAndOnChangeAndSkipsWhenEqual() {
    val applied = mutableListOf<Int>()
    val controller = AppNightMode { applied += it }

    controller.apply(ThemeMode.DARK)
    controller.apply(ThemeMode.DARK)
    controller.apply(ThemeMode.SYSTEM)
    controller.apply(ThemeMode.SYSTEM)
    controller.apply(ThemeMode.LIGHT)
    controller.apply(ThemeMode.LIGHT)

    assertEquals(
      listOf(
        UiModeManager.MODE_NIGHT_YES,
        UiModeManager.MODE_NIGHT_AUTO,
        UiModeManager.MODE_NIGHT_NO,
      ),
      applied,
    )
  }

  /** AC-81: cold start reads the stored mode and applies it once; first composition skips it. */
  @Test
  fun coldStartAppliesTheStoredThemeMode() = runBlocking {
    val store =
      object : SettingsStore {
        private val state = MutableStateFlow(Settings(themeMode = ThemeMode.DARK))
        override val settings: Flow<Settings> = state

        override suspend fun update(transform: (Settings) -> Settings) {
          state.value = transform(state.value)
        }
      }
    val applied = mutableListOf<Int>()
    val nightMode = AppNightMode { applied += it }
    val scheduling =
      object : PeriodicPullScheduling {
        override fun apply(settings: Settings) = Unit
      }

    val stored = applyStoredSyncSchedule(store, scheduling, nightMode)
    // Simulates the first composition's LaunchedEffect(settings.themeMode) seeing the same value.
    nightMode.apply(stored.themeMode)

    assertEquals(listOf(UiModeManager.MODE_NIGHT_YES), applied)
  }

  /** AC-81: light and dark launch colors equal the default preset's light and dark backgrounds. */
  @Test
  fun launchBackgroundColorsMatchTheDefaultPresetInLightAndDark() {
    val app = ApplicationProvider.getApplicationContext<HakoApplication>()

    val lightConfig =
      Configuration(app.resources.configuration).apply {
        uiMode =
          (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
      }
    val darkConfig =
      Configuration(app.resources.configuration).apply {
        uiMode =
          (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
      }

    val lightColor =
      app.createConfigurationContext(lightConfig).getColor(R.color.hako_launch_background)
    val darkColor =
      app.createConfigurationContext(darkConfig).getColor(R.color.hako_launch_background)

    assertEquals(
      "light launch color #${lightColor.toUInt().toString(16)} vs default light background #${ThemePresets.default.light.background.toArgb().toUInt().toString(16)}",
      ThemePresets.default.light.background.toArgb(),
      lightColor,
    )
    assertEquals(
      "dark launch color #${darkColor.toUInt().toString(16)} vs default dark background #${ThemePresets.default.dark.background.toArgb().toUInt().toString(16)}",
      ThemePresets.default.dark.background.toArgb(),
      darkColor,
    )
  }

  /**
   * AC-81: the manifest uses `Theme.Hako`, and `MainActivity` handles `uiMode` configuration
   * changes in place so switching mode in Appearance never recreates the activity.
   */
  @Test
  fun manifestUsesTheHakoLaunchThemeAndHandlesUiModeConfigChanges() {
    val app = ApplicationProvider.getApplicationContext<HakoApplication>()
    assertEquals(R.style.Theme_Hako, app.applicationInfo.theme)

    @Suppress("DEPRECATION")
    val activityInfo =
      app.packageManager.getActivityInfo(
        android.content.ComponentName(app, MainActivity::class.java),
        0,
      )
    assertTrue(
      "MainActivity must declare android:configChanges=\"uiMode\"",
      activityInfo.configChanges and ActivityInfo.CONFIG_UI_MODE != 0,
    )
  }
}
