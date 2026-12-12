package com.azusachino.hako.data

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * AC-29: the Library is a cover grid, so the read model answers one cover and one set of names per
 * item, read off its links in the trackers' own order.
 */
class LibraryCoverTest {
  /** AC-29: Bangumi's cover wins over AniList's wherever the links were confirmed in that order. */
  @Test
  fun theCoverFollowsTheTrackerOrder() {
    val library =
      libraryOf(
        Link(TrackerId.ANILIST, "2001", confirmed = entry(TrackerId.ANILIST)),
        Link(TrackerId.BANGUMI, "1001", confirmed = entry(TrackerId.BANGUMI)),
      )

    assertEquals("https://example.test/bangumi.jpg", library.cover(ITEM))
  }

  /** AC-29: a tracker with no cover steps aside; the next one in order answers. */
  @Test
  fun aTrackerWithoutACoverFallsThroughToTheNextOne() {
    val library =
      libraryOf(
        Link(TrackerId.BANGUMI, "1001", confirmed = entry(TrackerId.BANGUMI).copy(coverUrl = null)),
        Link(TrackerId.ANILIST, "2001", confirmed = entry(TrackerId.ANILIST)),
      )

    assertEquals("https://example.test/anilist.jpg", library.cover(ITEM))
  }

  /** AC-29: an item with no links has nothing to show, so the grid draws its placeholder. */
  @Test
  fun anItemWithoutLinksHasNoCover() {
    val library = Library(items = listOf(item(links = emptyList())))

    assertNull(library.cover(ITEM))
    assertEquals(Titles(), library.titles(ITEM))
    // An id the read model does not hold answers the same way, never an exception.
    assertNull(library.cover("missing"))
    assertEquals(Titles(), library.titles("missing"))
  }

  /**
   * AC-26: the names merge field by field, so each field comes from the first tracker that has it.
   */
  @Test
  fun theTitlesMergeFieldByFieldInTrackerOrder() {
    val library =
      libraryOf(
        Link(
          TrackerId.BANGUMI,
          "1001",
          confirmed =
            entry(TrackerId.BANGUMI)
              .copy(titles = Titles(original = "葬送のフリーレン", localized = "葬送的芙莉莲")),
        ),
        Link(
          TrackerId.ANILIST,
          "2001",
          confirmed =
            entry(TrackerId.ANILIST)
              .copy(
                titles =
                  Titles(
                    original = "Sousou no Frieren",
                    romaji = "Sousou no Frieren",
                    english = "Frieren: Beyond Journey's End",
                  ),
              ),
        ),
      )

    assertEquals(
      Titles(
        original = "葬送のフリーレン",
        localized = "葬送的芙莉莲",
        romaji = "Sousou no Frieren",
        english = "Frieren: Beyond Journey's End",
      ),
      library.titles(ITEM),
    )
  }

  private fun libraryOf(vararg links: Link): Library = Library(items = listOf(item(links.toList())))

  private fun item(links: List<Link>): Item =
    Item(
      id = ITEM,
      kind = Kind.ANIME,
      status = Status.CURRENT,
      progress = 1,
      total = 12,
      statusChangedAt = NOW,
      links = links,
    )

  private fun entry(tracker: TrackerId): RemoteEntry =
    RemoteEntry(
      remoteId = "remote-$tracker",
      status = Status.CURRENT,
      progress = 1,
      updatedAt = NOW,
      coverUrl = "https://example.test/${tracker.name.lowercase()}.jpg",
    )

  private companion object {
    const val ITEM = "a1"
  }
}
