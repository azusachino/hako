package com.azusachino.hako.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/**
 * AC-35, AC-44 and AC-45: the app's theme, drawn from the stored [Appearance]. The scheme is the
 * chosen preset's light or dark palette, or Dynamic (wallpaper) when that is the choice and the
 * device is Android 12 or later; the mode decides which variant, following the device at System,
 * which is the default; and Pure black replaces the dark surfaces with `#000000`.
 *
 * The appearance is read before the first composition ([com.azusachino.hako.MainActivity]), and it
 * arrives as a `Flow` afterwards, so a change reaches this call without a restart
 * (`docs/decisions/0004-settings-appearance-and-backup.md`).
 */
@Composable
fun HakoTheme(
  appearance: Appearance = Appearance(),
  systemDark: Boolean = isSystemInDarkTheme(),
  sdkInt: Int = Build.VERSION.SDK_INT,
  content: @Composable () -> Unit,
) {
  val dark = appearance.isDark(systemDark)
  val context = LocalContext.current
  val colorScheme =
    when {
      appearance.dynamic && dynamicColorAvailable(sdkInt) ->
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
      else -> schemeFor(ThemePresets.byId(appearance.presetId), dark, appearance.pureBlack)
    }
  MaterialTheme(colorScheme = colorScheme, content = content)
}

/**
 * AC-44 and AC-45: the preset's scheme for [dark], with Pure black over the dark variant. The light
 * variant is unaffected, because the toggle draws the dark surfaces the dark scheme owns.
 */
fun schemeFor(preset: ThemePreset, dark: Boolean, pureBlack: Boolean): ColorScheme =
  when {
    !dark -> preset.light
    pureBlack -> preset.dark.withPureBlack()
    else -> preset.dark
  }
