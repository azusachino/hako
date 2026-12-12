package com.azusachino.hako.accounts

import com.azusachino.hako.core.model.TrackerId
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-1 to AC-4: Settings → Accounts. Each tracker has one row: the name its `viewer` returned when
 * signed in, a token field, and a sign-out control.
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
   */
  data class Account(val tracker: TrackerId, val name: String?) {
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
    data class SignInWithToken(val tracker: TrackerId, val token: String) : Event

    data class SignOut(val tracker: TrackerId) : Event

    data object Back : Event
  }
}
