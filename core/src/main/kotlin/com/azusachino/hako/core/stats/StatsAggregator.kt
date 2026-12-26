package com.azusachino.hako.core.stats

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.ZoneId

/** One month's finished works, by kind — every kind answers, zero included. */
data class FinishedMonth(
  val month: Month,
  val total: Int,
  val byKind: Map<Kind, Int>,
)

/** One year's finished works, by kind — every kind answers, zero included. */
data class FinishedYear(
  val year: Int,
  val total: Int,
  val byKind: Map<Kind, Int>,
)

/**
 * AC-93's finished-works summary, computed on the device's zone and the caller's clock: the hero's
 * this-year, this-month and all-time counts, the year rows newest first, and twelve monthly rows
 * for every year between the first year with a finished work and the current one.
 */
data class FinishedStats(
  val thisYear: Int,
  val thisMonth: Int,
  val allTime: Int,
  val currentYear: Int,
  /** The first year with a finished work, or `null` when nothing is finished. */
  val firstYear: Int?,
  /** One row per year from [currentYear] down to [firstYear], newest first; empty when none. */
  val years: List<FinishedYear>,
  /** Twelve month rows for every year from [firstYear] to [currentYear] — future months empty. */
  val months: Map<Int, List<FinishedMonth>>,
  /** The local date the summary was computed on; hand-built screenshot states use the default. */
  val today: LocalDate = LocalDate.of(currentYear, 1, 1),
)

/**
 * AC-93's `:core` math, pure over the library, a time zone and `now`: a `COMPLETED` item's finish
 * date is the earlier of `statusChangedAt` and `updatedAt` — an import stamps the first with the
 * import's time and the second with the tracker's, and the work is finished when its tracker last
 * changed it, never on the later import stamp. Months and years follow the passed zone.
 */
object StatsAggregator {
  /** AC-93: a work's finish instant — the earlier of `statusChangedAt` and `updatedAt`. */
  fun finishedAt(item: Item): Instant = minOf(item.statusChangedAt, item.updatedAt)

  /** AC-93: a finished work's calendar date in [zone], or `null` while it is not `COMPLETED`. */
  fun finishedDate(item: Item, zone: ZoneId): LocalDate? =
    if (item.status == Status.COMPLETED) finishedAt(item).atZone(zone).toLocalDate() else null

  /** AC-93: the whole finished-works summary, with no clock or zone read beyond the arguments. */
  fun finished(items: List<Item>, zone: ZoneId, now: Instant): FinishedStats {
    val today = now.atZone(zone).toLocalDate()
    val currentYear = today.year
    val dated = items.mapNotNull { item ->
      finishedDate(item, zone)?.let { raw ->
        // A finish dated after today counts on today: no future month or year can appear.
        val date = if (raw.isAfter(today)) today else raw
        Triple(date, item.kind, item.id)
      }
    }
    val firstYear = dated.minOfOrNull { it.first.year }

    val years =
      if (firstYear == null) {
        emptyList()
      } else {
        (currentYear downTo firstYear).map { year ->
          val inYear = dated.filter { it.first.year == year }
          FinishedYear(
            year = year,
            total = inYear.size,
            byKind = Kind.entries.associateWith { kind -> inYear.count { it.second == kind } },
          )
        }
      }

    val months =
      if (firstYear == null) {
        emptyMap()
      } else {
        (firstYear..currentYear).associateWith { year ->
          val inYear = dated.filter { it.first.year == year }
          Month.entries.map { month ->
            val inMonth = inYear.filter { it.first.month == month }
            FinishedMonth(
              month = month,
              total = inMonth.size,
              byKind = Kind.entries.associateWith { kind -> inMonth.count { it.second == kind } },
            )
          }
        }
      }

    return FinishedStats(
      thisYear = dated.count { it.first.year == currentYear },
      thisMonth = dated.count { it.first.year == currentYear && it.first.month == today.month },
      allTime = dated.size,
      currentYear = currentYear,
      firstYear = firstYear,
      years = years,
      months = months,
      today = today,
    )
  }
}
