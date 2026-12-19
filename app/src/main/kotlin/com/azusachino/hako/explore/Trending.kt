package com.azusachino.hako.explore

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.TrackerResult

/**
 * The reads the Explore tab's grid makes (design.md §5.1, §14 slices 1–2), kept a port so the
 * screen and its test never touch a client directly — the `:trackers`-only operations reach `:app`
 * through one adapter, the way `ImportSource` carries Bangumi's collection read (AC-19). The real
 * answers are `BangumiTracker.trending` and `BangumiTracker.tagged`, bound in `di/`; the journey's
 * debug graph answers both from memory, so `make e2e` stays on the fake network (AC-24).
 */
interface TrendingSource {
  /** One page of trending anime, in the tracker's own ranked order. */
  suspend fun trending(limit: Int, offset: Int): TrackerResult<List<Candidate>>

  /** One page of anime carrying [tag], in Bangumi's wiki-rank order (design.md §5.1 slice 2). */
  suspend fun tagged(tag: String, limit: Int, offset: Int): TrackerResult<List<Candidate>>
}
