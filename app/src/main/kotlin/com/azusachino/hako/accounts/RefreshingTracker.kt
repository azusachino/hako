package com.azusachino.hako.accounts

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.CandidateFacts
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Relation
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.model.Viewer

/** A tracker sign-in whose stored token is renewed. */
interface RenewingSession {
  val grant: RotatingGrant
}

/**
 * AC-39 and AC-83: the one seam every Bangumi and Hardcover call goes through. `:core`'s [Tracker]
 * takes the token as an argument, so the renewal cannot live inside a client without reaching into
 * `:trackers`; instead `di/DataProviders` hands every caller this wrapper.
 */
class RefreshingTracker(private val client: Tracker, private val session: RenewingSession) :
  Tracker {
  override val id: TrackerId
    get() = client.id

  /**
   * Validates a candidate token during sign-in directly against [client], without refreshing or
   * substituting an already stored token.
   */
  suspend fun validateViewer(token: String): TrackerResult<Viewer> = client.viewer(token)

  override suspend fun viewer(token: String): TrackerResult<Viewer> =
    session.grant.withToken(token, client::viewer)

  override suspend fun search(
    token: String,
    kind: Kind,
    query: String,
  ): TrackerResult<List<Candidate>> =
    session.grant.withToken(token) { client.search(it, kind, query) }

  override suspend fun facts(token: String, remoteId: String): TrackerResult<CandidateFacts> =
    session.grant.withToken(token) { client.facts(it, remoteId) }

  override suspend fun related(token: String, remoteId: String): TrackerResult<List<Relation>> =
    session.grant.withToken(token) { client.related(it, remoteId) }

  override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> =
    session.grant.withToken(token) { client.read(it, remoteId) }

  override suspend fun write(
    token: String,
    remoteId: String,
    kind: Kind,
    status: Status?,
    progress: Int?,
  ): TrackerResult<Unit> =
    session.grant.withToken(token) { client.write(it, remoteId, kind, status, progress) }

  override suspend fun collection(token: String, kind: Kind): TrackerResult<List<RemoteEntry>> =
    session.grant.withToken(token) { client.collection(it, kind) }
}
