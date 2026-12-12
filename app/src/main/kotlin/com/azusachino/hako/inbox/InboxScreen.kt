package com.azusachino.hako.inbox

import com.azusachino.hako.core.model.TrackerId
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-22: the entries a pull found in an AniList or Hardcover collection that match no link, each
 * with its three answers — [Event.Link] it to one of the owner's items, [Event.MakeItem] it into a
 * new one, or [Event.Ignore] it for good.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object InboxScreen : Screen {
  data class State(
    val entries: List<Row>,
    val message: String?,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /** AC-22: [targets] are the items this entry could be linked to, by the kind's own trackers. */
  data class Row(
    val tracker: TrackerId,
    val remoteId: String,
    val label: String,
    val detail: String,
    val targets: List<Target>,
  )

  data class Target(val itemId: String, val title: String)

  sealed interface Event : CircuitUiEvent {
    data class Link(val tracker: TrackerId, val remoteId: String, val itemId: String) : Event

    data class MakeItem(val tracker: TrackerId, val remoteId: String) : Event

    /** AC-22: ignored entries are not offered again by the next pull. */
    data class Ignore(val tracker: TrackerId, val remoteId: String) : Event

    data object Back : Event
  }
}
