package com.azusachino.hako.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.azusachino.hako.settings.DEFAULT_THEME_PRESET

/**
 * AC-44: one named theme preset — the seed colors, and the pair of Material 3 schemes derived from
 * them. A seventh preset is one more entry in [ThemePresets.all] and nothing else
 * (`docs/decisions/0004-settings-appearance-and-backup.md`).
 */
@Immutable
data class ThemePreset(
  /** The stored id, which is what [com.azusachino.hako.settings.Settings.themePreset] holds. */
  val id: String,
  /** The name the picker shows. */
  val name: String,
  /** The preset's one seed: the primary palette, and the hue its neutrals keep. */
  val seed: Color,
  /** The secondary palette's seed, the seed itself when the preset states none. */
  val secondarySeed: Color = seed,
  /** The tertiary palette's seed, the seed itself when the preset states none. */
  val tertiarySeed: Color = seed,
) {
  /** AC-44: the preset's light scheme, derived once from its seeds. */
  val light: ColorScheme by lazy { scheme(dark = false) }

  /** AC-44: the preset's dark scheme, derived once from the same seeds. */
  val dark: ColorScheme by lazy { scheme(dark = true) }
}

/**
 * AC-44: hako's six presets. Each is one saturated seed, so the picker's cards are six different
 * colors rather than six greys, and the default is hako's own — the app icon's brown and gold
 * (`docs/decisions/0004-settings-appearance-and-backup.md`).
 */
object ThemePresets {
  /** The default: the launcher icon's brown, its gold as the second accent, and a sage third. */
  val hako =
    ThemePreset(
      id = DEFAULT_THEME_PRESET,
      name = "Hako",
      seed = Color(0xFF7C3A28),
      secondarySeed = Color(0xFFE9A73A),
      tertiarySeed = Color(0xFF6E8B3D),
    )

  val sakura = ThemePreset(id = "sakura", name = "Sakura", seed = Color(0xFFB3204F))

  val indigo = ThemePreset(id = "indigo", name = "Indigo", seed = Color(0xFF3F51B5))

  val forest = ThemePreset(id = "forest", name = "Forest", seed = Color(0xFF1B5E20))

  val lagoon = ThemePreset(id = "lagoon", name = "Lagoon", seed = Color(0xFF00695C))

  val plum = ThemePreset(id = "plum", name = "Plum", seed = Color(0xFF6A1B9A))

  /** AC-44: the presets the picker draws, hako's own first. */
  val all: List<ThemePreset> = listOf(hako, sakura, indigo, forest, lagoon, plum)

  /** AC-44: the preset the app opens in until the owner picks another. */
  val default: ThemePreset
    get() = hako

  /** AC-44: the preset an id names, or the default when the stored id is one this build lost. */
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
  val primary = TonalPalette.of(seed)
  val secondary = TonalPalette.of(secondarySeed)
  val tertiary = TonalPalette.of(tertiarySeed)
  val neutral = primary.muted(NEUTRAL_CHROMA)
  val neutralVariant = primary.muted(NEUTRAL_VARIANT_CHROMA)
  return if (dark) {
    darkColorScheme(
      primary = primary.tone(80),
      onPrimary = primary.tone(20),
      primaryContainer = primary.tone(30),
      onPrimaryContainer = primary.tone(90),
      inversePrimary = primary.tone(40),
      secondary = secondary.tone(80),
      onSecondary = secondary.tone(20),
      secondaryContainer = secondary.tone(30),
      onSecondaryContainer = secondary.tone(90),
      tertiary = tertiary.tone(80),
      onTertiary = tertiary.tone(20),
      tertiaryContainer = tertiary.tone(30),
      onTertiaryContainer = tertiary.tone(90),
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
      secondary = secondary.tone(40),
      onSecondary = secondary.tone(100),
      secondaryContainer = secondary.tone(90),
      onSecondaryContainer = secondary.tone(10),
      tertiary = tertiary.tone(40),
      onTertiary = tertiary.tone(100),
      tertiaryContainer = tertiary.tone(90),
      onTertiaryContainer = tertiary.tone(10),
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
