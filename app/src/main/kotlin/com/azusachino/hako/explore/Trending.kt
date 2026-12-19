package com.azusachino.hako.explore

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.TrackerResult

/**
 * The trending read the Explore tab makes (design.md §5.1), kept a port so the screen and its test
 * never touch a client directly — the `:trackers`-only operations reach `:app` through one adapter,
 * the way `ImportSource` carries Bangumi's collection read (AC-19). The real answer is
 * `BangumiTracker.trending`, bound in `di/`; the journey's debug graph answers the port from
 * memory, so `make e2e` stays on the fake network (AC-24).
 */
fun interface TrendingSource {
  /** One page of trending anime, in the tracker's own ranked order. */
  suspend fun trending(limit: Int, offset: Int): TrackerResult<List<Candidate>>
}
