package com.azusachino.hako.core.model

import java.time.YearMonth
import kotlinx.serialization.Serializable

/**
 * AC-95: a work's release date as a tracker carries it, possibly partial — a year, a year and a
 * month, or a full date. Display data on the same terms as [RemoteEntry.coverUrl]: no sync, match
 * or merge rule reads it. A partial date is never padded with an invented month or day.
 */
@Serializable
data class ReleaseDate(val year: Int, val month: Int? = null, val day: Int? = null) {
  /** How exact the date is: a full date beats a month, which beats a bare year. */
  val exactness: Int
    get() = if (day != null) 3 else if (month != null) 2 else 1

  /**
   * AC-95: January to March is Winter, then Spring, Summer and Fall, in the date's own year. A date
   * with no month has no season.
   */
  fun season(): Season? = month?.let {
    when (it) {
      in 1..3 -> Season.WINTER
      in 4..6 -> Season.SPRING
      in 7..9 -> Season.SUMMER
      else -> Season.FALL
    }
  }

  /** ISO text, only the parts the date has (`2020`, `2020-04`, `2020-04-01`). */
  val text: String
    get() = buildString {
      append(year.toString().padStart(4, '0'))
      month?.let {
        append('-')
        append(it.toString().padStart(2, '0'))
        day?.let { d ->
          append('-')
          append(d.toString().padStart(2, '0'))
        }
      }
    }

  companion object {
    /**
     * Reads `YYYY`, `YYYY-MM` or `YYYY-MM-DD` (an ISO date-time's date part included). Anything
     * empty or unreadable is absent, never a failure. A month or day out of range is dropped, so a
     * partial date degrades to the parts it really has instead of being invented.
     */
    fun parse(text: String?): ReleaseDate? {
      val trimmed = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
      val parts = trimmed.take(10).split('-')
      if (parts.size !in 1..3) return null
      val year = parts[0].toIntOrNull()?.takeIf { it in 1..9999 } ?: return null
      if (parts.size == 1) return ReleaseDate(year)
      val month = parts[1].toIntOrNull()?.takeIf { it in 1..12 } ?: return ReleaseDate(year)
      if (parts.size == 2) return ReleaseDate(year, month)
      val day =
        parts[2].toIntOrNull()?.takeIf { it in 1..YearMonth.of(year, month).lengthOfMonth() }
      return ReleaseDate(year, month, day)
    }

    /** AniList's nullable parts: a missing or invalid part is dropped, never padded. */
    fun of(year: Int?, month: Int?, day: Int?): ReleaseDate? {
      val y = year?.takeIf { it in 1..9999 } ?: return null
      val m = month?.takeIf { it in 1..12 }
      val d = if (m != null) day?.takeIf { it in 1..YearMonth.of(y, m).lengthOfMonth() } else null
      return ReleaseDate(y, m, d)
    }

    /** AC-95: the most exact date wins; ties go Bangumi, then AniList, then Hardcover. */
    fun of(links: List<Link>): ReleaseDate? =
      links
        .mapNotNull { link ->
          link.confirmed?.releaseDate?.let { date ->
            date to -RANK.indexOf(link.tracker)
          }
        }
        .maxWithOrNull(
          compareBy<Pair<ReleaseDate, Int>> { it.first.exactness }.thenBy { it.second },
        )
        ?.first

    /** AC-95's tie order between equally exact dates. */
    private val RANK = listOf(TrackerId.BANGUMI, TrackerId.ANILIST, TrackerId.HARDCOVER)
  }
}

/** AC-95's season of a date; Explore's season type lives here so both share it. */
@Serializable
enum class Season(val label: String) {
  WINTER("Winter"),
  SPRING("Spring"),
  SUMMER("Summer"),
  FALL("Fall"),
}

/**
 * AC-91 and AC-96's chosen release period: a whole year ([Year], or one [Season] of it), or
 * [NoDate] for works that carry no release date at all. A year matches any date in it, however
 * partial; a season matches only a date with a month, so a year-only work is found under its year
 * and never under a season.
 */
@Serializable
sealed interface PeriodFilter {
  val label: String

  fun matches(date: ReleaseDate?): Boolean

  /** A whole year, or one of its seasons (`2026` or `Fall 2026`). */
  @Serializable
  data class Year(val year: Int, val season: Season? = null) : PeriodFilter {
    override val label: String
      get() = season?.let { "${it.label} $year" } ?: year.toString()

    override fun matches(date: ReleaseDate?): Boolean {
      if (date == null || date.year != year) return false
      val chosen = season ?: return true
      return date.season() == chosen
    }
  }

  /** AC-96: works with no date at all. */
  @Serializable
  data object NoDate : PeriodFilter {
    override val label: String = "No date"

    override fun matches(date: ReleaseDate?): Boolean = date == null
  }
}
