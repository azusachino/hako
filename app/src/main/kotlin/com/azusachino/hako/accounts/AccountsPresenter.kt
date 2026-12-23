package com.azusachino.hako.accounts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.core.model.TrackerId
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.launch

/**
 * AC-1 to AC-4 and AC-40's presenter. The [Navigator] is Circuit's, taken as an assisted parameter
 * because it exists per screen; Metro's Circuit integration bridges it from
 * `Presenter.Factory.create`. Source:
 * <https://zacsweers.github.io/metro/latest/circuit/#assisted-injection> and
 * <https://slackhq.github.io/circuit/docs/code-gen/#assisted-injection>.
 */
@AssistedInject
class AccountsPresenter(
  @Assisted private val navigator: Navigator,
  private val accountSignIn: AccountSignIn,
) : Presenter<AccountsScreen.State> {
  @CircuitInject(AccountsScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): AccountsPresenter
  }

  @Composable
  override fun present(): AccountsScreen.State {
    var accounts by remember { mutableStateOf(emptyList<AccountsScreen.Account>()) }
    // AC-40: what each row's token field holds, keyed by tracker and kept apart from the rows so a
    // reload after a sign-in does not wipe what the owner typed.
    var tokenInputs by remember { mutableStateOf(emptyMap<TrackerId, String>()) }
    var message by remember { mutableStateOf<AccountsScreen.SignInMessage?>(null) }
    val changes by accountSignIn.changes.collectAsState()
    val redirect by accountSignIn.redirectResult.collectAsState()
    val scope = rememberCoroutineScope()

    // AC-1: the rows reload after every sign-in, sign-out and browser redirect.
    LaunchedEffect(changes) { accounts = accountSignIn.accounts() }

    // AC-2: a redirect the viewer refused says the same thing a refused paste does.
    LaunchedEffect(redirect) {
      redirect?.let { outcome -> message = outcome.result.message(outcome.tracker) }
    }

    return AccountsScreen.State(
      accounts =
        accounts.map { account ->
          account.copy(
            // AC-3 and AC-40: only Hardcover still takes a pasted token; Bangumi and AniList keep
            // none, so nothing typed for them survives into the screen's state.
            tokenField = account.tracker.takesToken(),
            tokenInput =
              if (account.tracker.takesToken()) tokenInputs[account.tracker].orEmpty() else "",
            tokenPageUrl = account.tracker.tokenPageUrl(),
            browserSignIn = account.tracker.signsInWithBrowser(),
            browserSignInBlocked = browserSignInBlocked(account.tracker),
          )
        },
      // AC-3 and AC-39: built on the tap, because Bangumi's URL carries a fresh `state` per
      // attempt.
      browserAuthorizeUrl = { tracker ->
        when (tracker) {
          TrackerId.BANGUMI -> accountSignIn.beginBangumiSignIn()
          TrackerId.ANILIST -> accountSignIn.aniListAuthorizeUrl
          TrackerId.HARDCOVER -> accountSignIn.beginHardcoverSignIn()
        }
      },
      message = message,
      eventSink = { event ->
        when (event) {
          // AC-3: Bangumi and AniList have no token field, so a token event for either does
          // nothing.
          is AccountsScreen.Event.EditToken ->
            if (event.tracker.takesToken()) {
              tokenInputs = tokenInputs + (event.tracker to event.text)
            }
          // AC-40: a paste fills the field and stops there; only the Sign in tap calls `viewer`.
          is AccountsScreen.Event.PasteToken -> {
            val pasted = event.text.pastedToken()
            if (event.tracker.takesToken() && pasted.isNotEmpty()) {
              tokenInputs = tokenInputs + (event.tracker to pasted)
            }
          }
          is AccountsScreen.Event.SignInWithToken ->
            if (event.tracker.takesToken()) {
              scope.launch {
                val result = accountSignIn.signIn(event.tracker, event.token)
                message = result.message(event.tracker)
                // AC-4: a signed-in row keeps no token in memory.
                if (result is SignInResult.SignedIn) tokenInputs = tokenInputs - event.tracker
              }
            }
          is AccountsScreen.Event.SignOut ->
            scope.launch {
              accountSignIn.signOut(event.tracker)
              message = null
            }
          AccountsScreen.Event.Back -> navigator.pop()
        }
      },
    )
  }

  /**
   * AC-2: a paste that did not sign in says which of the two ways it failed, and a token the viewer
   * accepted says nothing.
   */
  private fun SignInResult.message(tracker: TrackerId): AccountsScreen.SignInMessage? =
    when (this) {
      is SignInResult.SignedIn -> null
      SignInResult.Rejected -> AccountsScreen.SignInMessage.Rejected(tracker)
      SignInResult.Mismatched -> AccountsScreen.SignInMessage.Mismatched(tracker)
      SignInResult.Unchecked -> AccountsScreen.SignInMessage.CouldNotCheck(tracker)
      SignInResult.NoBrowser -> AccountsScreen.SignInMessage.NoBrowser(tracker)
    }

  /**
   * AC-3 and AC-39: a tracker with a browser grant whose client id (and, for Bangumi, secret) is
   * not configured says so beside a disabled button; there is no paste fallback left for either.
   */
  private fun browserSignInBlocked(tracker: TrackerId): String? =
    when (tracker) {
      TrackerId.BANGUMI ->
        if (accountSignIn.bangumiConfigured) null else tracker.browserSignInBlocked()
      TrackerId.ANILIST ->
        if (accountSignIn.aniListAuthorizeUrl != null) null else tracker.browserSignInBlocked()
      TrackerId.HARDCOVER ->
        if (accountSignIn.hardcoverConfigured) null else tracker.browserSignInBlocked()
    }
}

/**
 * AC-40: the token page shows the token as `Bearer <token>`, and a clipboard carries whatever the
 * owner copied, so a paste drops the surrounding whitespace and that prefix before filling the
 * field. `HardcoverTracker` strips the same prefix, so both a copied and a bare token work.
 */
private val BEARER_PREFIX = Regex("^Bearer\\s+", RegexOption.IGNORE_CASE)

private fun String.pastedToken(): String = trim().replace(BEARER_PREFIX, "").trim()
