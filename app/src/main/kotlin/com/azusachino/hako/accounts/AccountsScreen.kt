package com.azusachino.hako.accounts

import com.azusachino.hako.core.model.TrackerId
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-1 to AC-4 and AC-40: Settings → Accounts. Each tracker has one settings row: its name, the
 * name its `viewer` returned when signed in (or "Not signed in"), its actions, and the token field
 * it signs in with.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object AccountsScreen : Screen {
  data class State(
    val accounts: List<Account>,
    val aniListOAuth: AniListOAuth,
    val message: SignInMessage?,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /**
   * AC-1: [name] is the tracker's `viewer` answer; it is `null` while that tracker is signed out.
   *
   * AC-40: [tokenInput] is what the row's token field shows. The presenter owns it rather than the
   * composable, so a paste and a sign-in share one value and a unit test can read it.
   * [tokenPageUrl] is set where the tracker has a page to copy a token from — Hardcover only.
   */
  data class Account(
    val tracker: TrackerId,
    val name: String?,
    val tokenInput: String = "",
    val tokenPageUrl: String? = null,
  ) {
    val signedIn: Boolean
      get() = name != null
  }

  /**
   * AC-3: AniList's implicit grant needs the app's client id, which comes from gitignored
   * `local.properties`; without it the button is disabled and paste stays available.
   */
  data class AniListOAuth(
    val enabled: Boolean,
    val authorizeUrl: String?,
    val explanation: String?,
  )

  /** AC-2: what the screen says after a paste that did not become a signed-in account. */
  sealed interface SignInMessage {
    data class Rejected(val tracker: TrackerId) : SignInMessage

    data class CouldNotCheck(val tracker: TrackerId) : SignInMessage
  }

  sealed interface Event : CircuitUiEvent {
    /** AC-2: a sign-in attempt with whatever the row's field holds; `viewer` decides first. */
    data class SignInWithToken(val tracker: TrackerId, val token: String) : Event

    /** AC-40: the owner typed in the row's token field. */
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
