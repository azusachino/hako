package com.azusachino.hako.trackers

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The descriptors this module exposes, read the way `:app`'s registry will read them (AC-72): the
 * expected values are literals, so a descriptor that drifts fails here rather than agreeing with a
 * copy of itself.
 */
class TrackerPluginsTest {
  /** AC-59's search gate: Bangumi and AniList search signed out, Hardcover does not. */
  @Test
  fun descriptorsStateTheirKindsAndWhetherSearchNeedsAuth() {
    assertEquals(setOf(Kind.ANIME, Kind.MANGA, Kind.BOOK), TrackerPlugins.bangumi.kinds)
    assertFalse(TrackerPlugins.bangumi.searchRequiresAuth)
    assertEquals(setOf(Kind.ANIME, Kind.MANGA), TrackerPlugins.anilist.kinds)
    assertFalse(TrackerPlugins.anilist.searchRequiresAuth)
    assertEquals(setOf(Kind.BOOK), TrackerPlugins.hardcover.kinds)
    assertTrue(TrackerPlugins.hardcover.searchRequiresAuth)
  }

  /**
   * The registry lists exactly one descriptor per tracker, and every kind's descriptor set agrees
   * with `:core`'s own trackers-per-kind table — the check AC-59's concurrent fan-out leans on.
   */
  @Test
  fun theRegistryListsOneDescriptorPerTrackerAndEachKindAgreesWithCore() {
    assertEquals(
      listOf(TrackerId.BANGUMI, TrackerId.ANILIST, TrackerId.HARDCOVER),
      TrackerPlugins.all.map { it.id },
    )
    Kind.entries.forEach { kind ->
      assertEquals(
        "kinds for ${kind}",
        kind.trackers,
        TrackerPlugins.all.filter { it.supports(kind) }.map { it.id }.toSet(),
      )
    }
  }
}
