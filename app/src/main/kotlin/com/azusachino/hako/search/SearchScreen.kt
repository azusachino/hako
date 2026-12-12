package com.azusachino.hako.search

import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-28: the Search destination. It is a placeholder until slice 15, which owns AC-34's tracker
 * search; the shell already gives it its own back stack, so nothing else has to change.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object SearchScreen : Screen {
  data class State(val message: String) : CircuitUiState
}
