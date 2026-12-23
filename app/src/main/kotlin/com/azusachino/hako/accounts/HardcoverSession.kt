package com.azusachino.hako.accounts

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.CandidateFacts
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Relation
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.model.Viewer
import com.azusachino.hako.data.TokenGrant
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.trackers.HardcoverAuth
import com.azusachino.hako.trackers.HardcoverTokens
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * AC-83: Hardcover's OAuth 2.1 public client session, serialized rotating refresh, and best-effort
 * sign-out revocation (`docs/decisions/0006-hardcover-oauth.md`).
 *
 * Invariants for Hardcover's rotating refresh tokens:
 * 1. One refresh at a time across every caller (UI, pull, drain) behind [refreshGate].
 * 2. The new refresh token reaches disk (`store.saveGrant`) before the new access token is saved
 *    and used for any API request.
 * 3. Receiving and storing the refresh response runs under [NonCancellable], so cancelling a worker
 *    mid-refresh never drops a rotated token that Hardcover already issued.
 * 4. A transient failure (offline, 5xx, 429) changes nothing, keeps using the current access token
 *    while it lasts, and retries later; a rejected refresh deletes the grant and surfaces
 *    [TrackerFailure.Unauthorized] so rule 10 signs Hardcover out while keeping owed writes.
 */
class HardcoverSession(
  private val auth: HardcoverAuth,
  private val store: TokenStore,
  clientId: String?,
  private val clock: () -> Instant = Instant::now,
) {
  private val clientId: String = clientId.orEmpty().trim()

  /** Public client: only the client id from `hako.hardcover.clientId` is required (no secret). */
  val configured: Boolean
    get() = clientId.isNotEmpty()

  private val refreshGate: Mutex = Mutex()

  fun authorizeUrl(state: String, codeChallenge: String): String? =
    if (configured) {
      auth.authorizeUrl(
        clientId = clientId,
        redirectUri = HardcoverRedirect.REDIRECT_URI,
        state = state,
        codeChallenge = codeChallenge,
      )
    } else {
      null
    }

  suspend fun exchange(code: String, codeVerifier: String): TrackerResult<HardcoverTokens> =
    if (!configured) {
      TrackerResult.Failed(TrackerFailure.Rejected("Hardcover's client is not configured"))
    } else {
      auth.exchange(clientId, code, codeVerifier, HardcoverRedirect.REDIRECT_URI)
    }

  /** Stores the refresh token and expiry once `viewer` has accepted the access token. */
  fun remember(tokens: HardcoverTokens) {
    if (tokens.refreshToken.isBlank()) return
    store.saveGrant(TrackerId.HARDCOVER, grant(tokens, previous = null))
  }

  /**
   * Best-effort RFC 7009 revocation on sign-out. Ignores failures so local sign-out always succeeds
   * even when offline. Does nothing for a pasted personal access token that has no OAuth grant.
   */
  suspend fun revoke() {
    if (!configured) return
    val grant = store.grant(TrackerId.HARDCOVER) ?: return
    auth.revoke(clientId, grant.refreshToken)
  }

  suspend fun <T> withToken(
    requested: String,
    call: suspend (String) -> TrackerResult<T>,
  ): TrackerResult<T> {
    val token = tokenFor(requested) ?: return TrackerResult.Failed(TrackerFailure.Unauthorized)
    val first = call(token)
    val unauthorized = (first as? TrackerResult.Failed)?.failure == TrackerFailure.Unauthorized
    if (!unauthorized) return first
    return when (val renewed = renew(token)) {
      is RenewOutcome.Token -> call(renewed.accessToken)
      is RenewOutcome.Failure -> TrackerResult.Failed(renewed.failure)
      RenewOutcome.None -> first
    }
  }

  private suspend fun tokenFor(requested: String): String? {
    val stored = store.token(TrackerId.HARDCOVER) ?: return requested
    if (requested != stored) return requested
    val grant = store.grant(TrackerId.HARDCOVER) ?: return stored
    if (clock().isBefore(grant.expiresAt.minus(REFRESH_MARGIN))) return stored
    return refreshGate.withLock {
      val current = store.grant(TrackerId.HARDCOVER)
      val settled = store.token(TrackerId.HARDCOVER) ?: stored
      if (current == null || current != grant) return@withLock settled
      if (clock().isBefore(current.expiresAt.minus(REFRESH_MARGIN))) return@withLock settled
      when (val renewal = refresh(current)) {
        is TrackerResult.Ok -> renewal.value
        is TrackerResult.Failed ->
          if (
            renewal.failure == TrackerFailure.Unauthorized ||
              renewal.failure is TrackerFailure.Rejected
          ) {
            null
          } else {
            stored
          }
      }
    }
  }

  private suspend fun renew(used: String): RenewOutcome = refreshGate.withLock {
    val stored = store.token(TrackerId.HARDCOVER) ?: return@withLock RenewOutcome.None
    if (stored != used) return@withLock RenewOutcome.Token(stored)
    val grant = store.grant(TrackerId.HARDCOVER) ?: return@withLock RenewOutcome.None
    when (val renewal = refresh(grant)) {
      is TrackerResult.Ok -> RenewOutcome.Token(renewal.value)
      is TrackerResult.Failed ->
        if (
          renewal.failure == TrackerFailure.Unauthorized ||
            renewal.failure is TrackerFailure.Rejected
        ) {
          RenewOutcome.None
        } else {
          RenewOutcome.Failure(renewal.failure)
        }
    }
  }

  private suspend fun refresh(grant: TokenGrant): TrackerResult<String> {
    if (!configured) return TrackerResult.Failed(TrackerFailure.Transient)
    // NonCancellable: once a rotating refresh request is sent, receiving the answer and persisting
    // the new refresh token must finish even if the caller (e.g. a WorkManager worker) cancels.
    return withContext(NonCancellable) {
      when (val answer = auth.refresh(clientId, grant.refreshToken)) {
        is TrackerResult.Ok -> {
          // Persist the rotated refresh token BEFORE saving/using the new access token.
          store.saveGrant(TrackerId.HARDCOVER, grant(answer.value, previous = grant))
          store.save(TrackerId.HARDCOVER, answer.value.accessToken)
          TrackerResult.Ok(answer.value.accessToken)
        }
        is TrackerResult.Failed -> {
          if (
            answer.failure == TrackerFailure.Unauthorized ||
              answer.failure is TrackerFailure.Rejected
          ) {
            store.deleteGrant(TrackerId.HARDCOVER)
          }
          answer
        }
      }
    }
  }

  private fun grant(tokens: HardcoverTokens, previous: TokenGrant?): TokenGrant =
    TokenGrant(
      refreshToken = tokens.refreshToken.ifBlank { previous?.refreshToken.orEmpty() },
      expiresAt =
        if (tokens.expiresIn > 0L) clock().plusSeconds(tokens.expiresIn)
        else previous?.expiresAt ?: clock(),
    )

  private sealed interface RenewOutcome {
    data class Token(val accessToken: String) : RenewOutcome

    data class Failure(val failure: TrackerFailure) : RenewOutcome

    data object None : RenewOutcome
  }

  companion object {
    /** AC-83: renew when within a day of the access token's 1-week expiry. */
    val REFRESH_MARGIN: Duration = Duration.ofDays(1)
  }
}

/** AC-83: wraps every Hardcover call through [HardcoverSession.withToken]. */
class RefreshingHardcover(
  private val client: Tracker,
  private val session: HardcoverSession,
) : Tracker {
  override val id: TrackerId
    get() = client.id

  override suspend fun viewer(token: String): TrackerResult<Viewer> =
    session.withToken(token, client::viewer)

  override suspend fun search(
    token: String,
    kind: Kind,
    query: String,
  ): TrackerResult<List<Candidate>> = session.withToken(token) { client.search(it, kind, query) }

  override suspend fun facts(token: String, remoteId: String): TrackerResult<CandidateFacts> =
    session.withToken(token) { client.facts(it, remoteId) }

  override suspend fun related(token: String, remoteId: String): TrackerResult<List<Relation>> =
    session.withToken(token) { client.related(it, remoteId) }

  override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> =
    session.withToken(token) { client.read(it, remoteId) }

  override suspend fun write(
    token: String,
    remoteId: String,
    kind: Kind,
    status: Status?,
    progress: Int?,
  ): TrackerResult<Unit> =
    session.withToken(token) { client.write(it, remoteId, kind, status, progress) }

  override suspend fun collection(token: String, kind: Kind): TrackerResult<List<RemoteEntry>> =
    session.withToken(token) { client.collection(it, kind) }
}
