package com.azusachino.hako.home

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.settings.GridSize
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-29 and AC-30: the Library as a cover grid — one card per item in the selected status tab,
 * narrowed by the kind filter — and the ways out of it: add a title, or reach the inbox. AC-51: it
 * carries no import control; a collection is brought in from Settings → Trackers.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object HomeScreen : Screen {
  data class State(
    /** AC-30: the status tab whose items the grid shows. */
    val status: Status,
    /** AC-30: the kind the grid is narrowed to, or `null` for *All*. */
    val kind: Kind?,
    /** AC-47: the grid's density, which the screen draws as its minimum cell width. */
    val gridSize: GridSize,
    /** AC-47: whether a card draws its progress badge, off when the owner turned badges off. */
    val progressBadges: Boolean,
    /**
     * AC-30: how many items each tab holds under the current [kind]. A count is what tapping that
     * tab shows, so the tabs keep saying the same thing after a kind is chosen.
     */
    val counts: Map<Status, Int>,
    /** AC-29: the visible cards, one per item in [status] and [kind]. */
    val cards: List<Card>,
    /** AC-29: no item at all, so the empty state offers both ways to start a library. */
    val emptyLibrary: Boolean,
    /** AC-14 and AC-38: a pull-to-refresh is running; the grid updates when the merge lands. */
    val refreshing: Boolean,
    /** AC-22: how many pulled entries still wait in the inbox. */
    val inboxCount: Int,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /** AC-29: one cover in the grid. */
  data class Card(
    val id: String,
    /** AC-9: the title the app owns, over the cover. */
    val title: String,
    /** AC-29: the cover a link confirmed, or `null` and the card draws its placeholder. */
    val coverUrl: String?,
    /** AC-29: the kind, which names the unit the long-press logs. */
    val kind: Kind,
    /** AC-9: the progress as a number, so a long-press can say what the next one is. */
    val progress: Int,
    /** AC-9: `n / total` when the total is known, else `n`. */
    val progressLabel: String,
    /** AC-12 and AC-37: a link owes a write or failed, so the card shows the warning dot. */
    val needsAttention: Boolean,
  )

  sealed interface Event : CircuitUiEvent {
    /** AC-30: a status tab was tapped. */
    data class SelectStatus(val status: Status) : Event

    /** AC-30: a kind chip was tapped; `null` is *All*. */
    data class SelectKind(val kind: Kind?) : Event

    /** AC-9 and rule 1: +1 lands locally at once, from a card's long-press. */
    data class Increment(val itemId: String) : Event

    /** AC-9 to AC-12: the item's detail, where status and progress are corrected. */
    data class OpenItem(val itemId: String) : Event

    /** AC-5 to AC-8: the add-and-link journey. */
    data object OpenAdd : Event

    /** AC-1 to AC-4: the accounts screen. */
    data object OpenAccounts : Event

    /** AC-22: the inbox of pulled entries that match no link. */
    data object OpenInbox : Event

    /** AC-14 and AC-38: pull-to-refresh asks for a one-shot pull. */
    data object Refresh : Event
  }
}
