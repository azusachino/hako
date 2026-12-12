package com.azusachino.hako.home

import com.azusachino.hako.data.TrackedRow
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-9: the *in progress* list — the `current` items, each with its progress and a +1 control — and
 * the two ways out of it: add a title, or sign in to the trackers.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object HomeScreen : Screen {
  data class State(
    val title: String,
    val items: List<Row>,
    /** AC-14: a pull-to-refresh is running; the list itself updates when the merge lands. */
    val refreshing: Boolean,
    /** AC-22: how many pulled entries still wait in the inbox, shown on the button. */
    val inboxCount: Int,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /** AC-9: [progress] is `n / total` when the total is known, else `n`. */
  data class Row(
    val id: String,
    val title: String,
    val progress: String,
    val trackers: List<TrackedRow>,
  )

  sealed interface Event : CircuitUiEvent {
    /** AC-9 and rule 1: +1 lands locally at once. */
    data class Increment(val itemId: String) : Event

    /** AC-9 to AC-12: the item's detail, where status and progress are corrected. */
    data class OpenItem(val itemId: String) : Event

    /** AC-5 to AC-8: the add-and-link journey. */
    data object OpenAdd : Event

    /** AC-1 to AC-4: the accounts screen. */
    data object OpenAccounts : Event

    /** AC-19 to AC-21: import the owner's Bangumi collection. */
    data object OpenImport : Event

    /** AC-22: the inbox of pulled entries that match no link. */
    data object OpenInbox : Event

    /** AC-14: pull-to-refresh asks for a one-shot pull. */
    data object Refresh : Event
  }
}
