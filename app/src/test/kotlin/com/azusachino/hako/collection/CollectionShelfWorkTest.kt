package com.azusachino.hako.collection

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.PeriodFilter
import com.azusachino.hako.core.model.ReleaseDate
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.Library
import com.azusachino.hako.settings.CollectionTab
import com.azusachino.hako.settings.SortOrder
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AC-96: a keystroke with a period set reads the library in linear passes and a cover lookup is
 * indexed once per library — counted through the list itself, never wall time.
 */
class CollectionShelfWorkTest {
  private class CountingList<T>(private val items: List<T>) : AbstractList<T>() {
    var reads: Int = 0

    override val size: Int
      get() = items.size

    override fun get(index: Int): T {
      reads++
      return items[index]
    }
  }

  private class Fixture(
    val library: Library,
    val counting: CountingList<Item>,
    val dates: Map<String, ReleaseDate?>,
  )

  private fun fixture(count: Int): Fixture {
    val items =
      (0 until count).map { index ->
        val id = "w$index"
        val date = if (index % 7 == 0) ReleaseDate(2025, 3) else ReleaseDate(2026, 1 + index % 12)
        val status = if (index % 5 == 0) Status.COMPLETED else Status.CURRENT
        Item(
          id = id,
          kind = Kind.ANIME,
          status = status,
          progress = index % 10,
          statusChangedAt = NOW,
          updatedAt = NOW.minusSeconds(index.toLong()),
          links =
            listOf(
              Link(
                tracker = TrackerId.BANGUMI,
                remoteId = "remote-$id",
                confirmed =
                  RemoteEntry(
                    remoteId = "remote-$id",
                    status = status,
                    progress = index % 10,
                    updatedAt = NOW,
                    title = "Work $index",
                    coverUrl = "https://example.test/$id.jpg",
                    releaseDate = date,
                  ),
              ),
            ),
        )
      }
    val counting = CountingList(items)
    val library =
      Library(
        items = counting,
        titles = items.associate { it.id to "Work ${it.id.removePrefix("w")}" },
      )
    return Fixture(library, counting, items.associate { it.id to ReleaseDate.of(it.links) })
  }

  @Test
  fun typingWithAPeriodReadsTheLibraryLinearlyNotWithItsSquare() {
    fun readsPerKeystroke(count: Int): Int {
      val fixture = fixture(count)
      val warm =
        fixture.library.shelfView(
          tab = CollectionTab.ALL,
          kind = null,
          query = "Wor",
          order = SortOrder.TITLE,
          showCompleted = false,
          period = PeriodFilter.Year(2026),
          dates = fixture.dates,
        )
      assertTrue(warm.entries.isNotEmpty())
      fixture.counting.reads = 0
      val typed =
        fixture.library.shelfView(
          tab = CollectionTab.ALL,
          kind = null,
          query = "Work",
          order = SortOrder.TITLE,
          showCompleted = false,
          period = PeriodFilter.Year(2026),
          dates = fixture.dates,
        )
      assertTrue(typed.entries.isNotEmpty())
      return fixture.counting.reads
    }

    val small = readsPerKeystroke(200)
    val large = readsPerKeystroke(400)
    assertTrue(
      "expected linear reads, got 200=$small and 400=$large",
      large < small * 3,
    )
  }

  @Test
  fun itemAndCoverLookupsScanTheLibraryOnceNotOncePerEntry() {
    val fixture = fixture(400)
    val ids = fixture.library.items.map { it.id }
    fixture.counting.reads = 0
    for (id in ids) {
      assertEquals("Work ${id.removePrefix("w")}", fixture.library.title(id))
      assertEquals("https://example.test/$id.jpg", fixture.library.cover(id))
      assertEquals(id, fixture.library.item(id)?.id)
    }
    assertTrue(
      "expected one index build, got ${fixture.counting.reads} reads",
      fixture.counting.reads <= 400,
    )
  }

  private companion object {
    val NOW: Instant = Instant.parse("2026-01-15T12:00:00Z")
  }
}
