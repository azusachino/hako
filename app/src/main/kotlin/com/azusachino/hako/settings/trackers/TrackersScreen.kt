package com.azusachino.hako.settings.trackers

import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.importer.ImportEntry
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
 * AC-50: the first sign-in to Bangumi or AniList carries [State.offer], the one question about that
 * tracker's own collection, answered once and recorded. AC-51: *Import collection* sits in each of
 * their signed-in sheets, and runs the import on that tracker's collection.
 *
 * AC-72: every row also carries the plugin's `Enable` and *Pin in Global Search* toggles, written
 * through the settings store's `enabledPlugins` / `pinnedSearchPlugins`. A disabled plugin keeps
 * its row — sign-in included — while its pull, drain and search pause; its stored `Link` rows stay.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object TrackersScreen : Screen {
  data class State(
    /** AC-49: one row per tracker, in the spec's order. */
    val rows: List<Row>,
    /**
     * The list's first load has landed, so the rows may draw; before it the list renders nothing
     * under its title — no empty-list flash while the account reads run (the owner's
     * no-loading-flash rule, the same gate Collection's shelf and the Detail page carry).
     */
    val loaded: Boolean = false,
    /** AC-49 and AC-40: the open sheet, or `null` when none is. */
    val sheet: Sheet?,
    /**
     * AC-50: the first-sign-in offer while it waits for an answer, or `null` once it was answered
     * or when no sign-in owes one.
     */
    val offer: Offer?,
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
   * tracker is signed out or has not answered its name yet.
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
    /**
     * AC-72: the plugin's pull, drain and search run; off pauses them and keeps the `Link` rows.
     */
    val enabled: Boolean = true,
    /** AC-72 and AC-59: Global Search queries this plugin's catalogs. */
    val pinned: Boolean = true,
    /** AC-49: a token is stored and the tracker has not refused it. */
    val signedIn: Boolean = name != null,
  ) {
    /** AC-49: the row's supporting text: the account name, or *Sign in*. */
    val supporting: String
      get() = name ?: if (signedIn) "Signed in" else "Sign in"
  }

  /** AC-49: what a row opens once it is tapped, drawn as a sheet over the list. */
  sealed interface Sheet {
    /**
     * AC-49: a signed-in row: its account name and Sign out. AC-51: [canImport] puts *Import
     * collection* here, for a tracker whose own collection a run can read.
     */
    data class Account(
      val tracker: TrackerId,
      val name: String,
      val canImport: Boolean = false,
    ) : Sheet

    /**
     * AC-83 and AC-40: Hardcover's sign-in sheet. Browser OAuth is the primary action (disabled
     * with [browserSignInBlocked] naming `hako.hardcover.clientId` when absent); pasting a personal
     * access token stays as a secondary action until the owner's live check confirms OAuth.
     */
    data class Token(
      val tracker: TrackerId,
      val tokenPageUrl: String?,
      val browserSignInBlocked: String? = null,
    ) : Sheet
  }

  /**
   * AC-50: *Bring in your N titles from <tracker>?*, offered once after the first Bangumi or
   * AniList sign-in. [count] is that tracker's own collection's size, read before the question is
   * shown.
   */
  data class Offer(val tracker: TrackerId, val count: Int) {
    /** AC-50: the question, worded as the criterion states it. */
    val question: String
      get() = ImportEntry.question(tracker, count)
  }

  /** AC-2 and AC-39: what the list says after an attempt that did not become signed in. */
  sealed interface Message {
    data class Rejected(val tracker: TrackerId) : Message

    data class Mismatched(val tracker: TrackerId) : Message

    data class CouldNotCheck(val tracker: TrackerId) : Message

    /** AC-84: no browser is installed on the device to open the Auth Tab. */
    data class NoBrowser(val tracker: TrackerId) : Message

    /** AC-3: this build has no client id for that tracker, so the browser cannot be opened. */
    data class NotConfigured(val tracker: TrackerId) : Message

    /**
     * AC-50: the import could not start — the tracker whose collection it reads is signed out — so
     * nothing was recorded and the offer still stands.
     */
    data class CannotImport(val tracker: TrackerId) : Message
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

    /** AC-51: *Import collection* on a signed-in sheet, which runs that tracker's own import. */
    data class ImportCollection(val tracker: TrackerId) : Event

    /** AC-50: the owner accepted the offer, so the import runs with the best matches ticked. */
    data object AcceptOffer : Event

    /**
     * AC-50: the owner declined — by the button or by dismissing the question — so nothing is
     * imported and that tracker is never offered again.
     */
    data object DeclineOffer : Event

    /**
     * AC-72: the row's `Enable` toggle moved. Off pauses the plugin's pull, drain and search and
     * keeps its stored `Link` rows; on resumes them exactly as they were.
     */
    data class SetEnabled(val tracker: TrackerId, val enabled: Boolean) : Event

    /** AC-72: the row's *Pin in Global Search* toggle moved. */
    data class SetPinned(val tracker: TrackerId, val pinned: Boolean) : Event

    data object Back : Event
  }
}
