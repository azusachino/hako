package com.azusachino.hako.accounts

import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.trackers.BangumiAuth
import com.azusachino.hako.trackers.BangumiTokens
import java.time.Instant

/**
 * AC-39 in the app: Bangumi's client id and secret, its authorize page and its code exchange.
 *
 * The tokens live in [TokenStore] — the access token where Bangumi's token has always been, so the
 * tracker and the sync driver read it unchanged, and the refresh token and expiry beside it.
 * [grant] stores and renews them. Bangumi documents no revoke endpoint, so a dropped or signed-out
 * token is only forgotten.
 */
class BangumiSession(
  private val auth: BangumiAuth,
  store: TokenStore,
  clientId: String?,
  clientSecret: String?,
  clock: () -> Instant = Instant::now,
) : RenewingSession {
  private val clientId: String = clientId.orEmpty().trim()

  private val clientSecret: String = clientSecret.orEmpty().trim()

  /**
   * AC-39: both halves of the OAuth client are needed — Bangumi documents no public-client or
   * PKCE-only exchange (`docs/decisions/0003-coil-and-the-bangumi-oauth-client.md`). Absent either,
   * the browser button is disabled, and AC-3 leaves no paste to fall back to.
   */
  val configured: Boolean
    get() = clientId.isNotEmpty() && clientSecret.isNotEmpty()

  override val grant =
    RotatingGrant(
      tracker = TrackerId.BANGUMI,
      store = store,
      clock = clock,
      configured = configured,
      refreshCall = { refreshToken ->
        auth
          .refresh(this.clientId, this.clientSecret, refreshToken, BangumiRedirect.REDIRECT_URI)
          .issued()
      },
    )

  /** AC-39: the authorize page for one attempt, carrying the [state] this app generated. */
  fun authorizeUrl(state: String): String? =
    if (configured) auth.authorizeUrl(clientId, BangumiRedirect.REDIRECT_URI, state) else null

  /** AC-39: step 3 of Bangumi's guide, the `code` traded for the two tokens. Stores nothing. */
  suspend fun exchange(code: String): TrackerResult<IssuedTokens> =
    if (!configured) {
      TrackerResult.Failed(TrackerFailure.Rejected("Bangumi's client is not configured"))
    } else {
      auth.exchange(clientId, clientSecret, code, BangumiRedirect.REDIRECT_URI).issued()
    }

  private fun TrackerResult<BangumiTokens>.issued(): TrackerResult<IssuedTokens> =
    when (this) {
      is TrackerResult.Ok ->
        TrackerResult.Ok(IssuedTokens(value.accessToken, value.refreshToken, value.expiresIn))
      is TrackerResult.Failed -> this
    }
}
