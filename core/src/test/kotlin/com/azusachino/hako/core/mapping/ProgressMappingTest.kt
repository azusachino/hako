package com.azusachino.hako.core.mapping

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProgressMappingTest {
  @Test
  fun animeAddsAndRemovesTheLinksOffset() {
    assertEquals(5, ProgressMapping.toRemote(TrackerId.ANILIST, Kind.ANIME, 3, offset = 2))
    assertEquals(3, ProgressMapping.toLocal(TrackerId.ANILIST, Kind.ANIME, 5, offset = 2))
  }

  @Test
  fun animeOffsetBelowZeroClampsToZero() {
    assertEquals(0, ProgressMapping.toLocal(TrackerId.BANGUMI, Kind.ANIME, 1, offset = 2))
  }

  @Test
  fun mangaChaptersAreOneToOne() {
    assertEquals(40, ProgressMapping.toRemote(TrackerId.BANGUMI, Kind.MANGA, 40))
    assertEquals(40, ProgressMapping.toLocal(TrackerId.ANILIST, Kind.MANGA, 40))
  }

  @Test
  fun bookPagesGoToHardcoverAndNothingToBangumi() {
    assertEquals(120, ProgressMapping.toRemote(TrackerId.HARDCOVER, Kind.BOOK, 120))
    assertNull(ProgressMapping.toRemote(TrackerId.BANGUMI, Kind.BOOK, 120))
  }
}
