package com.azusachino.hako.settings.collection

import com.azusachino.hako.settings.CollectionTab
import com.azusachino.hako.settings.CollectionViewMode
import com.azusachino.hako.settings.GridSize
import com.azusachino.hako.settings.SortOrder
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-73: Settings → Collection — the tab it opens on (`All` first), the Grid/List view, the grid
 * size, the sort order and progress badges, read from and written to the settings store. The
 * [State] carries the five values the screen draws and an [Event] per change; the Collection
 * collects the same `Flow`, so a change here reaches it without a restart and a cold start opens on
 * what was stored.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object CollectionSettingsScreen : Screen {
  data class State(
    /** AC-73: the tab the Collection opens on, `All` the default. */
    val collectionTab: CollectionTab,
    /** AC-73: the Collection as a poster grid or a list of tonal tiles. */
    val viewMode: CollectionViewMode,
    /**
     * AC-47: compact, comfortable or large, which the Collection reads as its minimum cell width.
     */
    val gridSize: GridSize,
    /** AC-47: the Collection's item order. */
    val sortOrder: SortOrder,
    /** AC-47: whether a card draws its progress badge. */
    val progressBadges: Boolean,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  sealed interface Event : CircuitUiEvent {
    /** AC-73: the tab the Collection opens on, `All` selectable as the default. */
    data class SetCollectionTab(val collectionTab: CollectionTab) : Event

    /** AC-73: the Collection's Grid/List view. */
    data class SetViewMode(val viewMode: CollectionViewMode) : Event

    /** AC-47: how dense the grid is. */
    data class SetGridSize(val gridSize: GridSize) : Event

    /** AC-47: the Collection's item order. */
    data class SetSortOrder(val sortOrder: SortOrder) : Event

    /** AC-47: draw progress badges on the grid's cards, or stop drawing them. */
    data class SetProgressBadges(val progressBadges: Boolean) : Event

    data object Back : Event
  }
}
