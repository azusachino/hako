package com.azusachino.hako.core.mapping

import com.azusachino.hako.core.model.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatusMappingTest {
  @Test
  fun bangumiRoundTripsEveryLocalStatus() {
    for (status in Status.entries) {
      assertEquals(status, StatusMapping.fromBangumi(StatusMapping.toBangumi(status)))
    }
    for (type in BangumiCollectionType.entries) {
      assertEquals(type, StatusMapping.toBangumi(StatusMapping.fromBangumi(type)))
    }
  }

  @Test
  fun bangumiUsesTheDocumentedCollectionTypeIds() {
    assertEquals(1, StatusMapping.toBangumi(Status.PLANNING).id)
    assertEquals(3, StatusMapping.toBangumi(Status.CURRENT).id)
    assertEquals(2, StatusMapping.toBangumi(Status.COMPLETED).id)
    assertEquals(4, StatusMapping.toBangumi(Status.PAUSED).id)
    assertEquals(5, StatusMapping.toBangumi(Status.DROPPED).id)
  }

  @Test
  fun anilistRoundTripsEveryLocalStatus() {
    for (status in Status.entries) {
      assertEquals(status, StatusMapping.fromAniList(StatusMapping.toAniList(status)))
    }
  }

  @Test
  fun anilistRepeatingReadsAsCurrent() {
    assertEquals(Status.CURRENT, StatusMapping.fromAniList(AniListStatus.REPEATING))
    assertEquals(AniListStatus.CURRENT, StatusMapping.toAniList(Status.CURRENT))
  }

  @Test
  fun hardcoverRoundTripsEveryLocalStatus() {
    for (status in Status.entries) {
      assertEquals(status, StatusMapping.fromHardcover(StatusMapping.toHardcover(status)))
    }
    for (status in HardcoverStatus.entries) {
      assertEquals(status, StatusMapping.toHardcover(StatusMapping.fromHardcover(status)))
    }
  }

  /** The ids its User Books page lists, which is what travels on the wire as `status_id`. */
  @Test
  fun hardcoverUsesTheDocumentedStatusIds() {
    assertEquals(1, StatusMapping.toHardcover(Status.PLANNING).id)
    assertEquals(2, StatusMapping.toHardcover(Status.CURRENT).id)
    assertEquals(3, StatusMapping.toHardcover(Status.COMPLETED).id)
    assertEquals(4, StatusMapping.toHardcover(Status.PAUSED).id)
    assertEquals(5, StatusMapping.toHardcover(Status.DROPPED).id)
  }

  /**
   * 6 is Ignored, which the app does not track, so it maps to no status and never to a wrong one.
   */
  @Test
  fun hardcoverReadsAnIdBackAndLeavesIgnoredOut() {
    for (status in HardcoverStatus.entries) {
      assertEquals(status, HardcoverStatus.byId(status.id))
    }
    assertNull(HardcoverStatus.byId(6))
    assertNull(HardcoverStatus.byId(0))
  }
}
