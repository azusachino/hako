package com.azusachino.hako.core.model

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-95: partial release dates, the work's derived date and its season. */
class ReleaseDateTest {
  @Test
  fun parseKeepsOnlyThePartsTheTextHasAndDropsUnreadableOnes() {
    assertEquals(ReleaseDate(2020, 4, 2), ReleaseDate.parse("2020-04-02"))
    assertEquals(ReleaseDate(2020, 4), ReleaseDate.parse("2020-04"))
    assertEquals(ReleaseDate(2020), ReleaseDate.parse("2020"))
    assertEquals("2020", ReleaseDate(2020).text)
    assertEquals("2020-04", ReleaseDate(2020, 4).text)
    assertEquals("2020-04-02", ReleaseDate(2020, 4, 2).text)
    // An unreadable or empty date is absent, never padded and never a failure.
    assertNull(ReleaseDate.parse(""))
    assertNull(ReleaseDate.parse("   "))
    assertNull(ReleaseDate.parse("not-a-date"))
    assertNull(ReleaseDate.parse("0000-01-01"))
    // An impossible month or day degrades to the parts it really has.
    assertEquals(ReleaseDate(2020), ReleaseDate.parse("2020-13-01"))
    assertEquals(ReleaseDate(2020, 2), ReleaseDate.parse("2020-02-30"))
    // An ISO date-time carries its date part.
    assertEquals(ReleaseDate(2020, 4, 2), ReleaseDate.parse("2020-04-02T10:00:00Z"))
    // AniList's nullable parts: never padded.
    assertEquals(ReleaseDate(2021, 7), ReleaseDate.of(2021, 7, null))
    assertEquals(ReleaseDate(2019), ReleaseDate.of(2019, null, null))
    assertNull(ReleaseDate.of(null, 4, 2))
  }

  @Test
  fun theMostExactDateWinsAndTiesGoBangumiThenAniListThenHardcover() {
    fun link(tracker: TrackerId, date: ReleaseDate?): Link =
      Link(
        tracker = tracker,
        remoteId = "1",
        confirmed =
          RemoteEntry(
            remoteId = "1",
            status = Status.CURRENT,
            progress = 0,
            updatedAt = Instant.EPOCH,
            releaseDate = date,
          ),
      )

    assertEquals(
      ReleaseDate(2020, 4, 2),
      ReleaseDate.of(
        listOf(
          link(TrackerId.BANGUMI, ReleaseDate(2020)),
          link(TrackerId.ANILIST, ReleaseDate(2020, 4, 2)),
        ),
      ),
    )
    // Equally exact dates break the tie Bangumi first, then AniList, then Hardcover.
    assertEquals(
      ReleaseDate(2020, 1),
      ReleaseDate.of(
        listOf(
          link(TrackerId.HARDCOVER, ReleaseDate(2021, 1)),
          link(TrackerId.BANGUMI, ReleaseDate(2020, 1)),
        ),
      ),
    )
    // A more exact date wins over a less exact one whatever tracker it came from.
    assertEquals(
      ReleaseDate(2021, 1, 2),
      ReleaseDate.of(
        listOf(
          link(TrackerId.BANGUMI, ReleaseDate(2020)),
          link(TrackerId.HARDCOVER, ReleaseDate(2021, 1, 2)),
        ),
      ),
    )
    assertEquals(
      ReleaseDate(2020, 4, 2),
      ReleaseDate.of(
        listOf(
          link(TrackerId.HARDCOVER, ReleaseDate(2020, 4, 2)),
          link(TrackerId.ANILIST, ReleaseDate(2020, 4, 2)),
        ),
      ),
    )
    assertNull(ReleaseDate.of(listOf(link(TrackerId.BANGUMI, null))))
    assertNull(ReleaseDate.of(emptyList()))
  }

  @Test
  fun aDateWithAMonthHasASeasonAndABareYearHasNone() {
    assertEquals(Season.WINTER, ReleaseDate(2026, 1).season())
    assertEquals(Season.WINTER, ReleaseDate(2026, 3, 31).season())
    assertEquals(Season.SPRING, ReleaseDate(2026, 4).season())
    assertEquals(Season.SUMMER, ReleaseDate(2026, 7).season())
    assertEquals(Season.FALL, ReleaseDate(2026, 10).season())
    assertEquals(Season.FALL, ReleaseDate(2026, 12, 1).season())
    assertNull(ReleaseDate(2026).season())
  }

  @Test
  fun aPeriodMatchesAYearHoweverPartialASeasonOnlyWithAMonthAndNoDateOnlyWithoutOne() {
    val yearOnly = ReleaseDate(2026)
    assertTrue(PeriodFilter.Year(2026).matches(yearOnly))
    assertTrue(PeriodFilter.Year(2026).matches(ReleaseDate(2026, 10, 5)))
    assertFalse(PeriodFilter.Year(2026).matches(ReleaseDate(2025, 10)))
    assertFalse(PeriodFilter.Year(2026, Season.FALL).matches(yearOnly))
    assertTrue(PeriodFilter.Year(2026, Season.FALL).matches(ReleaseDate(2026, 10)))
    assertFalse(PeriodFilter.Year(2026, Season.FALL).matches(ReleaseDate(2026, 4)))
    assertTrue(PeriodFilter.NoDate.matches(null))
    assertFalse(PeriodFilter.NoDate.matches(yearOnly))
    assertEquals("2026", PeriodFilter.Year(2026).label)
    assertEquals("Fall 2026", PeriodFilter.Year(2026, Season.FALL).label)
    assertEquals("No date", PeriodFilter.NoDate.label)
  }
}
