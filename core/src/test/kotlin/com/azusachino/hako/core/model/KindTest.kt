package com.azusachino.hako.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KindTest {
  @Test
  fun animeAndMangaReachBangumiAndAniList() {
    for (kind in listOf(Kind.ANIME, Kind.MANGA)) {
      assertEquals(setOf(TrackerId.BANGUMI, TrackerId.ANILIST), kind.trackers)
      assertTrue(kind.allows(TrackerId.BANGUMI))
      assertTrue(kind.allows(TrackerId.ANILIST))
      assertFalse(kind.allows(TrackerId.HARDCOVER))
    }
  }

  @Test
  fun booksReachBangumiAndHardcover() {
    assertEquals(setOf(TrackerId.BANGUMI, TrackerId.HARDCOVER), Kind.BOOK.trackers)
    assertFalse(Kind.BOOK.allows(TrackerId.ANILIST))
  }
}
