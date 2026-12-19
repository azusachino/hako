package com.azusachino.hako.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.azusachino.hako.settings.DEFAULT_THEME_PRESET

/**
 * AC-44: one seed-color swatch — the seed, and the pair of Material 3 tonal-spot schemes derived
 * from it. Another swatch is one more entry in [ThemePresets.all] and nothing else
 * (`docs/decisions/0004-settings-appearance-and-backup.md`).
 */
@Immutable
data class ThemePreset(
  /** The stored id, which is what [com.azusachino.hako.settings.Settings.themePreset] holds. */
  val id: String,
  /** The name the picker shows. */
  val name: String,
  /** The swatch's one seed: the primary palette, and the hue its neutrals keep. */
  val seed: Color,
) {
  /** AC-44: the preset's light scheme, derived once from its seeds. */
  val light: ColorScheme by lazy { scheme(dark = false) }

  /** AC-44: the preset's dark scheme, derived once from the same seeds. */
  val dark: ColorScheme by lazy { scheme(dark = true) }
}

/**
 * AC-44: the seed-color swatches, Kazumi's picker's colors (`vendor/kazumi`,
 * `lib/bean/settings/color_type.dart`): green first, which is also Kazumi's own default
 * (`Colors.green`, `#4CAF50`), then the others in its picker's order. A stored id that names none
 * of these falls back to green.
 */
object ThemePresets {
  /** The default: Kazumi's green, the seed its own picker and fresh install open with. */
  val green = ThemePreset(id = DEFAULT_THEME_PRESET, name = "Green", seed = Color(0xFF4CAF50))

  val teal = ThemePreset(id = "teal", name = "Teal", seed = Color(0xFF009688))

  val blue = ThemePreset(id = "blue", name = "Blue", seed = Color(0xFF2196F3))

  val indigo = ThemePreset(id = "indigo", name = "Indigo", seed = Color(0xFF3F51B5))

  val violet = ThemePreset(id = "violet", name = "Violet", seed = Color(0xFF6750A4))

  val pink = ThemePreset(id = "pink", name = "Pink", seed = Color(0xFFE91E63))

  val yellow = ThemePreset(id = "yellow", name = "Yellow", seed = Color(0xFFFFEB3B))

  val orange = ThemePreset(id = "orange", name = "Orange", seed = Color(0xFFFF9800))

  val deepOrange = ThemePreset(id = "deepOrange", name = "Deep orange", seed = Color(0xFFFF5722))

  /** AC-44: the swatches the picker draws, green first. */
  val all: List<ThemePreset> =
    listOf(green, teal, blue, indigo, violet, pink, yellow, orange, deepOrange)

  /** AC-44: the swatch the app opens in until the owner picks another. */
  val default: ThemePreset
    get() = green

  /** AC-44: the swatch an id names, or green when the stored id is one this build lost. */
  fun byId(id: String): ThemePreset = all.firstOrNull { it.id == id } ?: default
}

/** A neutral palette keeps the seed's hue at the strength a surface can carry. */
private const val NEUTRAL_CHROMA = 4.0

/** The variant neutrals, one step stronger than the plain neutrals so outlines read. */
private const val NEUTRAL_VARIANT_CHROMA = 8.0

/**
 * AC-44: Material's error color, the one palette a theme carries whatever its seed is, so a failure
 * looks the same red in every preset.
 */
private val errorPalette = TonalPalette.of(Color(0xFFB3261E))

/**
 * AC-44: a preset's scheme for one variant. Every role is one tone of one of the four palettes the
 * preset's seeds name, at the tones Material 3 assigns each role, so a light scheme is a dark
 * scheme read at the other end of the same ramps.
 */
private fun ThemePreset.scheme(dark: Boolean): ColorScheme {
  // One seed: the secondary and tertiary palettes are the seed's own palette at their roles'
  // tones, which is what the presets' absent second and third seeds stated.
  val primary = TonalPalette.of(seed)
  val neutral = primary.muted(NEUTRAL_CHROMA)
  val neutralVariant = primary.muted(NEUTRAL_VARIANT_CHROMA)
  return if (dark) {
    darkColorScheme(
      primary = primary.tone(80),
      onPrimary = primary.tone(20),
      primaryContainer = primary.tone(30),
      onPrimaryContainer = primary.tone(90),
      inversePrimary = primary.tone(40),
      secondary = primary.tone(80),
      onSecondary = primary.tone(20),
      secondaryContainer = primary.tone(30),
      onSecondaryContainer = primary.tone(90),
      tertiary = primary.tone(80),
      onTertiary = primary.tone(20),
      tertiaryContainer = primary.tone(30),
      onTertiaryContainer = primary.tone(90),
      background = neutral.tone(6),
      onBackground = neutral.tone(90),
      surface = neutral.tone(6),
      onSurface = neutral.tone(90),
      surfaceVariant = neutralVariant.tone(30),
      onSurfaceVariant = neutralVariant.tone(80),
      surfaceTint = primary.tone(80),
      surfaceBright = neutral.tone(24),
      surfaceDim = neutral.tone(6),
      surfaceContainerLowest = neutral.tone(4),
      surfaceContainerLow = neutral.tone(10),
      surfaceContainer = neutral.tone(12),
      surfaceContainerHigh = neutral.tone(17),
      surfaceContainerHighest = neutral.tone(22),
      inverseSurface = neutral.tone(90),
      inverseOnSurface = neutral.tone(20),
      error = errorPalette.tone(80),
      onError = errorPalette.tone(20),
      errorContainer = errorPalette.tone(30),
      onErrorContainer = errorPalette.tone(90),
      outline = neutralVariant.tone(60),
      outlineVariant = neutralVariant.tone(30),
      scrim = Color.Black,
    )
  } else {
    lightColorScheme(
      primary = primary.tone(40),
      onPrimary = primary.tone(100),
      primaryContainer = primary.tone(90),
      onPrimaryContainer = primary.tone(10),
      inversePrimary = primary.tone(80),
      secondary = primary.tone(40),
      onSecondary = primary.tone(100),
      secondaryContainer = primary.tone(90),
      onSecondaryContainer = primary.tone(10),
      tertiary = primary.tone(40),
      onTertiary = primary.tone(100),
      tertiaryContainer = primary.tone(90),
      onTertiaryContainer = primary.tone(10),
      background = neutral.tone(99),
      onBackground = neutral.tone(10),
      surface = neutral.tone(99),
      onSurface = neutral.tone(10),
      surfaceVariant = neutralVariant.tone(90),
      onSurfaceVariant = neutralVariant.tone(30),
      surfaceTint = primary.tone(40),
      surfaceBright = neutral.tone(98),
      surfaceDim = neutral.tone(87),
      surfaceContainerLowest = neutral.tone(100),
      surfaceContainerLow = neutral.tone(96),
      surfaceContainer = neutral.tone(94),
      surfaceContainerHigh = neutral.tone(92),
      surfaceContainerHighest = neutral.tone(90),
      inverseSurface = neutral.tone(20),
      inverseOnSurface = neutral.tone(95),
      error = errorPalette.tone(40),
      onError = errorPalette.tone(100),
      errorContainer = errorPalette.tone(90),
      onErrorContainer = errorPalette.tone(10),
      outline = neutralVariant.tone(50),
      outlineVariant = neutralVariant.tone(80),
      scrim = Color.Black,
    )
  }
}

/**
 * AC-76: Pure black, over a dark scheme. The page and the flat containers become `#000000`; the
 * higher containers keep their tone above black, so a card still reads as raised instead of
 * dissolving into the page. `surfaceContainerLow` stays at `neutral.tone(10)` — the zero-elevation
 * tonal cards draw on it, and black-on-black would hide them on OLED screens (ADR 0005), so only
 * `background`, `surface`, `surfaceDim` and `surfaceContainerLowest` are emptied.
 */
internal fun ColorScheme.withPureBlack(): ColorScheme =
  copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
  )
