package com.azusachino.hako.settings.trackers

import com.azusachino.hako.core.model.TrackerId
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-49 and AC-3: Settings → Trackers. One row per tracker with its logo or initial and the
 * signed-in account name or *Sign in*; a signed-out row starts that tracker's sign-in, and a
 * signed-in row opens its sheet, where Sign out is. Bangumi and AniList sign in with the browser
 * only, so no row carries a token field except Hardcover's (AC-40).
 *
 * AC-51's import keeps its entry here until slice 27 turns this row into a per-tracker one.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object TrackersScreen : Screen {
  data class State(
    /** AC-49: one row per tracker, in the spec's order. */
    val rows: List<Row>,
    /** AC-49 and AC-40: the open sheet, or `null` when none is. */
    val sheet: Sheet?,
    /** AC-40: what Hardcover's token field holds while its sheet is open. */
    val tokenInput: String,
    val message: Message?,
    /**
     * AC-3 and AC-39: the browser URL for a tracker's OAuth, built when the owner taps, because
     * Bangumi's carries a fresh `state` per attempt. `null` means this build cannot sign that
     * tracker in with the browser and [Row.browserSignInBlocked] says why.
     */
    val browserAuthorizeUrl: (TrackerId) -> String?,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /**
   * AC-49: a tracker's row. [name] is the account name its `viewer` returned, or `null` while that
   * tracker is signed out and the row says *Sign in*.
   */
  data class Row(
    val tracker: TrackerId,
    val name: String?,
    /** AC-49: the initial the avatar carries while hako has no logo for this tracker. */
    val initial: Char,
    /** AC-3: this tracker signs in through the browser. */
    val browserSignIn: Boolean,
    /** AC-40: this tracker's row opens the token sheet instead; Hardcover only. */
    val takesToken: Boolean,
    /** AC-39: why the browser button is disabled, or `null` when it is live. */
    val browserSignInBlocked: String?,
  ) {
    val signedIn: Boolean
      get() = name != null

    /** AC-49: the row's supporting text: the account name, or *Sign in*. */
    val supporting: String
      get() = name ?: "Sign in"
  }

  /** AC-49: what a row opens once it is tapped, drawn as a sheet over the list. */
  sealed interface Sheet {
    /** AC-49: a signed-in row: its account name and Sign out. */
    data class Account(val tracker: TrackerId, val name: String) : Sheet

    /** AC-40: Hardcover's token, typed or pasted, and the page it is copied from. */
    data class Token(val tracker: TrackerId, val tokenPageUrl: String?) : Sheet
  }

  /** AC-2 and AC-39: what the list says after an attempt that did not become signed in. */
  sealed interface Message {
    data class Rejected(val tracker: TrackerId) : Message

    data class Mismatched(val tracker: TrackerId) : Message

    data class CouldNotCheck(val tracker: TrackerId) : Message

    /** AC-3: this build has no client id for that tracker, so the browser cannot be opened. */
    data class NotConfigured(val tracker: TrackerId) : Message
  }

  sealed interface Event : CircuitUiEvent {
    /**
     * AC-49: a row was tapped. The presenter opens the signed-in sheet, Hardcover's token sheet, or
     * — for a signed-out browser row — nothing, because the composable opens the authorize page.
     */
    data class Tap(val tracker: TrackerId) : Event

    /** AC-40: the owner typed in the token sheet's field. */
    data class EditToken(val text: String) : Event

    /**
     * AC-40: the clipboard's text as the composable read it; it fills the field and stops there.
     */
    data class PasteToken(val text: String) : Event

    /** AC-2: sign in with what the token sheet holds, checked by that tracker's `viewer` first. */
    data class SignInWithToken(val tracker: TrackerId) : Event

    /** AC-4: delete the stored token from the signed-in row's sheet. */
    data class SignOut(val tracker: TrackerId) : Event

    data object DismissSheet : Event

    /** AC-19 to AC-21: the Bangumi import, kept here until slice 27 moves it per tracker. */
    data object OpenImport : Event

    data object Back : Event
  }
}
