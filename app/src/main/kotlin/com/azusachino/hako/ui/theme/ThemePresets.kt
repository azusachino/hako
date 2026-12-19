package com.azusachino.hako.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.azusachino.hako.settings.DEFAULT_THEME_PRESET
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import com.materialkolor.dynamiccolor.ColorSpec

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

/**
 * AC-44: a swatch's scheme for one variant: Material Color Utilities' tonal-spot variant over the
 * seed — primary at chroma 36 on the seed's hue, secondary at chroma 16 on the same hue, tertiary
 * at chroma 24 on the hue 60° on, neutrals at 6 and 8 — the exact derivation Kazumi's
 * `ThemeData(colorSchemeSeed:)` generates. The spec is pinned to 2021, which is the spec Flutter's
 * generator (and so Kazumi) produces; the 2025 spec's role tones differ.
 */
private fun ThemePreset.scheme(dark: Boolean): ColorScheme =
  dynamicColorScheme(
    seedColor = seed,
    isDark = dark,
    style = PaletteStyle.TonalSpot,
    specVersion = ColorSpec.SpecVersion.SPEC_2021,
  )

/**
 * AC-76: Pure black, over a dark scheme. The page and the flat containers become `#000000`; the
 * higher containers keep their tone above black, so a card still reads as raised instead of
 * dissolving into the page. `surfaceContainerLow` keeps the dark scheme's neutral tone 10 — the
 * zero-elevation tonal cards draw on it, and black-on-black would hide them on OLED screens (ADR
 * 0005), so only `background`, `surface`, `surfaceDim` and `surfaceContainerLowest` are emptied.
 */
internal fun ColorScheme.withPureBlack(): ColorScheme =
  copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
  )
