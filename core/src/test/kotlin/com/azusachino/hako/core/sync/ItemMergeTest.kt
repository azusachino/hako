package com.azusachino.hako.core.sync

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.ReleaseDate
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rule 15: which items are offered as one work, what a merge may do, and what a split undoes. */
class ItemMergeTest {
  @Test
  fun rule15_namesThatDifferOnlyInTypographyAreOffered() {
    val found = find(bangumi("追放、された（１）"), aniList("追放された(1)"))

    assertEquals(listOf("b" to "a"), found.map { it.keepId to it.dropId })
    assertNull(found.single().caution)
  }

  @Test
  fun rule15_aSequelMarkOrAnotherLengthAsksForALook() {
    assertEquals(
      Duplicate.Caution.MARKS,
      find(bangumi("けいおん！"), aniList("けいおん!!")).single().caution,
    )
    assertEquals(
      Duplicate.Caution.TOTALS,
      find(bangumi("STEINS;GATE", total = 25), aniList("Steins;Gate", total = 24)).single().caution,
    )
  }

  @Test
  fun rule15_numeralsNamesAndKindsThatDifferAreNotOffered() {
    assertTrue(find(bangumi("Date A Live II"), aniList("Date A Live 2")).isEmpty())
    assertTrue(find(bangumi("Overlord IV"), aniList("Overlord")).isEmpty())
    assertTrue(find(bangumi("Frieren"), aniList("Frieren").copy(kind = Kind.MANGA)).isEmpty())
    assertTrue(find(bangumi("!!"), aniList("??")).isEmpty())
  }

  @Test
  fun rule15_aNameThreeItemsShareIsNobodysPair() {
    assertTrue(
      find(bangumi("Adachi"), aniList("Adachi"), aniList("Adachi!", id = "a2")).isEmpty(),
    )
  }

  @Test
  fun rule15_aPairThatWouldWriteToATrackerIsNotOffered() {
    val one = bangumi("Frieren")
    val other = aniList("Frieren")
    assertNotNull(ItemMerge.merged(one, other, NOW))
    listOf(
        aniList("Frieren", progress = 4),
        aniList("Frieren", status = Status.COMPLETED),
        // The item agrees but its tracker does not, so the next pull would write.
        aniList("Frieren").copy(progress = 3, links = aniList("Frieren", progress = 1).links),
        other.copy(links = other.links.map { it.copy(owed = OwedWrite(progress = 3)) }),
        other.copy(links = other.links.map { it.copy(missing = true) }),
        other.copy(links = other.links.map { it.copy(confirmed = null) }),
      )
      .forEach { assertNull(it.toString(), ItemMerge.merged(one, it, NOW)) }
  }

  @Test
  fun rule15_aMergeKeepsBothLinksAndTheNextPullOwesNothing() {
    val whole = ItemMerge.merged(bangumi("Frieren", total = null), aniList("Frieren"), NOW)!!
    val state = SyncState(listOf(whole))

    assertEquals(
      setOf(TrackerId.BANGUMI, TrackerId.ANILIST),
      whole.links.map { it.tracker }.toSet(),
    )
    assertEquals("the length only one side knew", 12, whole.total)
    val readings = whole.links.map { PullReading(whole.id, it.tracker, it.confirmed) }
    assertEquals(state, SyncEngine.mergePull(state, readings, NOW.plusSeconds(60)))
  }

  /** AC-95: a merge and its undo keep each link's confirmed release date. */
  @Test
  fun rule15_aMergeAndItsSplitKeepEachLinksReleaseDate() {
    val kept = dated(bangumi("Frieren"), ReleaseDate(2020, 1, 1))
    val dropped = dated(aniList("Frieren"), ReleaseDate(2020, 4))

    val whole = ItemMerge.merged(kept, dropped, NOW)!!
    assertEquals(
      mapOf(
        TrackerId.BANGUMI to ReleaseDate(2020, 1, 1),
        TrackerId.ANILIST to ReleaseDate(2020, 4),
      ),
      whole.links.associate { it.tracker to it.confirmed!!.releaseDate },
    )
    val (stays, returns) = ItemMerge.split(whole, kept, dropped)
    assertEquals(ReleaseDate(2020, 1, 1), stays.links.single().confirmed!!.releaseDate)
    assertEquals(ReleaseDate(2020, 4), returns.links.single().confirmed!!.releaseDate)
    // AC-95's derived work date follows the most exact link (the full one), and its season the
    // date.
    assertEquals(ReleaseDate(2020, 1, 1), ReleaseDate.of(whole.links))
    assertEquals(
      com.azusachino.hako.core.model.Season.WINTER,
      ReleaseDate.of(whole.links)?.season(),
    )
  }

  private fun dated(item: Item, date: ReleaseDate): Item =
    item.copy(
      links = item.links.map { it.copy(confirmed = it.confirmed!!.copy(releaseDate = date)) },
    )

  @Test
  fun rule15_differentWorksAreNeitherOfferedNorLinkedByRule14() {
    val one = bangumi("Frieren")
    val other = aniList("Frieren")
    val different = setOf(ItemMerge.pairOf(other, one))

    assertTrue(ItemMerge.duplicates(listOf(one, other), different, NOW).isEmpty())

    val entry = other.links.single().confirmed!!
    fun plan(pairs: Set<RemotePair>) =
      AutoMerge.plan(listOf(one), TrackerId.ANILIST, Kind.ANIME, listOf(entry), emptySet(), pairs)
    assertTrue(plan(emptySet()).single() is AutoMergeDecision.Link)
    assertTrue(plan(different).single() !is AutoMergeDecision.Link)
  }

  @Test
  fun rule15_aSplitRestoresTheOtherWorkAndTakesBackOnlyWhatReachedItsTracker() {
    val kept = bangumi("Frieren", total = null)
    val dropped = aniList("Frieren")
    val whole = ItemMerge.merged(kept, dropped, NOW)!!

    assertEquals(kept to dropped, ItemMerge.split(whole, kept, dropped))

    // Two more episodes were logged on the merged item, and AniList already has them.
    val later =
      whole.copy(
        progress = 5,
        links = whole.links.map { it.copy(confirmed = it.confirmed!!.copy(progress = 5)) },
      )
    val (stays, returns) = ItemMerge.split(later, kept, dropped)

    assertEquals(5, stays.progress)
    assertEquals(listOf(TrackerId.BANGUMI), stays.links.map { it.tracker })
    assertEquals(3, returns.progress)
    assertEquals(OwedWrite(Status.CURRENT, 3, exact = true), returns.links.single().owed)
  }

  private fun find(vararg items: Item) = ItemMerge.duplicates(items.toList(), emptySet(), NOW)

  private fun bangumi(name: String, total: Int? = 12) =
    item("b", TrackerId.BANGUMI, name, Status.CURRENT, 3, total)

  private fun aniList(
    name: String,
    id: String = "a",
    status: Status = Status.CURRENT,
    progress: Int = 3,
    total: Int? = 12,
  ) = item(id, TrackerId.ANILIST, name, status, progress, total)

  private fun item(
    id: String,
    tracker: TrackerId,
    name: String,
    status: Status,
    progress: Int,
    total: Int?,
  ): Item {
    val titles = Titles(original = name)
    val entry =
      RemoteEntry("remote-$id", status, progress, NOW, name, titles = titles, total = total)
    return Item(
      id = id,
      kind = Kind.ANIME,
      status = status,
      progress = progress,
      total = total,
      statusChangedAt = NOW,
      links = listOf(Link(tracker, entry.remoteId, confirmed = entry)),
      titles = titles,
    )
  }

  private companion object {
    val NOW: Instant = Instant.parse("2026-12-26T00:00:00Z")
  }
}
