package com.azusachino.hako.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * AC-97: the pure address function a card loads through. Bangumi's original (`large`) cover becomes
 * its own `common` (`400`) or `medium` (`800`) form by the drawn card width; every other address is
 * untouched. Sources: <https://bangumi.github.io/api/>, `Images`.
 */
class CardCoverUrlTest {
  private val bangumi = "https://lain.bgm.tv/pic/cover/l/aa/bb/1001.jpg"

  @Test
  fun bangumiCoverBecomesCommonAtCardWidthAndMediumAbove400() {
    assertEquals(
      "https://lain.bgm.tv/r/400/pic/cover/l/aa/bb/1001.jpg",
      cardCoverUrl(bangumi, 400),
    )
    assertEquals(
      "https://lain.bgm.tv/r/400/pic/cover/l/aa/bb/1001.jpg",
      cardCoverUrl(bangumi, 196),
    )
    assertEquals(
      "https://lain.bgm.tv/r/800/pic/cover/l/aa/bb/1001.jpg",
      cardCoverUrl(bangumi, 401),
    )
  }

  @Test
  fun anilistAndHardcoverAddressesAreUnchanged() {
    val anilist = "https://s4.anilist.co/file/anilistcdn/media/anime/cover/large/bx1001.jpg"
    val hardcover = "https://assets.hardcover.app/edition/12345/abcdef.jpg"
    assertEquals(anilist, cardCoverUrl(anilist, 401))
    assertEquals(hardcover, cardCoverUrl(hardcover, 401))
  }

  @Test
  fun anAlreadyResizedBangumiAddressIsUnchanged() {
    val common = "https://lain.bgm.tv/r/400/pic/cover/l/aa/bb/1001.jpg"
    val medium = "https://lain.bgm.tv/r/800/pic/cover/l/aa/bb/1001.jpg"
    assertEquals(common, cardCoverUrl(common, 401))
    assertEquals(medium, cardCoverUrl(medium, 401))
  }

  @Test
  fun nullBlankAndUnparsableAddressesAreUnchanged() {
    assertNull(cardCoverUrl(null, 401))
    assertEquals("", cardCoverUrl("", 401))
    assertEquals("   ", cardCoverUrl("   ", 401))
    assertEquals("not a url", cardCoverUrl("not a url", 401))
    assertEquals(
      "https://lain.bgm.tv/pic/user/l/000/00/00/9001.jpg",
      cardCoverUrl("https://lain.bgm.tv/pic/user/l/000/00/00/9001.jpg", 401),
    )
  }
}
