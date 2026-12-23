package com.azusachino.hako.ui.theme

import android.app.UiModeManager
import com.azusachino.hako.settings.ThemeMode

/**
 * AC-81: maps hako's [ThemeMode] onto [UiModeManager.setApplicationNightMode]'s constants (API
 * 31+), which the platform persists for this app so the next cold start's launch window and splash
 * screen open in the right day/night variant before the process runs.
 *
 * `ThemeMode.SYSTEM` maps to [UiModeManager.MODE_NIGHT_AUTO]: in `setApplicationNightMode`,
 * `MODE_NIGHT_AUTO` clears the app-local override so the app follows the system's dark theme,
 * whereas `MODE_NIGHT_CUSTOM` is a custom time schedule.
 *
 * Sources:
 * <https://developer.android.com/reference/android/app/UiModeManager#setApplicationNightMode(int)>,
 * <https://developer.android.com/develop/ui/views/theming/darktheme>.
 */
fun ThemeMode.toPlatformNightMode(): Int =
  when (this) {
    ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
    ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
    ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
  }

/**
 * AC-81: persists the app's [ThemeMode] to [UiModeManager.setApplicationNightMode], skipping calls
 * when the mode already in force equals [mode] so repeated emissions never loop or flicker.
 */
class AppNightMode(private val setPlatformNightMode: (Int) -> Unit) {
  private var lastApplied: ThemeMode? = null

  @Synchronized
  fun apply(mode: ThemeMode) {
    if (lastApplied == mode) return
    lastApplied = mode
    setPlatformNightMode(mode.toPlatformNightMode())
  }
}
