package com.azusachino.hako.finished

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/** AC-88: works still marked current at their known total, completed only when the owner agrees. */
@CircuitSerializable(AppScope::class)
@Serializable
data object FinishedScreen : Screen {
  data class State(
    /** By title; `null` until the first read. */
    val rows: List<Row>?,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  data class Row(
    val id: String,
    val title: String,
    val coverUrl: String?,
    val progressLabel: String,
    val ticked: Boolean = true,
  )

  sealed interface Event : CircuitUiEvent {
    data class Toggle(val itemId: String) : Event

    data object Complete : Event

    data object Back : Event
  }
}
