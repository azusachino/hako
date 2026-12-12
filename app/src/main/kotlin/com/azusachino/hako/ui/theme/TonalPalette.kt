package com.azusachino.hako.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * AC-44: one Material 3 tonal palette — a hue, a chroma, and the tones from `0` (black) to `100`
 * (white) those two produce. A preset is three palettes (one per seed color) plus the neutrals its
 * surfaces use, and every role a color scheme carries is one tone of one of them, which is what
 * "generated from one seed color through Material 3 tonal palettes" means here.
 *
 * Material's own palettes are built in HCT. This one works in CIELAB, because HCT would mean the
 * `material-color-utilities` artifact and six presets do not justify a new dependency
 * (`docs/decisions/0004-settings-appearance-and-backup.md`). A tone is the palette's hue at that
 * L*, with as much of its chroma as sRGB can hold there, so a light role and its dark counterpart
 * keep the seed's color instead of drifting grey. Source:
 * <https://m3.material.io/styles/color/system/overview>.
 */
internal class TonalPalette
private constructor(
  /** The seed's hue, in degrees of the CIELAB `a`,`b` plane. */
  private val hue: Double,
  /** The most chroma a tone of this palette may ask for. */
  private val chroma: Double,
) {
  /** AC-44: tone `0` is black, tone `100` is white, and every scheme role is one of these. */
  fun tone(tone: Int): Color {
    require(tone in 0..100) { "a tonal palette's tone is 0..100, was $tone" }
    return when (tone) {
      0 -> Color.Black
      100 -> Color.White
      else -> colorAt(tone.toDouble())
    }
  }

  /**
   * The same hue at no more than [chroma]: what a scheme's surfaces are, since a neutral palette
   * keeps the seed's cast but not its strength.
   */
  fun muted(chroma: Double): TonalPalette = TonalPalette(hue, minOf(this.chroma, chroma))

  /**
   * The palette's tone at [lightness], its chroma cut by bisection until the color fits inside sRGB
   * — the same compromise Material's own ramps make at the ends of their range.
   */
  private fun colorAt(lightness: Double): Color {
    val cosHue = cos(Math.toRadians(hue))
    val sinHue = sin(Math.toRadians(hue))
    var fitting = chroma
    var tooMuch = chroma
    var tooLittle = 0.0
    var best = lab(lightness, 0.0, 0.0) ?: Color.Gray
    repeat(GAMUT_STEPS) {
      val candidate = lab(lightness, fitting * cosHue, fitting * sinHue)
      if (candidate != null) {
        best = candidate
        tooLittle = fitting
      } else {
        tooMuch = fitting
      }
      fitting = (tooLittle + tooMuch) / 2
    }
    return best
  }

  companion object {
    /** AC-44: the palette a seed color names — its own hue, and its own chroma as the ceiling. */
    fun of(seed: Color): TonalPalette {
      val seedLab = seed.toLab()
      return TonalPalette(
        hue = Math.toDegrees(atan2(seedLab.b, seedLab.a)),
        chroma = hypot(seedLab.a, seedLab.b),
      )
    }

    /** 20 halvings put the residual below one 8-bit channel step of sRGB. */
    private const val GAMUT_STEPS = 20
  }
}

/** CIELAB under the D65 white the palettes assume: `l` is L* (`0` black, `100` white). */
private data class Lab(val l: Double, val a: Double, val b: Double)

private const val WHITE_X = 0.95047
private const val WHITE_Y = 1.0
private const val WHITE_Z = 1.08883

/**
 * The CIE constants `216/24389` and `24389/27`, which switch between the cube and the linear leg.
 */
private const val EPSILON = 216.0 / 24389.0
private const val KAPPA = 24389.0 / 27.0

/** A channel this far outside `0..1` is rounding, not a color sRGB cannot show. */
private const val GAMUT_TOLERANCE = 1e-4

private fun f(t: Double): Double = if (t > EPSILON) cbrt(t) else (KAPPA * t + 16) / 116

private fun inverseF(t: Double): Double {
  val cube = t * t * t
  return if (cube > EPSILON) cube else (116 * t - 16) / KAPPA
}

private fun srgbToLinear(channel: Double): Double =
  if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)

private fun linearToSrgb(channel: Double): Double =
  if (channel <= 0.0031308) 12.92 * channel else 1.055 * channel.pow(1.0 / 2.4) - 0.055

/** The color's CIELAB position, from its sRGB channels. */
private fun Color.toLab(): Lab {
  val r = srgbToLinear(red.toDouble())
  val g = srgbToLinear(green.toDouble())
  val b = srgbToLinear(blue.toDouble())
  val x = 0.4124564 * r + 0.3575761 * g + 0.1804375 * b
  val y = 0.2126729 * r + 0.7151522 * g + 0.0721750 * b
  val z = 0.0193339 * r + 0.1191920 * g + 0.9503041 * b
  val fx = f(x / WHITE_X)
  val fy = f(y / WHITE_Y)
  val fz = f(z / WHITE_Z)
  return Lab(l = 116 * fy - 16, a = 500 * (fx - fy), b = 200 * (fy - fz))
}

/** The sRGB color at a CIELAB position, or `null` when it falls outside what sRGB can show. */
private fun lab(l: Double, a: Double, b: Double): Color? {
  val fy = (l + 16) / 116
  val x = WHITE_X * inverseF(fy + a / 500)
  val y = WHITE_Y * inverseF(fy)
  val z = WHITE_Z * inverseF(fy - b / 200)
  val channels =
    doubleArrayOf(
      linearToSrgb(3.2404542 * x - 1.5371385 * y - 0.4985314 * z),
      linearToSrgb(-0.9692660 * x + 1.8760108 * y + 0.0415560 * z),
      linearToSrgb(0.0556434 * x - 0.2040259 * y + 1.0572252 * z),
    )
  if (channels.any { it < -GAMUT_TOLERANCE || it > 1 + GAMUT_TOLERANCE }) return null
  return Color(
    red = channels[0].coerceIn(0.0, 1.0).toFloat(),
    green = channels[1].coerceIn(0.0, 1.0).toFloat(),
    blue = channels[2].coerceIn(0.0, 1.0).toFloat(),
  )
}
