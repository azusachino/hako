package com.azusachino.hako.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AC-44: the tonal palette one preset's scheme is built from. A tone is a lightness on the seed's
 * own hue, tone `0` is black and tone `100` is white, and the tones rise in lightness, which is
 * what lets a light role and its dark counterpart be the same ramp read twice.
 */
class TonalPaletteTest {
  private val brown = TonalPalette.of(Color(0xFF7C3A28))

  /** AC-44: the two ends of every ramp, which the schemes' surface and on-color roles use. */
  @Test
  fun theEndsOfARampAreBlackAndWhite() {
    assertEquals(Color.Black, brown.tone(0))
    assertEquals(Color.White, brown.tone(100))
  }

  /** AC-44: a higher tone is lighter, so the roles a scheme orders stay ordered. */
  @Test
  fun higherTonesAreLighter() {
    val tones = listOf(10, 30, 50, 70, 90).map { brown.tone(it) }

    tones.zipWithNext().forEach { (lower, higher) ->
      assertTrue(
        "tone ${higher.luminance()} should be lighter than ${lower.luminance()}",
        higher.luminance() > lower.luminance(),
      )
    }
  }

  /** AC-44: mid-tones keep the seed's hue, which is what makes six presets six colors. */
  @Test
  fun amidToneKeepsTheSeedsHue() {
    val mid = brown.tone(50)

    assertTrue("a brown mid-tone stays warm: red over blue", mid.red > mid.blue)
    assertTrue("and it is not the neutral grey", mid.blue < 0.5f)
  }

  /**
   * AC-44: a muted palette keeps the hue at a neutral's strength, which the surfaces are built on.
   */
  @Test
  fun mutingKeepsTheHueAndDropsTheChroma() {
    val muted = brown.muted(4.0)

    assertTrue("a neutral still carries the seed's cast", muted.tone(50).red > muted.tone(50).blue)
    assertTrue("but it is close to grey", muted.tone(50).red - muted.tone(50).blue < 0.2f)
  }
}
