package com.azusachino.hako.accounts

import android.net.Uri
import androidx.browser.auth.AuthTabIntent
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.trackers.HardcoverAuth
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Signing in and out of the three trackers, with the order AC-1 to AC-4 require: the tracker's
 * `viewer` endpoint decides whether a token is a token at all, and only then is it stored.
 *
 * AC-39's browser grant is here too, because it ends in the same place a paste does: the code is
 * exchanged for tokens, `viewer` checks the access token, and only then are the tokens stored.
 */
class AccountSignIn(
  private val trackers: Map<TrackerId, Tracker>,
  private val tokenStore: TokenStore,
  private val repository: HakoRepository,
  aniListClientId: String?,
  private val bangumi: BangumiSession? = null,
  private val hardcover: HardcoverSession? = null,
) {
  /**
   * AC-3: the implicit grant's authorize URL, or `null` when no client id was configured, which
   * disables the OAuth button — and that button is AniList's only way in.
   */
  val aniListAuthorizeUrl: String? =
    aniListClientId?.trim()?.takeIf { it.isNotEmpty() }?.let(AniListAuth::authorizeUrl)

  /**
   * AC-39: whether Bangumi's browser grant is configured. Without the client id and secret the
   * button is disabled — and AC-3 leaves the browser as Bangumi's only way in — so the screens say
   * which property is missing ([AccountsScreen]).
   */
  val bangumiConfigured: Boolean
    get() = bangumi?.configured == true

  /**
   * AC-83: whether Hardcover's OAuth public client is configured (`hako.hardcover.clientId`).
   * Absent, the browser button is disabled and the screen names the property.
   */
  val hardcoverConfigured: Boolean
    get() = hardcover?.configured == true

  /**
   * AC-39: the `state` of the attempt whose authorize page was handed to the browser. It is read
   * and dropped by [signInWithBangumiRedirect], so one attempt's redirect is answered once, and a
   * state this app did not generate is refused.
   */
  private var pendingState: String? = null

  /**
   * AC-83: the `state` and PKCE `code_verifier` for one Hardcover attempt, dropped as soon as a
   * redirect is read so a redirect cannot be replayed.
   */
  private var pendingHardcover: HardcoverAttempt? = null

  private val _changes = MutableStateFlow(0)

  private val _redirect = MutableStateFlow<RedirectOutcome?>(null)

  private val redirectLock = Any()

  private val handledRedirects = LinkedHashSet<String>()

  private var redirectSequence: Long = 0L

  /**
   * AC-1: every sign-in, sign-out and deep-link result bumps this, so a screen reloads its names.
   */
  val changes: StateFlow<Int> = _changes.asStateFlow()

  /**
   * AC-2: what a browser redirect that arrived while the screen was open did. The redirect is
   * handled by the activity, not by a screen, so its outcome reaches the screen from here — the
   * same three cases a pasted token has, because [signInWithRedirect] goes through [signIn].
   */
  val redirectResult: StateFlow<RedirectOutcome?> = _redirect.asStateFlow()

  /** AC-1: one row per tracker, carrying the name its `viewer` returned when a token is stored. */
  suspend fun accounts(): List<AccountsScreen.Account> =
    TrackerId.entries.map { tracker ->
      AccountsScreen.Account(tracker = tracker, name = name(tracker))
    }

  /** AC-49: every tracker's sign-in as this device last knew it; asks no tracker. */
  fun savedAccounts(): List<SavedAccount> = TrackerId.entries.map(::savedAccount)

  /**
   * AC-49: asks [tracker] who the stored token belongs to. A refused token reads signed out, so its
   * row offers the sign-in; a tracker that is slow or down says nothing about the token, so the
   * saved account stands.
   */
  suspend fun checkAccount(tracker: TrackerId): SavedAccount {
    val token = tokenStore.token(tracker)
    val client = trackers[tracker]
    if (token == null || client == null) return SavedAccount(tracker, signedIn = false)
    return when (val viewer = client.viewer(token)) {
      is TrackerResult.Ok -> {
        tokenStore.saveAccountName(tracker, viewer.value.name)
        SavedAccount(tracker, signedIn = true, name = viewer.value.name)
      }
      is TrackerResult.Failed ->
        if (viewer.failure.signInResult() == SignInResult.Rejected) {
          SavedAccount(tracker, signedIn = false)
        } else {
          savedAccount(tracker)
        }
    }
  }

  private fun savedAccount(tracker: TrackerId): SavedAccount {
    val signedIn = tokenStore.token(tracker) != null
    return SavedAccount(tracker, signedIn, tokenStore.accountName(tracker).takeIf { signedIn })
  }

  /**
   * AC-2: the token is stored only after `viewer` accepts it. An unauthorized or rejected answer
   * leaves [TokenStore] untouched and reports rejection; a transient failure leaves it untouched
   * too, because the app could not check the token rather than knowing it is bad.
   */
  suspend fun signIn(tracker: TrackerId, token: String): SignInResult =
    signIn(tracker, token, issued = null)

  private suspend fun signIn(
    tracker: TrackerId,
    token: String,
    issued: IssuedTokens?,
  ): SignInResult {
    val pasted = token.trim()
    if (pasted.isEmpty()) return SignInResult.Rejected
    val client = trackers[tracker] ?: return SignInResult.Unchecked
    val viewer =
      if (client is RefreshingTracker) client.validateViewer(pasted) else client.viewer(pasted)
    return when (viewer) {
      is TrackerResult.Failed -> viewer.failure.signInResult()
      is TrackerResult.Ok -> {
        val grant = grantOf(tracker)
        if (grant != null) {
          grant.replace(pasted, issued)
        } else {
          tokenStore.deleteGrant(tracker)
          tokenStore.save(tracker, pasted)
        }
        tokenStore.saveAccountName(tracker, viewer.value.name)
        // AC-4: a tracker a 401 marked signed out now gets its owed writes retried.
        repository.signIn(tracker)
        _changes.value += 1
        SignInResult.SignedIn(viewer.value.name)
      }
    }
  }

  private fun grantOf(tracker: TrackerId): RotatingGrant? =
    when (tracker) {
      TrackerId.BANGUMI -> bangumi?.grant
      TrackerId.HARDCOVER -> hardcover?.grant
      TrackerId.ANILIST -> null
    }

  private fun TrackerFailure.signInResult(): SignInResult =
    when (this) {
      TrackerFailure.Unauthorized,
      is TrackerFailure.Rejected -> SignInResult.Rejected
      TrackerFailure.Transient,
      is TrackerFailure.BadAnswer,
      is TrackerFailure.RateLimited -> SignInResult.Unchecked
    }

  /** AC-3: the browser's redirect fragment, validated with `viewer` exactly like a pasted token. */
  suspend fun signInWithRedirect(fragment: String?): SignInResult {
    val result =
      when (val redirect = AniListAuth.parseRedirect(fragment)) {
        is AniListAuth.Redirect.Token -> signIn(TrackerId.ANILIST, redirect.accessToken)
        is AniListAuth.Redirect.Denied -> SignInResult.Rejected
        AniListAuth.Redirect.Missing -> SignInResult.Unchecked
      }
    report(TrackerId.ANILIST, result)
    return result
  }

  /**
   * AC-39: one browser attempt — a random `state` kept here, and Bangumi's authorize page carrying
   * it. The page is built per tap so the state belongs to one attempt; `null` when the client is
   * not configured, which is when the button is disabled.
   */
  fun beginBangumiSignIn(): String? {
    val session = bangumi ?: return null
    val state = randomState()
    pendingState = state
    return session.authorizeUrl(state)
  }

  /**
   * AC-39: what Bangumi sent back. Only a code whose `state` is the one this app generated is
   * exchanged; a denial, a missing code and a state that does not match show an error and store
   * nothing, so a redirect someone else crafted cannot put a token in the store.
   */
  suspend fun signInWithBangumiRedirect(query: String?): SignInResult {
    val session = bangumi
    val state = pendingState.also { pendingState = null }
    val result =
      when (val redirect = BangumiRedirect.parseRedirect(query)) {
        is BangumiRedirect.Redirect.Code ->
          when {
            session == null || state == null || redirect.state != state -> SignInResult.Mismatched
            else -> signInWithExchange(TrackerId.BANGUMI, session.exchange(redirect.code))
          }
        is BangumiRedirect.Redirect.Denied -> SignInResult.Rejected
        BangumiRedirect.Redirect.Missing -> SignInResult.Mismatched
      }
    report(TrackerId.BANGUMI, result)
    return result
  }

  /**
   * AC-39 and AC-83: the exchange, then `viewer` on the access token it returned, then storage — so
   * a refused exchange or token leaves nothing.
   */
  private suspend fun signInWithExchange(
    tracker: TrackerId,
    exchange: TrackerResult<IssuedTokens>,
  ): SignInResult =
    when (exchange) {
      is TrackerResult.Failed -> exchange.failure.signInResult()
      is TrackerResult.Ok -> signIn(tracker, exchange.value.accessToken, exchange.value)
    }

  /**
   * AC-83: one Hardcover PKCE attempt — a fresh `state` and `code_verifier` kept in memory until a
   * redirect is read, and the authorize URL carrying `code_challenge`.
   */
  fun beginHardcoverSignIn(): String? {
    val session = hardcover ?: return null
    if (!session.configured) return null
    val state = randomState()
    val verifier = HardcoverAuth.generateCodeVerifier(random)
    val challenge = HardcoverAuth.codeChallenge(verifier)
    pendingHardcover = HardcoverAttempt(state = state, codeVerifier = verifier)
    return session.authorizeUrl(state = state, codeChallenge = challenge)
  }

  /**
   * AC-83: handles `hako://hardcover-auth`. Drops the pending attempt immediately; rejects any
   * redirect with a wrong `state`, a wrong or missing `iss`, no pending attempt, or no `code`
   * without exchanging or storing anything.
   */
  suspend fun signInWithHardcoverRedirect(query: String?): SignInResult {
    val session = hardcover
    val attempt = pendingHardcover.also { pendingHardcover = null }
    val result =
      when (val redirect = HardcoverRedirect.parseRedirect(query)) {
        is HardcoverRedirect.Redirect.Code ->
          when {
            session == null ||
              attempt == null ||
              redirect.state != attempt.state ||
              redirect.iss != HardcoverAuth.ISSUER -> SignInResult.Mismatched
            else ->
              signInWithExchange(
                TrackerId.HARDCOVER,
                session.exchange(redirect.code, attempt.codeVerifier),
              )
          }
        is HardcoverRedirect.Redirect.Denied -> SignInResult.Rejected
        HardcoverRedirect.Redirect.Missing -> SignInResult.Mismatched
      }
    report(TrackerId.HARDCOVER, result)
    return result
  }

  /**
   * AC-4, AC-39 and AC-83: signing out of Bangumi or Hardcover deletes local tokens and clears the
   * signed-out flag first under [NonCancellable] (so leaving the screen cannot abort local
   * cleanup), then revokes Hardcover's OAuth grant best-effort with a bounded timeout.
   */
  suspend fun signOut(tracker: TrackerId) {
    if (tracker == TrackerId.ANILIST) {
      repository.signOut(tracker)
      _changes.value += 1
      return
    }
    val refreshToken =
      withContext(NonCancellable) {
        val token = grantOf(tracker)?.clearLocal()
        repository.signOut(tracker)
        _changes.value += 1
        token
      }
    if (tracker == TrackerId.HARDCOVER) hardcover?.revokeToken(refreshToken)
  }

  private suspend fun name(tracker: TrackerId): String? {
    val token = tokenStore.token(tracker) ?: return null
    val client = trackers[tracker] ?: return null
    return when (val viewer = client.viewer(token)) {
      is TrackerResult.Ok -> viewer.value.name
      is TrackerResult.Failed -> null
    }
  }

  /**
   * AC-84: single entry point for every `hako://` OAuth redirect, whether delivered by Auth Tab's
   * `RESULT_OK` or by `MainActivity.onNewIntent` / `onCreate`. Deduplicates by URI digest so one
   * redirect is handled at most once even if delivered both ways.
   */
  suspend fun handleRedirectUri(uri: Uri?): SignInResult? {
    val tracker = authRedirectTracker(uri) ?: return null
    val digest = redirectDigest(uri!!)
    val firstDelivery =
      synchronized(redirectLock) {
        if (!handledRedirects.add(digest)) {
          false
        } else {
          while (handledRedirects.size > MAX_HANDLED_REDIRECTS) {
            handledRedirects.remove(handledRedirects.first())
          }
          true
        }
      }
    if (!firstDelivery) return null
    return when (tracker) {
      TrackerId.ANILIST -> signInWithRedirect(uri.encodedFragment)
      TrackerId.BANGUMI -> signInWithBangumiRedirect(uri.encodedQuery)
      TrackerId.HARDCOVER -> signInWithHardcoverRedirect(uri.encodedQuery)
    }
  }

  /**
   * AC-84: handles the `ActivityResultLauncher` callback from `AuthTabIntent`.
   * - `RESULT_OK` with a URI routes through [handleRedirectUri] (the same entry point as
   *   `onNewIntent`).
   * - Every other result is silent: `RESULT_CANCELED` shows no error, keeps any pending attempt
   *   (Custom Tabs fallback may deliver the redirect after cancel), and never overwrites a finished
   *   sign-in result; `RESULT_VERIFICATION_FAILED` and `RESULT_VERIFICATION_TIMED_OUT` are
   *   documented only for HTTPS redirects, which hako does not use (custom scheme `hako`).
   */
  suspend fun handleAuthTabResult(resultCode: Int, resultUri: Uri?): SignInResult? =
    when (resultCode) {
      AuthTabIntent.RESULT_OK -> handleRedirectUri(resultUri)
      else -> null
    }

  /** AC-84: no browser is installed on the device to open the Auth Tab. */
  fun reportNoBrowser(tracker: TrackerId) {
    report(tracker, SignInResult.NoBrowser)
  }

  internal fun clearHandledRedirectsForTest() {
    synchronized(redirectLock) { handledRedirects.clear() }
  }

  /** AC-2 and AC-39: a browser redirect reaches the screen from here, whichever tracker sent it. */
  private fun report(tracker: TrackerId, result: SignInResult) {
    val sequence = synchronized(redirectLock) { ++redirectSequence }
    _redirect.value = RedirectOutcome(tracker, result, sequence)
    _changes.value += 1
  }

  /** AC-39: 256 random bits, base64url, so one attempt's state cannot be guessed from another's. */
  private fun randomState(): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

  private data class HardcoverAttempt(val state: String, val codeVerifier: String)

  private companion object {
    val random = SecureRandom()

    const val MAX_HANDLED_REDIRECTS: Int = 32
  }
}

/** AC-2 and AC-39: which tracker a browser redirect was for, and what it did. */
data class RedirectOutcome(
  val tracker: TrackerId,
  val result: SignInResult,
  val sequence: Long = 0L,
)

/** What one sign-in attempt did, in the cases AC-2, AC-39, and AC-84 tell apart. */
sealed interface SignInResult {
  data class SignedIn(val name: String) : SignInResult

  data object Rejected : SignInResult

  /** AC-39: a redirect this app did not start, or one with no code: refused before any exchange. */
  data object Mismatched : SignInResult

  data object Unchecked : SignInResult

  /** AC-84: no browser activity was available to launch the Auth Tab. */
  data object NoBrowser : SignInResult
}

/** AC-49: one tracker's sign-in; [name] is `null` until the tracker has answered it once. */
data class SavedAccount(val tracker: TrackerId, val signedIn: Boolean, val name: String? = null)
