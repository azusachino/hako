package com.azusachino.hako.item

import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.trackers.SubjectDetail

/**
 * The Detail page's read-only subject read (docs/spec.md's display data), kept a port so the screen
 * and its test never touch the client directly — the `:trackers`-only operation reaches `:app` the
 * way Explore's `TrendingSource` carries its reads. The real answer is
 * `BangumiTracker.subject(remoteId)` — unauthenticated, the page asks it through the item's Bangumi
 * link — bound in `di/`; the journey's debug graph answers it from memory, so `make e2e` stays on
 * the fake network (AC-24).
 */
interface SubjectSource {
  /** One subject's display facts: summary, tags, air date, platform and rating. */
  suspend fun subject(remoteId: String): TrackerResult<SubjectDetail>
}
