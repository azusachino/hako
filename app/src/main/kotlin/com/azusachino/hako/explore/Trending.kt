package com.azusachino.hako.explore

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.TrackerResult

/**
 * The reads the Explore tab makes (design.md §5.1, §5.2, §5.3, §14 slices 1–4), kept a port so the
 * screen and its test never touch a client directly — the `:trackers`-only operations reach `:app`
 * through one adapter, the way `ImportSource` carries Bangumi's collection read (AC-19). The real
 * answers are `BangumiTracker.trending`, `AniListTracker.trending`, `BangumiTracker.tagged` and
 * `BangumiTracker.calendar`, bound in `di/`; the journey's debug graph answers all four from
 * memory, so `make e2e` stays on the fake network (AC-24).
 */
interface TrendingSource {
  /** One page of trending anime, in the tracker's own ranked order. */
  suspend fun trending(limit: Int, offset: Int): TrackerResult<List<Candidate>>

  /**
   * One page of AniList's trending anime (design.md §5.3, §14 slice 4), in AniList's own
   * `TRENDING_DESC` order — paged by page number, which is what AniList's `Page` takes —
   * unauthenticated like [trending]. A [season] and [seasonYear], or a [seasonYear] alone, narrow
   * the `media` arguments to that period (AC-91).
   */
  suspend fun trendingAniList(
    page: Int,
    perPage: Int,
    season: String? = null,
    seasonYear: Int? = null,
  ): TrackerResult<List<Candidate>>

  /**
   * One page of anime carrying [tag] when one is chosen, in Bangumi's wiki-rank order (design.md
   * §5.1 slice 2), narrowed by the documented `filter.air_date` range [airDateFrom] `>=` and
   * [airDateTo] `<` (AC-91); with no tag it is sent without a `tag` filter.
   */
  suspend fun tagged(
    tag: String?,
    limit: Int,
    offset: Int,
    airDateFrom: String? = null,
    airDateTo: String? = null,
  ): TrackerResult<List<Candidate>>

  /**
   * The week's calendar (design.md §5.2, §14 slice 3): the airing list per Bangumi day key (`1`
   * Monday .. `7` Sunday), one unauthenticated read of the whole week. A day absent from the
   * answer, or sent empty, has nothing airing — the Ui reads it as an empty day, so a missing key
   * needs no special case here.
   */
  suspend fun calendar(): TrackerResult<Map<Int, List<Candidate>>>
}
