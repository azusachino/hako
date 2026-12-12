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
 * AC-1 to AC-4's presenter. The [Navigator] is Circuit's, taken as an assisted parameter because it
 * exists per screen; Metro's Circuit integration bridges it from `Presenter.Factory.create`.
 * Source: <https://zacsweers.github.io/metro/latest/circuit/#assisted-injection> and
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
    var message by remember { mutableStateOf<AccountsScreen.SignInMessage?>(null) }
    val changes by accountSignIn.changes.collectAsState()
    val redirect by accountSignIn.redirectResult.collectAsState()
    val scope = rememberCoroutineScope()

    // AC-1: the rows reload after every sign-in, sign-out and browser redirect.
    LaunchedEffect(changes) { accounts = accountSignIn.accounts() }

    // AC-2: a redirect the viewer refused says the same thing a refused paste does.
    LaunchedEffect(redirect) {
      message =
        when (redirect) {
          is SignInResult.SignedIn -> null
          SignInResult.Rejected -> AccountsScreen.SignInMessage.Rejected(TrackerId.ANILIST)
          SignInResult.Unchecked -> AccountsScreen.SignInMessage.CouldNotCheck(TrackerId.ANILIST)
          null -> message
        }
    }

    return AccountsScreen.State(
      accounts = accounts,
      aniListOAuth = aniListOAuth(),
      message = message,
      eventSink = { event ->
        when (event) {
          is AccountsScreen.Event.SignInWithToken ->
            scope.launch {
              message =
                when (accountSignIn.signIn(event.tracker, event.token)) {
                  is SignInResult.SignedIn -> null
                  SignInResult.Rejected -> AccountsScreen.SignInMessage.Rejected(event.tracker)
                  SignInResult.Unchecked ->
                    AccountsScreen.SignInMessage.CouldNotCheck(event.tracker)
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

  private fun aniListOAuth(): AccountsScreen.AniListOAuth {
    val url = accountSignIn.aniListAuthorizeUrl
    return AccountsScreen.AniListOAuth(
      enabled = url != null,
      authorizeUrl = url,
      explanation =
        if (url == null) {
          "Set hako.anilist.clientId in local.properties to sign in with AniList; paste a token instead."
        } else {
          null
        },
    )
  }
}
