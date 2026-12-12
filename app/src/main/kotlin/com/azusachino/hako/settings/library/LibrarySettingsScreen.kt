package com.azusachino.hako.settings.library

import com.azusachino.hako.settings.GridSize
import com.azusachino.hako.settings.LibraryTab
import com.azusachino.hako.settings.SortOrder
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-47: Settings → Library — the grid size, the tab the Library opens on, the sort order and
 * progress badges, read from and written to the settings store. The [State] carries the four values
 * the screen draws and an [Event] per change; the Library collects the same `Flow`, so a change
 * here reaches it without a restart and a cold start opens on what was stored.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object LibrarySettingsScreen : Screen {
  data class State(
    /** AC-47: compact, comfortable or large, which the Library reads as its minimum cell width. */
    val gridSize: GridSize,
    /** AC-47: the status tab the Library opens on. */
    val libraryTab: LibraryTab,
    /** AC-47: the Library's item order. */
    val sortOrder: SortOrder,
    /** AC-47: whether a card draws its progress badge. */
    val progressBadges: Boolean,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  sealed interface Event : CircuitUiEvent {
    /** AC-47: how dense the grid is. */
    data class SetGridSize(val gridSize: GridSize) : Event

    /** AC-47: the tab the Library opens on. */
    data class SetLibraryTab(val libraryTab: LibraryTab) : Event

    /** AC-47: the Library's item order. */
    data class SetSortOrder(val sortOrder: SortOrder) : Event

    /** AC-47: draw progress badges on the grid's cards, or stop drawing them. */
    data class SetProgressBadges(val progressBadges: Boolean) : Event

    data object Back : Event
  }
}
