package com.azusachino.hako.accounts

import com.azusachino.hako.core.model.TrackerId
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-1 to AC-4 and AC-40: Settings → Accounts. Each tracker has one row: its name, the name its
 * `viewer` returned when signed in (or "Not signed in"), its actions, and — for Hardcover only —
 * the token field it signs in with.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object AccountsScreen : Screen {
  data class State(
    val accounts: List<Account>,
    /**
     * AC-3 and AC-39: the browser URL for a tracker's OAuth, built when the owner taps. Bangumi's
     * carries a fresh `state` per attempt, so it cannot be a value the state holds; `null` means
     * the button is disabled and [Account.browserSignInBlocked] says why.
     */
    val browserAuthorizeUrl: (TrackerId) -> String?,
    val message: SignInMessage?,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /**
   * AC-1: [name] is the tracker's `viewer` answer; it is `null` while that tracker is signed out.
   *
   * AC-3 and AC-40: [tokenField] is set for the one tracker that still takes a pasted token —
   * Hardcover — and [tokenInput] is what its field holds. Bangumi and AniList sign in through the
   * browser only, so their rows carry no token field and keep no text. [tokenPageUrl] is set where
   * that token is copied from, which is Hardcover's page.
   */
  data class Account(
    val tracker: TrackerId,
    val name: String?,
    val tokenField: Boolean = false,
    val tokenInput: String = "",
    val tokenPageUrl: String? = null,
    /**
     * AC-3 and AC-39: this tracker signs in through the browser — AniList through its implicit
     * grant, Bangumi through the authorization code grant — so its row carries that button.
     */
    val browserSignIn: Boolean = false,
    /**
     * AC-39: why the browser button is disabled, which is a missing client id or secret in
     * gitignored `local.properties`. AC-3 leaves the browser as Bangumi's and AniList's only way
     * in, so a build without that id cannot sign either of them in.
     */
    val browserSignInBlocked: String? = null,
  ) {
    val signedIn: Boolean
      get() = name != null
  }

  /**
   * AC-2: what the screen says after a paste or a redirect that did not become a signed-in account.
   */
  sealed interface SignInMessage {
    data class Rejected(val tracker: TrackerId) : SignInMessage

    /** AC-39: a redirect without the `state` this app generated, or without a code. */
    data class Mismatched(val tracker: TrackerId) : SignInMessage

    data class CouldNotCheck(val tracker: TrackerId) : SignInMessage

    /** AC-84: no browser is installed on the device to open the Auth Tab. */
    data class NoBrowser(val tracker: TrackerId) : SignInMessage
  }

  sealed interface Event : CircuitUiEvent {
    /** AC-2: a sign-in attempt with whatever the row's field holds; `viewer` decides first. */
    data class SignInWithToken(val tracker: TrackerId, val token: String) : Event

    /** AC-40: the owner typed in Hardcover's token field. */
    data class EditToken(val tracker: TrackerId, val text: String) : Event

    /**
     * AC-40: the clipboard's text as the screen read it with Compose's clipboard API. The presenter
     * trims it and fills the field; it never signs in by itself.
     */
    data class PasteToken(val tracker: TrackerId, val text: String) : Event

    data class SignOut(val tracker: TrackerId) : Event

    data object Back : Event
  }
}

/**
 * AC-40: Hardcover's token page, where the owner copies the token that it pastes here. Hardcover's
 * docs send the reader to the account settings page and its Hardcover API link
 * (<https://docs.hardcover.app/api/getting-started/>, "Getting an API Key", read 2026-12-13), and
 * the same page's infrastructure table names this address as the Account API Settings page.
 */
const val HARDCOVER_TOKEN_PAGE: String = "https://hardcover.app/account/api"
