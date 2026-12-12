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
import com.azusachino.hako.trackers.BangumiAuth
import com.azusachino.hako.trackers.BangumiTokens
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * AC-39 in the app: Bangumi's client id and secret, its code exchange, and the refresh that keeps
 * the stored access token alive.
 *
 * The tokens live in [TokenStore] — the access token where Bangumi's token has always been, so the
 * tracker and the sync driver read it unchanged, and the refresh token and expiry beside it. This
 * class is the one place that renews them: [withToken] wraps every Bangumi call at the seam where
 * the token is read, so no caller has to know a token can expire.
 */
class BangumiSession(
  private val auth: BangumiAuth,
  private val store: TokenStore,
  clientId: String?,
  clientSecret: String?,
  private val clock: () -> Instant = Instant::now,
) {
  private val clientId: String = clientId.orEmpty().trim()

  private val clientSecret: String = clientSecret.orEmpty().trim()

  /**
   * AC-39: both halves of the OAuth client are needed — Bangumi documents no public-client or
   * PKCE-only exchange (`docs/decisions/0003-coil-and-the-bangumi-oauth-client.md`). Absent either,
   * the browser button is disabled and a pasted token still works, because a paste has no grant to
   * renew.
   */
  val configured: Boolean
    get() = clientId.isNotEmpty() && clientSecret.isNotEmpty()

  /**
   * AC-39 and hako#23: the refresh is serialized, so two calls that reach the window together make
   * one request and the second uses the grant the first stored. Every decision inside the lock is
   * taken on the store as it is *then*, never on what the caller read before it waited.
   */
  private val refreshGate: Mutex = Mutex()

  /** AC-39: the authorize page for one attempt, carrying the [state] this app generated. */
  fun authorizeUrl(state: String): String? =
    if (configured) auth.authorizeUrl(clientId, BangumiRedirect.REDIRECT_URI, state) else null

  /** AC-39: step 3 of Bangumi's guide, the `code` traded for the two tokens. Stores nothing. */
  suspend fun exchange(code: String): TrackerResult<BangumiTokens> =
    if (!configured)
      TrackerResult.Failed(TrackerFailure.Rejected("Bangumi's client is not configured"))
    else auth.exchange(clientId, clientSecret, code, BangumiRedirect.REDIRECT_URI)

  /**
   * AC-39: the refresh token and the access token's expiry, kept beside the access token once
   * `viewer` has accepted it. A pasted token carries no refresh token, so nothing is stored for it
   * and the pasted token simply works until Bangumi stops accepting it, as it always did.
   */
  fun remember(tokens: BangumiTokens) {
    if (tokens.refreshToken.isBlank()) return
    store.saveGrant(TrackerId.BANGUMI, grant(tokens, previous = null))
  }

  /**
   * AC-39: one Bangumi call, with the token the app should use for it. [requested] is the token the
   * caller read from [TokenStore], so a token being checked before it is stored (a paste, or a
   * fresh exchange) is used as it is; the stored one is renewed when it is within a day of expiring
   * and once more when the call comes back Unauthorized.
   *
   * A refresh the token endpoint rejects leaves the account signed out, which is what the caller
   * sees as [TrackerFailure.Unauthorized] — rule 10 then marks it, exactly as an expired paste does
   * today. A refresh that could not be reached changes nothing: the token is still good for a day
   * when this runs ahead of the expiry, and the call goes ahead with it.
   */
  suspend fun <T> withToken(
    requested: String,
    call: suspend (String) -> TrackerResult<T>,
  ): TrackerResult<T> {
    val token = tokenFor(requested) ?: return TrackerResult.Failed(TrackerFailure.Unauthorized)
    val first = call(token)
    val unauthorized = (first as? TrackerResult.Failed)?.failure == TrackerFailure.Unauthorized
    if (!unauthorized) return first
    val renewed = renew(token) ?: return first
    return call(renewed)
  }

  /** The token to call with: renewed when the stored one is within [REFRESH_MARGIN] of expiring. */
  private suspend fun tokenFor(requested: String): String? {
    val stored = store.token(TrackerId.BANGUMI) ?: return requested
    if (requested != stored) return requested
    val grant = store.grant(TrackerId.BANGUMI) ?: return stored
    if (clock().isBefore(grant.expiresAt.minus(REFRESH_MARGIN))) return stored
    return refreshGate.withLock {
      // hako#23: another call may have refreshed while this one waited, so the grant and the token
      // are read again. A grant that changed is that call's answer, used as it stands.
      val current = store.grant(TrackerId.BANGUMI)
      val settled = store.token(TrackerId.BANGUMI) ?: stored
      if (current == null || current != grant) return@withLock settled
      if (clock().isBefore(current.expiresAt.minus(REFRESH_MARGIN))) return@withLock settled
      when (val renewal = refresh(current)) {
        is TrackerResult.Ok -> renewal.value
        is TrackerResult.Failed ->
          if (
            renewal.failure == TrackerFailure.Unauthorized ||
              renewal.failure is TrackerFailure.Rejected
          )
            null
          else stored
      }
    }
  }

  /**
   * AC-39: the one retry after a 401, on the stored token that 401 was about. hako#23: serialized
   * with the refresh above, and a pair another call replaced in the meantime is used instead of
   * refreshed a second time.
   */
  private suspend fun renew(used: String): String? = refreshGate.withLock {
    val stored = store.token(TrackerId.BANGUMI) ?: return@withLock null
    if (stored != used) return@withLock stored
    val grant = store.grant(TrackerId.BANGUMI) ?: return@withLock null
    (refresh(grant) as? TrackerResult.Ok)?.value
  }

  /**
   * AC-39: renews the pair. A rejected refresh leaves nothing to renew with, so the grant goes; the
   * access token stays so the sync driver's own 401 still marks the account signed out (rule 10)
   * while its owed writes wait.
   */
  private suspend fun refresh(grant: TokenGrant): TrackerResult<String> {
    // AC-39: without the client there is nothing to renew with; the token itself is left alone.
    if (!configured) return TrackerResult.Failed(TrackerFailure.Transient)
    return when (
      val answer =
        auth.refresh(clientId, clientSecret, grant.refreshToken, BangumiRedirect.REDIRECT_URI)
    ) {
      is TrackerResult.Ok -> {
        store.save(TrackerId.BANGUMI, answer.value.accessToken)
        store.saveGrant(TrackerId.BANGUMI, grant(answer.value, previous = grant))
        TrackerResult.Ok(answer.value.accessToken)
      }
      is TrackerResult.Failed -> {
        if (
          answer.failure == TrackerFailure.Unauthorized || answer.failure is TrackerFailure.Rejected
        ) {
          store.deleteGrant(TrackerId.BANGUMI)
        }
        answer
      }
    }
  }

  /**
   * The grant a token answer implies. A refresh answer without a refresh token keeps the one it
   * replaced, and an answer that says nothing about the lifetime keeps the expiry it replaced,
   * because `expires_in` is documented and a zero would otherwise renew on every call.
   */
  private fun grant(tokens: BangumiTokens, previous: TokenGrant?): TokenGrant =
    TokenGrant(
      refreshToken = tokens.refreshToken.ifBlank { previous?.refreshToken.orEmpty() },
      expiresAt =
        if (tokens.expiresIn > 0L) clock().plusSeconds(tokens.expiresIn)
        else previous?.expiresAt ?: clock(),
    )

  companion object {
    /** AC-39: a token this close to expiring is renewed before the call that reads it. */
    val REFRESH_MARGIN: Duration = Duration.ofDays(1)
  }
}

/**
 * AC-39: the one seam every Bangumi call goes through. `:core`'s [Tracker] takes the token as an
 * argument, so the renewal cannot live inside a client without reaching into `:trackers`; instead
 * `di/DataProviders` hands every caller this wrapper, which reads the token through [TokenStore]
 * again via [BangumiSession.withToken].
 */
class RefreshingBangumi(
  private val client: Tracker,
  private val session: BangumiSession,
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
