package com.azusachino.hako.core.stats

import com.azusachino.hako.core.activity.ActivityEvent
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * AC-70's `:core` math: the Stats tab's daily bars and this-month total, computed from Rule 13's
 * `activity_log` rows on a controllable clock — an event's day is its timestamp read in UTC, and no
 * function here reads the real clock.
 *
 * The aggregation is per item per day: each item-day sums its signed deltas and clamps at `>= 0`
 * (`sumOf { it.delta }.coerceAtLeast(0)`), so a same-day downward *Correct progress* nets against
 * that day's increment, and correcting an older entry clamps that day at zero rather than going
 * negative. A day's bar is the sum of its item-days.
 */
object StatsAggregator {
  /** One number per UTC day, in day order, ready for the 14-day bar chart. */
  fun daily(events: List<ActivityEvent>): Map<LocalDate, Int> =
    events
      .groupBy { it.timestamp.atZone(ZoneOffset.UTC).toLocalDate() to it.itemId }
      .map { (_, itemDayEvents) ->
        val day = itemDayEvents.first().timestamp.atZone(ZoneOffset.UTC).toLocalDate()
        day to itemDayEvents.sumOf { it.delta }.coerceAtLeast(0)
      }
      .fold(emptyMap<LocalDate, Int>()) { acc, (day, units) ->
        acc + (day to (acc[day] ?: 0) + units)
      }
      .toSortedMap()

  /** AC-70's This-month hero number: the net units logged inside `now`'s UTC calendar month. */
  fun thisMonth(events: List<ActivityEvent>, now: Instant): Int {
    val month = now.atZone(ZoneOffset.UTC).toLocalDate().withDayOfMonth(1)
    return events
      .filter {
        it.timestamp.atZone(ZoneOffset.UTC).toLocalDate().withDayOfMonth(1) == month
      }
      .sumOf { it.delta }
  }
}
