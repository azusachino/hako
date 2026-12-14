package com.azusachino.hako.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-72's `:core` half: the descriptor every tracker is registered through. */
class TrackerPluginTest {

  @Test
  fun ac72_aPluginSupportsExactlyTheKindsItLists() {
    val plugin =
      TrackerPlugin(
        id = TrackerId.BANGUMI,
        displayName = "Bangumi",
        kinds = setOf(Kind.ANIME, Kind.BOOK),
      )

    assertTrue(plugin.supports(Kind.ANIME))
    assertTrue(plugin.supports(Kind.BOOK))
    assertFalse(plugin.supports(Kind.MANGA))
  }

  @Test
  fun ac72_searchRequiresAuthIsTheOnlyAuthGateSearchReads() {
    val public =
      TrackerPlugin(
        id = TrackerId.BANGUMI,
        displayName = "Bangumi",
        kinds = setOf(Kind.ANIME, Kind.MANGA, Kind.BOOK),
        searchRequiresAuth = false,
      )
    val gated =
      TrackerPlugin(
        id = TrackerId.HARDCOVER,
        displayName = "Hardcover",
        kinds = setOf(Kind.BOOK),
        searchRequiresAuth = true,
      )

    assertFalse(public.searchRequiresAuth)
    assertTrue(gated.searchRequiresAuth)
  }

  @Test
  fun ac72_linkUrlSubstitutesTheRemoteIdIntoTheTemplate() {
    val plugin =
      TrackerPlugin(
        id = TrackerId.ANILIST,
        displayName = "AniList",
        kinds = setOf(Kind.ANIME),
        linkUrlTemplate = "https://anilist.co/manga/{id}",
      )

    assertEquals("https://anilist.co/manga/remote-2", plugin.linkUrl("remote-2"))
  }
}
