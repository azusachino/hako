package com.azusachino.hako.home

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.triage.TriageSheet
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-62's active desk: one tonal card per `CURRENT` item, newest edit first, with the ways to log —
 * `+1`, the keypad sheet for an exact page, `Finish` — and AC-69's triage banner above the cards
 * while pulled entries wait in the inbox. The shell's own flat top bar titles the tab, so this
 * screen draws no bar of its own; the empty desk's two ways out switch to the Explore and
 * Collection tabs rather than pushing their screens above Home.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object HomeScreen : Screen {
  data class State(
    /** AC-62: the visible cards, one per `CURRENT` item, ordered by `updatedAt` descending. */
    val cards: List<Card>,
    /**
     * AC-69: how many pulled entries still wait in the inbox. The banner shows only while this is
     * above zero; `Review` opens the [TriageSheet] whose state rides beside it.
     */
    val inboxCount: Int,
    /** AC-69: the open triage entries and their answers, drawn when the banner's `Review` opens. */
    val triage: TriageSheet.State?,
    /** AC-14 and AC-38: a pull-to-refresh is running; the desk updates when the merge lands. */
    val refreshing: Boolean,
    /**
     * The library's first emission has landed, so an empty desk is the truth and may draw its empty
     * state; before it the desk is unknown and draws nothing — never "Nothing in progress" over a
     * load in flight (the pullstall report of 2026-12-20; the same gate Collection's `loaded`
     * holds). Defaults true, so a state built by hand reads as settled.
     */
    val loaded: Boolean = true,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /** AC-62: one card on the desk. */
  data class Card(
    val id: String,
    /** AC-9: the title the app owns. */
    val title: String,
    /** AC-58: the cover the app owns, or `null` and the card draws its placeholder. */
    val coverUrl: String?,
    /** AC-62: the kind, which names the unit `+1` logs and the keypad edits. */
    val kind: Kind,
    /** AC-9: the progress as a number, so the snackbar can say what the last one logged. */
    val progress: Int,
    /** AC-62: the known total, if any — `Finish` reads it, the progress bar draws against it. */
    val total: Int?,
    /** AC-9: `n / total` when the total is known, else `n`; tapping it opens the keypad sheet. */
    val progressLabel: String,
    /** AC-12 and AC-37: a link owes a write or failed, so the card shows the warning dot. */
    val needsAttention: Boolean,
    /** AC-85: Bangumi's weekly calendar lists this anime's linked subject for today. */
    val airingToday: Boolean = false,
  )

  sealed interface Event : CircuitUiEvent {
    /** AC-62 and rule 1: `+1` lands locally at once, from the card's tonal pill. */
    data class Increment(val itemId: String) : Event

    /** AC-62: the keypad sheet set an exact progress, which logs like any page edit. */
    data class SetPage(val itemId: String, val page: Int) : Event

    /** AC-62: `Finish` sets `COMPLETED` and `progress = total ?: progress`. */
    data class Finish(val itemId: String) : Event

    /**
     * Rule 13: the snackbar's `Undo` reverts the last log — item, outbox and its `activity_log`
     * row.
     */
    data class Undo(val itemId: String) : Event

    /** AC-63: a card opens the item's own screen. */
    data class OpenItem(val itemId: String) : Event

    /**
     * US-1 and AC-57: the empty desk's *Search to Add* switches to the Explore tab and opens Global
     * Search on it — the same push the tab's top-bar search glyph makes (design.md §5.1).
     */
    data object OpenSearch : Event

    /** US-1 and AC-57: the empty desk's *Browse Collection* switches to the Collection tab. */
    data object OpenCollection : Event

    /** AC-14 and AC-38: pull-to-refresh asks for a one-shot pull. */
    data object Refresh : Event

    /** AC-85: Home returned to the foreground; recompute today's weekday against the clock. */
    data object Resumed : Event
  }
}
