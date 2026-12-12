package com.azusachino.hako.ui.theme

import android.os.Build
import com.azusachino.hako.settings.DEFAULT_THEME_PRESET
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.ThemeMode

/**
 * AC-44 and AC-45: what the theme needs from the settings, as one value — the preset, the mode,
 * Pure black and whether Dynamic (wallpaper) is the choice. It is derived from [Settings] rather
 * than stored, so the theme, the picker and a restore all read the same three keys.
 */
data class Appearance(
  /** AC-44: the chosen preset's id; [ThemePresets.byId] resolves it. */
  val presetId: String = DEFAULT_THEME_PRESET,
  /** AC-45: Light, Dark or System. */
  val mode: ThemeMode = ThemeMode.SYSTEM,
  /** AC-45: dark surfaces drawn as `#000000`. */
  val pureBlack: Boolean = false,
  /** AC-44: Dynamic (wallpaper) instead of a preset. */
  val dynamic: Boolean = false,
)

/** AC-44 and AC-45: the stored choice, which is what a cold start draws its first frame from. */
fun Settings.appearance(): Appearance =
  Appearance(
    presetId = themePreset,
    mode = themeMode,
    pureBlack = pureBlack,
    dynamic = dynamicColor,
  )

/** AC-45: whether this variant is dark — System follows the device, which is the default. */
fun Appearance.isDark(systemDark: Boolean): Boolean =
  when (mode) {
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
    ThemeMode.SYSTEM -> systemDark
  }

/**
 * AC-44: Dynamic (wallpaper) is offered only on Android 12 and later, where a wallpaper's palette
 * exists to read. `minSdk` is 33 today, so the offer is always made; the check stays because the
 * offer is the behavior the criterion states, and an older device must not be shown it.
 */
fun dynamicColorAvailable(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
  sdkInt >= Build.VERSION_CODES.S
