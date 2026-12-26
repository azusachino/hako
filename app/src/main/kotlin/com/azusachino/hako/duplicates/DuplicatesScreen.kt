package com.azusachino.hako.duplicates

import com.azusachino.hako.core.sync.Duplicate
import com.azusachino.hako.data.DuplicateWork
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/** AC-87: the works the trackers' imports left as two items, merged only when the owner agrees. */
@CircuitSerializable(AppScope::class)
@Serializable
data object DuplicatesScreen : Screen {
  data class State(
    /** What the owner still uses first, completed works last; `null` until the first read. */
    val rows: List<Row>?,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /** A pair with a [Duplicate.Caution] starts unticked. */
  data class Row(val work: DuplicateWork, val ticked: Boolean)

  sealed interface Event : CircuitUiEvent {
    data class Toggle(val dropId: String) : Event

    data class Different(val work: DuplicateWork) : Event

    data object Merge : Event

    data object Back : Event
  }
}
