package com.azusachino.hako.accounts

import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.trackers.HardcoverAuth
import com.azusachino.hako.trackers.HardcoverTokens
import java.time.Instant
import kotlinx.coroutines.withTimeoutOrNull

/**
 * AC-83: Hardcover's OAuth 2.1 public client session and best-effort sign-out revocation
 * (`docs/decisions/0006-hardcover-oauth.md`). [grant] stores and renews the rotating pair, and
 * revokes a rotated token whose answer it dropped.
 */
class HardcoverSession(
  private val auth: HardcoverAuth,
  store: TokenStore,
  clientId: String?,
  clock: () -> Instant = Instant::now,
) : RenewingSession {
  private val clientId: String = clientId.orEmpty().trim()

  /** Public client: only the client id from `hako.hardcover.clientId` is required (no secret). */
  val configured: Boolean
    get() = clientId.isNotEmpty()

  override val grant =
    RotatingGrant(
      tracker = TrackerId.HARDCOVER,
      store = store,
      clock = clock,
      configured = configured,
      refreshCall = { refreshToken -> auth.refresh(this.clientId, refreshToken).issued() },
      onDropped = ::revokeToken,
    )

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

  suspend fun exchange(code: String, codeVerifier: String): TrackerResult<IssuedTokens> =
    if (!configured) {
      TrackerResult.Failed(TrackerFailure.Rejected("Hardcover's client is not configured"))
    } else {
      auth.exchange(clientId, code, codeVerifier, HardcoverRedirect.REDIRECT_URI).issued()
    }

  /**
   * Best-effort RFC 7009 revocation with a bounded timeout so a slow or offline endpoint never
   * holds the UI up indefinitely.
   */
  suspend fun revokeToken(refreshToken: String?) {
    if (!configured || refreshToken.isNullOrBlank()) return
    withTimeoutOrNull(REVOKE_TIMEOUT_MS) { auth.revoke(clientId, refreshToken) }
  }

  private fun TrackerResult<HardcoverTokens>.issued(): TrackerResult<IssuedTokens> =
    when (this) {
      is TrackerResult.Ok ->
        TrackerResult.Ok(IssuedTokens(value.accessToken, value.refreshToken, value.expiresIn))
      is TrackerResult.Failed -> this
    }

  companion object {
    /** Upper bound on best-effort sign-out revocation so a slow endpoint cannot stall the UI. */
    const val REVOKE_TIMEOUT_MS: Long = 5_000L
  }
}
