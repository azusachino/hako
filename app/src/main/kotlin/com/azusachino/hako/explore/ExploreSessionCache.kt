package com.azusachino.hako.explore

import com.azusachino.hako.search.SearchScreen
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * The session's last successful Explore reads, in memory only (owner phone review 2026-12-20, brief
 * item 2: "don't spend the limit twice"): one snapshot per trending source, tag and period —
 * Bangumi trending, each Bangumi tag, AniList trending — and the week's calendar. Switching Bangumi
 * ↔ AniList, swapping a tag or revisiting the tab restores the snapshot instead of asking the
 * tracker again, so a rate limit is not spent twice on pages already on screen; only Retry and the
 * calendar's Retry bypass it, and a process death clears it — no disk cache.
 *
 * One app-scoped instance: the presenters come and go with the tab, the session does not.
 */
@SingleIn(AppScope::class)
@Inject
class ExploreSessionCache {
  /** One source's pages as the session last left them: the cards, the cursor, the end. */
  data class Grid(
    val cards: List<SearchScreen.Row>,
    /** Bangumi pages by offset, AniList by page number. */
    val offset: Int,
    val page: Int,
    val endReached: Boolean,
  )

  /** The week's rows per Bangumi day key (`1` Monday .. `7` Sunday), as last read whole. */
  data class Calendar(val days: Map<Int, List<SearchScreen.Row>>)

  /**
   * One snapshot's key: the source, Bangumi's own tag dimension (AniList's read has none) and the
   * chosen period — so one period's cards are never shown under another.
   */
  private data class Key(
    val source: ExploreScreen.Source,
    val tag: String?,
    val period: ExploreScreen.Period?,
  )

  private val grids = mutableMapOf<Key, Grid>()
  @Volatile private var calendar: Calendar? = null

  private fun key(
    source: ExploreScreen.Source,
    tag: String?,
    period: ExploreScreen.Period?,
  ): Key =
    Key(
      source = source,
      tag = tag.takeIf { source == ExploreScreen.Source.BANGUMI },
      period = period,
    )

  fun grid(
    source: ExploreScreen.Source,
    tag: String?,
    period: ExploreScreen.Period? = null,
  ): Grid? = grids[key(source, tag, period)]

  fun putGrid(
    source: ExploreScreen.Source,
    tag: String?,
    period: ExploreScreen.Period?,
    grid: Grid,
  ) {
    grids[key(source, tag, period)] = grid
  }

  fun calendar(): Calendar? = calendar

  fun putCalendar(days: Map<Int, List<SearchScreen.Row>>) {
    calendar = Calendar(days)
  }
}
