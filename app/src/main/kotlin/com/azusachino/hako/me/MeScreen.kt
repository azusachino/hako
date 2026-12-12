package com.azusachino.hako.me

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-28: the Me destination — the settings that are not a library view. It holds the two screens
 * that already existed, Accounts (AC-1 to AC-4) and Import from Bangumi (AC-19 to AC-21), one tap
 * away instead of a button row on the list.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object MeScreen : Screen {
  data class State(val eventSink: (Event) -> Unit) : CircuitUiState

  sealed interface Event : CircuitUiEvent {
    /** AC-1 to AC-4: the accounts screen, where each tracker is signed in or out. */
    data object OpenAccounts : Event

    /** AC-19 to AC-21: import the owner's Bangumi collection. */
    data object OpenImport : Event
  }
}
