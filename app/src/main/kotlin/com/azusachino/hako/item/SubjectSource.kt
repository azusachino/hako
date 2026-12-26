package com.azusachino.hako.item

import com.azusachino.hako.accounts.RenewingSession
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.trackers.BangumiTracker
import com.azusachino.hako.trackers.HardcoverTracker
import com.azusachino.hako.trackers.SubjectDetail

/**
 * The Detail page's read-only subject read (docs/spec.md's display data), kept a port so the screen
 * and its test never touch the clients directly — the `:trackers`-only operations reach `:app` the
 * way Explore's `TrendingSource` carries its reads. [TrackerSubjectSource] is the real answer; the
 * journey's debug graph answers from memory, so `make e2e` stays on the fake network (AC-24).
 */
interface SubjectSource {
  /** One subject's display facts, from the tracker whose link names it. */
  suspend fun subject(tracker: TrackerId, remoteId: String): TrackerResult<SubjectDetail>
}

/**
 * Bangumi is asked without a token. Hardcover needs the signed-in one, renewed by
 * [hardcoverSession] as every other Hardcover call is (AC-83); signed out, nothing is sent. AniList
 * has no such read.
 */
class TrackerSubjectSource(
  private val bangumi: BangumiTracker,
  private val hardcover: HardcoverTracker,
  private val hardcoverSession: RenewingSession,
  private val tokens: TokenStore,
) : SubjectSource {
  override suspend fun subject(
    tracker: TrackerId,
    remoteId: String,
  ): TrackerResult<SubjectDetail> =
    when (tracker) {
      TrackerId.BANGUMI -> bangumi.subject(remoteId)
      TrackerId.HARDCOVER ->
        tokens.token(tracker)?.let { token ->
          hardcoverSession.grant.withToken(token) { hardcover.subject(it, remoteId) }
        } ?: TrackerResult.Failed(TrackerFailure.Unauthorized)
      TrackerId.ANILIST ->
        TrackerResult.Failed(TrackerFailure.Rejected("AniList has no subject read"))
    }
}
