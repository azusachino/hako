package com.azusachino.hako.core.stats

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * AC-93's `:core` half: a completed work's finish date is the earlier of `statusChangedAt` and
 * `updatedAt`, months and years follow the passed zone, and every function is pure over its
 * arguments — no clock or default zone is read here.
 */
class StatsAggregatorTest {
  private val now = Instant.parse("2026-12-20T12:00:00Z")

  @Test
  fun aCompletedWorksFinishIsTheEarlierOfItsTwoDatesInBothOrders() {
    val statusEarlier =
      completed("a1", statusChangedAt = day(2026, 3, 1), updatedAt = day(2026, 3, 9))
    val updatedEarlier =
      completed("a2", statusChangedAt = day(2026, 4, 9), updatedAt = day(2026, 4, 1))

    assertEquals(
      LocalDate.of(2026, 3, 1),
      StatsAggregator.finishedDate(statusEarlier, ZoneOffset.UTC),
    )
    assertEquals(
      LocalDate.of(2026, 4, 1),
      StatsAggregator.finishedDate(updatedEarlier, ZoneOffset.UTC),
    )
    assertEquals(day(2026, 3, 1), StatsAggregator.finishedAt(statusEarlier))
    assertEquals(day(2026, 4, 1), StatsAggregator.finishedAt(updatedEarlier))
  }

  @Test
  fun anItemThatIsNotCompletedIsNotCounted() {
    val current = completed("c1", day(2026, 3, 1), day(2026, 3, 1)).copy(status = Status.CURRENT)
    val stats = StatsAggregator.finished(listOf(current), ZoneOffset.UTC, now)

    assertEquals(0, stats.allTime)
    assertEquals(0, stats.thisYear)
    assertEquals(0, stats.thisMonth)
    assertNull(stats.firstYear)
    assertEquals(emptyList<FinishedYear>(), stats.years)
    assertEquals(emptyMap<Int, List<FinishedMonth>>(), stats.months)
    assertNull(StatsAggregator.finishedDate(current, ZoneOffset.UTC))
  }

  @Test
  fun aNewYearsEveFinishCountsInTheNewYearInAZoneAheadOfUtc() {
    // 2026-12-31 23:30 UTC is New Year's Eve in UTC and already 2027-01-01 in Tokyo.
    val instant = Instant.parse("2026-12-31T23:30:00Z")
    val item = completed("n1", instant, instant)
    val after = Instant.parse("2027-01-02T00:00:00Z")
    val utc = StatsAggregator.finished(listOf(item), ZoneOffset.UTC, after)
    val tokyo = StatsAggregator.finished(listOf(item), ZoneId.of("Asia/Tokyo"), after)

    assertEquals(2026, utc.years.last().year)
    assertEquals(1, utc.months.getValue(2026).single { it.month == Month.DECEMBER }.total)
    assertEquals(0, utc.thisYear)
    assertEquals(listOf(2027), tokyo.years.map { it.year })
    assertEquals(1, tokyo.months.getValue(2027).single { it.month == Month.JANUARY }.total)
    assertEquals(0, tokyo.months.getValue(2027).single { it.month == Month.DECEMBER }.total)
    assertEquals(1, tokyo.thisYear)
  }

  @Test
  fun manyYearsAreCountedNewestFirstWithEachKindsTotal() {
    val items =
      listOf(
        completed("a26", day(2026, 2, 1), day(2026, 2, 1)),
        completed("b26", day(2026, 5, 1), day(2026, 5, 1), Kind.BOOK),
        completed("a25", day(2025, 6, 1), day(2025, 6, 1)),
        completed("m25", day(2025, 7, 1), day(2025, 7, 1), Kind.MANGA),
        completed("m24", day(2024, 1, 1), day(2024, 1, 1), Kind.MANGA),
      )
    val stats = StatsAggregator.finished(items, ZoneOffset.UTC, now)

    assertEquals(listOf(2026, 2025, 2024), stats.years.map { it.year })
    assertEquals(listOf(2, 2, 1), stats.years.map { it.total })
    assertEquals(
      mapOf(Kind.ANIME to 1, Kind.MANGA to 0, Kind.BOOK to 1),
      stats.years[0].byKind,
    )
    assertEquals(
      mapOf(Kind.ANIME to 1, Kind.MANGA to 1, Kind.BOOK to 0),
      stats.years[1].byKind,
    )
    assertEquals(2, stats.thisYear)
    assertEquals(5, stats.allTime)
    assertEquals(2024, stats.firstYear)
  }

  @Test
  fun oneYearHasTwelveMonthsAndTheYearsTotal() {
    val items =
      listOf(
        completed("a1", day(2026, 1, 2), day(2026, 1, 2)),
        completed("b1", day(2026, 11, 3), day(2026, 11, 3), Kind.BOOK),
      )
    val stats = StatsAggregator.finished(items, ZoneOffset.UTC, now)

    assertEquals(listOf(2026), stats.years.map { it.year })
    assertEquals(2, stats.years.single().total)
    val months = stats.months.getValue(2026)
    assertEquals(12, months.size)
    assertEquals(Month.entries.toList(), months.map { it.month })
    assertEquals(1, months.first { it.month == Month.JANUARY }.byKind.getValue(Kind.ANIME))
    assertEquals(1, months.first { it.month == Month.NOVEMBER }.byKind.getValue(Kind.BOOK))
    assertEquals(2, stats.thisYear)
    assertEquals(0, stats.thisMonth)
  }

  @Test
  fun nothingFinishedLeavesEveryCountZeroAndNoYearOrMonth() {
    val stats = StatsAggregator.finished(emptyList(), ZoneOffset.UTC, now)

    assertEquals(0, stats.thisYear)
    assertEquals(0, stats.thisMonth)
    assertEquals(0, stats.allTime)
    assertEquals(2026, stats.currentYear)
    assertNull(stats.firstYear)
    assertEquals(emptyList<FinishedYear>(), stats.years)
    assertEquals(emptyMap<Int, List<FinishedMonth>>(), stats.months)
  }

  @Test
  fun aFutureMonthIsAnEmptyMonthWithZeroCountsNotMissing() {
    val items = listOf(completed("a1", day(2026, 5, 1), day(2026, 5, 1)))
    val stats =
      StatsAggregator.finished(items, ZoneOffset.UTC, Instant.parse("2026-06-15T12:00:00Z"))
    val months = stats.months.getValue(2026)

    assertEquals(12, months.size)
    val future = months.single { it.month == Month.DECEMBER }
    assertEquals(0, future.total)
    assertEquals(
      mapOf(Kind.ANIME to 0, Kind.MANGA to 0, Kind.BOOK to 0),
      future.byKind,
    )
  }

  @Test
  fun aFinishNextMonthCountsOnToday() {
    // The clock is June 15; a work whose finish date is July 10 counts on June 15 instead.
    val june = Instant.parse("2026-06-15T12:00:00Z")
    val stats =
      StatsAggregator.finished(
        listOf(completed("n1", day(2026, 7, 10), day(2026, 7, 10))),
        ZoneOffset.UTC,
        june,
      )
    val months = stats.months.getValue(2026)

    assertEquals(LocalDate.of(2026, 6, 15), stats.today)
    assertEquals(listOf(2026), stats.years.map { it.year })
    assertEquals(1, stats.years.single().total)
    assertEquals(1, months.single { it.month == Month.JUNE }.total)
    assertEquals(0, months.single { it.month == Month.JULY }.total)
    assertEquals(1, stats.thisMonth)
  }

  @Test
  fun aFinishNextYearCountsOnToday() {
    // The clock is December 15, 2026; a work whose finish date is January 10, 2027 counts today.
    val december = Instant.parse("2026-12-15T12:00:00Z")
    val stats =
      StatsAggregator.finished(
        listOf(completed("n1", day(2027, 1, 10), day(2027, 1, 10))),
        ZoneOffset.UTC,
        december,
      )

    assertEquals(LocalDate.of(2026, 12, 15), stats.today)
    assertEquals(listOf(2026), stats.years.map { it.year })
    assertEquals(1, stats.years.single().total)
    assertEquals(1, stats.months.getValue(2026).single { it.month == Month.DECEMBER }.total)
    assertEquals(0, stats.months.getValue(2026).single { it.month == Month.JANUARY }.total)
    assertEquals(1, stats.thisYear)
    assertEquals(1, stats.thisMonth)
  }

  private fun completed(
    id: String,
    statusChangedAt: Instant,
    updatedAt: Instant,
    kind: Kind = Kind.ANIME,
  ): Item =
    Item(
      id = id,
      kind = kind,
      status = Status.COMPLETED,
      statusChangedAt = statusChangedAt,
      updatedAt = updatedAt,
    )

  private fun day(year: Int, month: Int, day: Int): Instant =
    LocalDate.of(year, month, day).atStartOfDay(ZoneOffset.UTC).toInstant()
}
