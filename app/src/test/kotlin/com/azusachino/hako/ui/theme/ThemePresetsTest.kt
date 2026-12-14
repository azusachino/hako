package com.azusachino.hako.ui.theme

import android.os.Build
import androidx.compose.ui.graphics.Color
import com.azusachino.hako.settings.DEFAULT_THEME_PRESET
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The strength the scheme's neutral palette keeps, the same one the presets derive with. */
private const val NEUTRAL_CHROMA = 4.0

/**
 * AC-44 and AC-45: the preset layer. Six or more named presets, each one seed through the tonal
 * palettes to a light and a dark scheme, hako's own as the default; the mode picks the variant,
 * Pure black empties the dark surfaces, and Dynamic is offered from Android 12 only.
 */
class ThemePresetsTest {
  /** AC-44: at least six presets, each with an id and a name of its own. */
  @Test
  fun thereAreAtLeastSixNamedPresets() {
    assertTrue("at least six presets, was ${ThemePresets.all.size}", ThemePresets.all.size >= 6)
    assertEquals(ThemePresets.all.size, ThemePresets.all.map { it.id }.toSet().size)
    assertEquals(ThemePresets.all.size, ThemePresets.all.map { it.name }.toSet().size)
    assertTrue(ThemePresets.all.all { it.id.isNotBlank() && it.name.isNotBlank() })
  }

  /**
   * AC-44: every preset derives both variants from its seed without colliding with another preset,
   * which is the whole point of six seeds — a grey pair of schemes would pass a count and fail
   * this.
   */
  @Test
  fun everyPresetYieldsADistinctLightAndDistinctDarkScheme() {
    val light = ThemePresets.all.map { it.light.primary }
    val dark = ThemePresets.all.map { it.dark.primary }

    assertEquals(ThemePresets.all.size, light.toSet().size)
    assertEquals(ThemePresets.all.size, dark.toSet().size)
    ThemePresets.all.forEach { preset ->
      assertNotEquals(preset.id, preset.light.primary, preset.dark.primary)
      assertNotEquals(preset.id, preset.light.surface, preset.dark.surface)
    }
  }

  /** AC-44: the default is hako's own preset, built around the app icon's brown and gold. */
  @Test
  fun theDefaultPresetIsHakosOwn() {
    assertEquals(ThemePresets.hako, ThemePresets.byId(DEFAULT_THEME_PRESET))
    assertEquals(ThemePresets.hako, ThemePresets.default)
    assertEquals(Color(0xFF7C3A28), ThemePresets.hako.seed)
    assertEquals(Color(0xFFE9A73A), ThemePresets.hako.secondarySeed)
  }

  /** AC-44: an id this build does not know still opens the app, in the default preset. */
  @Test
  fun anUnknownPresetIdFallsBackToTheDefault() {
    assertEquals(ThemePresets.hako, ThemePresets.byId("a-preset-this-build-lost"))
  }

  /**
   * AC-76: Pure black empties the flat dark surfaces and keeps `surfaceContainerLow` raised, so the
   * zero-elevation tonal cards stay visibly raised on OLED screens (ADR 0005, which amends AC-45's
   * v0.2 claim that `surfaceContainerLow` went black too).
   */
  @Test
  fun pureBlackKeepsSurfaceContainerLowDistinctFromTheBlackSurfaces() {
    ThemePresets.all.forEach { preset ->
      val scheme = schemeFor(preset, dark = true, pureBlack = true)

      assertEquals(preset.id, Color.Black, scheme.background)
      assertEquals(preset.id, Color.Black, scheme.surface)
      assertEquals(preset.id, Color.Black, scheme.surfaceDim)
      assertEquals(preset.id, Color.Black, scheme.surfaceContainerLowest)
      // The tonal cards' container is the preset's neutral at tone 10, never black.
      assertEquals(
        preset.id,
        TonalPalette.of(preset.seed).muted(NEUTRAL_CHROMA).tone(10),
        scheme.surfaceContainerLow,
      )
      assertNotEquals(preset.id, Color.Black, scheme.surfaceContainerLow)
      assertNotEquals(preset.id, Color.Black, scheme.onSurface)
      assertNotEquals(preset.id, Color.Black, scheme.surfaceContainerHigh)
    }
  }

  /** AC-76: `withPureBlack()` itself, for every preset: `surface` `#000000`, container distinct. */
  @Test
  fun withPureBlackSetsSurfaceToBlackAndKeepsSurfaceContainerLowDistinct() {
    ThemePresets.all.forEach { preset ->
      val pureBlack = preset.dark.withPureBlack()

      assertEquals(preset.id, Color.Black, pureBlack.surface)
      assertNotEquals(preset.id, Color.Black, pureBlack.surfaceContainerLow)
      assertEquals(
        "the container is the dark scheme's own tone, untouched",
        preset.dark.surfaceContainerLow,
        pureBlack.surfaceContainerLow,
      )
    }
  }

  /** AC-45: the toggle draws dark surfaces, so the light variant is the same with it on or off. */
  @Test
  fun pureBlackLeavesTheLightSchemeAlone() {
    ThemePresets.all.forEach { preset ->
      assertEquals(
        schemeFor(preset, dark = false, pureBlack = false),
        schemeFor(preset, dark = false, pureBlack = true),
      )
    }
  }

  /** AC-45: Light, Dark or System, which follows the device and is the default. */
  @Test
  fun theModeDecidesWhichVariantIsDark() {
    assertFalse(Appearance(mode = ThemeMode.LIGHT).isDark(systemDark = true))
    assertTrue(Appearance(mode = ThemeMode.DARK).isDark(systemDark = false))
    assertTrue(Appearance(mode = ThemeMode.SYSTEM).isDark(systemDark = true))
    assertFalse(Appearance(mode = ThemeMode.SYSTEM).isDark(systemDark = false))
  }

  /** AC-44: Dynamic (wallpaper) is offered on Android 12 and later, and not before. */
  @Test
  fun dynamicIsOfferedFromAndroidTwelve() {
    assertFalse(dynamicColorAvailable(sdkInt = Build.VERSION_CODES.S - 1))
    assertTrue(dynamicColorAvailable(sdkInt = Build.VERSION_CODES.S))
    assertTrue(dynamicColorAvailable(sdkInt = 34))
  }

  /** AC-44 and AC-45: the stored keys are the appearance the theme draws, unchanged. */
  @Test
  fun theStoredKeysAreTheAppearance() {
    val settings =
      Settings(
        themePreset = ThemePresets.plum.id,
        themeMode = ThemeMode.DARK,
        dynamicColor = false,
        pureBlack = true,
      )

    val appearance = settings.appearance()

    assertEquals(ThemePresets.plum.id, appearance.presetId)
    assertEquals(ThemeMode.DARK, appearance.mode)
    assertTrue(appearance.pureBlack)
    assertFalse(appearance.dynamic)
    // The default, before anything is written, is hako's preset in System mode.
    assertEquals(ThemePresets.hako.id, Settings().appearance().presetId)
    assertEquals(ThemeMode.SYSTEM, Settings().appearance().mode)
    assertFalse(Settings().appearance().dynamic)
  }
}
