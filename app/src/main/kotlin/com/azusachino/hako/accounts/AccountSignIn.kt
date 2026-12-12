package com.azusachino.hako.accounts

import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.TokenStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Signing in and out of the three trackers, with the order AC-1 to AC-4 require: the tracker's
 * `viewer` endpoint decides whether a token is a token at all, and only then is it stored.
 */
class AccountSignIn(
  private val trackers: Map<TrackerId, Tracker>,
  private val tokenStore: TokenStore,
  private val repository: HakoRepository,
  aniListClientId: String?,
) {
  /**
   * AC-3: the implicit grant's authorize URL, or `null` when no client id was configured, which
   * disables the OAuth button and leaves token paste as the way in.
   */
  val aniListAuthorizeUrl: String? =
    aniListClientId?.trim()?.takeIf { it.isNotEmpty() }?.let(AniListAuth::authorizeUrl)

  private val _changes = MutableStateFlow(0)

  private val _redirect = MutableStateFlow<SignInResult?>(null)

  /**
   * AC-1: every sign-in, sign-out and deep-link result bumps this, so a screen reloads its names.
   */
  val changes: StateFlow<Int> = _changes.asStateFlow()

  /**
   * AC-2: what a browser redirect that arrived while the screen was open did. The redirect is
   * handled by the activity, not by a screen, so its outcome reaches the screen from here — the
   * same three cases a pasted token has, because [signInWithRedirect] goes through [signIn].
   */
  val redirectResult: StateFlow<SignInResult?> = _redirect.asStateFlow()

  /** AC-1: one row per tracker, carrying the name its `viewer` returned when a token is stored. */
  suspend fun accounts(): List<AccountsScreen.Account> =
    TrackerId.entries.map { tracker ->
      AccountsScreen.Account(tracker = tracker, name = name(tracker))
    }

  /**
   * AC-2: the token is stored only after `viewer` accepts it. An unauthorized or rejected answer
   * leaves [TokenStore] untouched and reports rejection; a transient failure leaves it untouched
   * too, because the app could not check the token rather than knowing it is bad.
   */
  suspend fun signIn(tracker: TrackerId, token: String): SignInResult {
    val pasted = token.trim()
    if (pasted.isEmpty()) return SignInResult.Rejected
    val client = trackers[tracker] ?: return SignInResult.Unchecked
    return when (val viewer = client.viewer(pasted)) {
      is TrackerResult.Failed ->
        when (viewer.failure) {
          TrackerFailure.Unauthorized,
          is TrackerFailure.Rejected -> SignInResult.Rejected
          TrackerFailure.Transient,
          is TrackerFailure.RateLimited -> SignInResult.Unchecked
        }
      is TrackerResult.Ok -> {
        tokenStore.save(tracker, pasted)
        // AC-4: a tracker a 401 marked signed out now gets its owed writes retried.
        repository.signIn(tracker)
        _changes.value += 1
        SignInResult.SignedIn(viewer.value.name)
      }
    }
  }

  /** AC-3: the browser's redirect fragment, validated with `viewer` exactly like a pasted token. */
  suspend fun signInWithRedirect(fragment: String?): SignInResult {
    val result =
      when (val redirect = AniListAuth.parseRedirect(fragment)) {
        is AniListAuth.Redirect.Token -> signIn(TrackerId.ANILIST, redirect.accessToken)
        is AniListAuth.Redirect.Denied -> SignInResult.Rejected
        AniListAuth.Redirect.Missing -> SignInResult.Unchecked
      }
    _redirect.value = result
    _changes.value += 1
    return result
  }

  /** AC-4: signing out deletes the token and clears the signed-out flag rule 10 set. */
  suspend fun signOut(tracker: TrackerId) {
    repository.signOut(tracker)
    _changes.value += 1
  }

  private suspend fun name(tracker: TrackerId): String? {
    val token = tokenStore.token(tracker) ?: return null
    val client = trackers[tracker] ?: return null
    return when (val viewer = client.viewer(token)) {
      is TrackerResult.Ok -> viewer.value.name
      is TrackerResult.Failed -> null
    }
  }
}

/** What one sign-in attempt did, in the three cases AC-2 tells apart. */
sealed interface SignInResult {
  data class SignedIn(val name: String) : SignInResult

  data object Rejected : SignInResult

  data object Unchecked : SignInResult
}
