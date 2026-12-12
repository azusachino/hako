package com.azusachino.hako.search

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-34: the Search tab. One tracker at a time is searched for the chosen kind, and the answer is a
 * list of cover rows; a result opens [com.azusachino.hako.add.AddScreen] already filled with that
 * pick. Opening a result that is already tracked needs a repository lookup this slice does not
 * have, so every result goes to the add flow, where the existing journey takes over.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object SearchScreen : Screen {
  data class State(
    val kind: Kind,
    /** AC-8's rule, reused: only the trackers this kind allows can be chosen. */
    val sources: List<TrackerId>,
    val source: TrackerId,
    val query: String,
    val results: List<Row>,
    /** A tracker call is running; the previous rows stay until it answers. */
    val loading: Boolean,
    /** A search has answered for this query, so an empty [results] means "No results". */
    val searched: Boolean,
    val message: String?,
    /** AC-1: the chosen tracker has no token, so the screen offers the way to Accounts instead. */
    val signedOut: Boolean,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /**
   * AC-34's row. [title] is the headline — the name in the owner's language when the tracker sent
   * one (AC-26) — and [originalTitle] the original name under it, when it differs. [pickTitle] is
   * the name the add flow records for the item, which stays the pick's own name (AC-9), exactly as
   * a pick made inside the add flow would.
   */
  data class Row(
    val tracker: TrackerId,
    val remoteId: String,
    val kind: Kind,
    val title: String,
    val originalTitle: String?,
    val pickTitle: String,
    val coverUrl: String?,
  )

  sealed interface Event : CircuitUiEvent {
    data class ChooseKind(val kind: Kind) : Event

    /** AC-34: the tracker searched; only the kind's own trackers are offered. */
    data class ChooseSource(val tracker: TrackerId) : Event

    data class ChangeQuery(val query: String) : Event

    /** The search IME action, or the search button. */
    data object Search : Event

    /** AC-34: the result's add flow, already filled with this pick. */
    data class Open(val remoteId: String) : Event

    /** AC-1 to AC-4: the way out of a signed-out tracker. */
    data object OpenAccounts : Event
  }
}
