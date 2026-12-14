package com.azusachino.hako.core.stats

import com.azusachino.hako.core.activity.ActivityEvent
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * AC-70's `:core` half: daily aggregation with a controllable clock — no test reads the real one.
 * A same-day downward correction nets against that day's increment, and each item-day clamps at
 * `>= 0`, so correcting an older entry never turns a day negative.
 */
class StatsAggregatorTest {

  private val day1 = LocalDate.parse("2026-12-10")
  private val day1At = Instant.parse("2026-12-10T10:00:00Z")
  private val day2 = LocalDate.parse("2026-12-11")
  private val day2At = Instant.parse("2026-12-11T10:00:00Z")
  private val later = Instant.parse("2026-12-30T10:00:00Z")

  @Test
  fun ac70_aSameDayCorrectionNetsAgainstThatDaysIncrement() {
    val events =
      listOf(
        event(day1At, delta = 1),
        event(day1At.plusSeconds(3600), source = ActivitySource.CORRECTION, delta = -1),
      )

    assertEquals(mapOf(day1 to 0), StatsAggregator.daily(events))
  }

  @Test
  fun ac70_aPartialCorrectionNetsWithinTheSameItemDay() {
    val events =
      listOf(
        event(day1At, delta = 3),
        event(day1At.plusSeconds(3600), source = ActivitySource.CORRECTION, delta = -1),
      )

    assertEquals(mapOf(day1 to 2), StatsAggregator.daily(events))
  }

  @Test
  fun ac70_aCorrectionOfAnOlderEntryClampsThatItemDayAtZero() {
    val events =
      listOf(
        event(day1At, delta = 2),
        event(day2At, delta = 1),
        // Correcting yesterday's entry cannot drag this item's day below zero.
        event(day1At.plusSeconds(7200), source = ActivitySource.CORRECTION, delta = -5),
      )

    assertEquals(mapOf(day1 to 0, day2 to 1), StatsAggregator.daily(events))
  }

  @Test
  fun ac70_differentItemsNetIndependentlyWithinTheSameDay() {
    val events =
      listOf(
        event(day1At, itemId = "a1", delta = 2),
        event(day1At, itemId = "b1", source = ActivitySource.CORRECTION, delta = -1),
      )

    // b1's item-day clamps at 0; it never drags a1's units down.
    assertEquals(mapOf(day1 to 2), StatsAggregator.daily(events))
  }

  @Test
  fun ac70_aDayWithOnlyACorrectionShowsZero() {
    val events = listOf(event(day1At, source = ActivitySource.CORRECTION, delta = -3))

    assertEquals(mapOf(day1 to 0), StatsAggregator.daily(events))
  }

  @Test
  fun ac70_thisMonthCountsTheNetUnitsLoggedInsideItsCalendarMonth() {
    val events =
      listOf(
        event(day1At, delta = 3),
        event(day2At, source = ActivitySource.CORRECTION, delta = -1),
        // Last month's units never leak into this month's number.
        event(Instant.parse("2026-11-30T10:00:00Z"), delta = 5),
        // The next month's units have not happened yet from `later`'s point of view.
        event(Instant.parse("2027-01-01T10:00:00Z"), delta = 2),
      )

    assertEquals(2, StatsAggregator.thisMonth(events, later))
  }

  private fun event(
    at: Instant,
    itemId: String = "a1",
    source: ActivitySource = ActivitySource.LOCAL,
    delta: Int,
  ): ActivityEvent =
    ActivityEvent(
      timestamp = at,
      itemId = itemId,
      itemTitles = Titles(original = "Placeholder"),
      kind = Kind.ANIME,
      source = source,
      previousStatus = Status.CURRENT,
      previousProgress = 0,
      newStatus = Status.CURRENT,
      newProgress = if (delta > 0) delta else 0,
      delta = delta,
    )
}
