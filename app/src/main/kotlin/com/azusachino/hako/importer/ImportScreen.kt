package com.azusachino.hako.importer

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-19 to AC-21 from the screen's side: while [reading] is true the run is in progress and shows
 * `done / total`; afterwards [suggestions] are the AniList counterparts the owner may confirm, all
 * selected at first (select all is the bulk answer) and nothing linked until [Event.Confirm].
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object ImportScreen : Screen {
  data class State(
    val reading: Boolean,
    val done: Int,
    val total: Int,
    val created: Int,
    val suggestions: List<Row>,
    val message: String?,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /** AC-20: one imported item and the candidate offered for it. */
  data class Row(
    val itemId: String,
    val title: String,
    val candidateTitle: String,
    val selected: Boolean,
  )

  sealed interface Event : CircuitUiEvent {
    data class Toggle(val itemId: String) : Event

    data object SelectAll : Event

    data object SelectNone : Event

    /** AC-20: link the selected suggestions, and only those. */
    data object Confirm : Event

    data object Back : Event
  }
}
