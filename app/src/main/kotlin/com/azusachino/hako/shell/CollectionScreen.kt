package com.azusachino.hako.shell

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.PeriodFilter
import com.azusachino.hako.core.model.Status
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
 * AC-65 and AC-66's full shelf, the shell's Collection tab. The presenter (in `collection/`) reads
 * [com.azusachino.hako.data.HakoRepository.library] and the settings store's `collectionTab`,
 * `sortOrder` and `collectionViewMode` keys; the tab, the kind filter and the query are the
 * screen's own view state and are never stored, while the chosen sort writes the store (AC-92).
 * Slice 5's delegation to the home grid is gone.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object CollectionScreen : Screen {
  data class State(
    /** AC-65: the status pill tab the shelf shows, `All` first. */
    val tab: CollectionTab,
    /** AC-65: the kind the shelf is narrowed to, or `null` for *All*. */
    val kind: Kind?,
    /** AC-65: the inline search's text, matched against the title and every `Titles` language. */
    val query: String,
    /** AC-65: the shelf's order — *Last updated* by `Item.updatedAt`, *Title*, or *Progress*. */
    val sort: SortOrder,
    /** AC-66: the clean-cover poster grid or the tonal list tiles, persisted in DataStore. */
    val viewMode: CollectionViewMode,
    /** AC-47 and AC-89: the grid's density, read from the settings store. */
    val gridSize: GridSize = GridSize.COMFORTABLE,
    /** AC-47 and AC-89: whether grid cards draw their progress, read from the settings store. */
    val progressBadges: Boolean = true,
    /** AC-89: whether the *All* tab lets completed works back in for this visit. */
    val showCompleted: Boolean = false,
    /**
     * AC-96: the release period chosen on the shelf, or `null` for *Any time* — a year, one of its
     * seasons, or *No date*. It lasts for the visit only.
     */
    val period: PeriodFilter? = null,
    /** AC-96: the years that exist in the library under the chosen kind, newest first. */
    val years: List<Int> = emptyList(),
    /** AC-96: some work under the chosen kind carries no release date, so *No date* is offered. */
    val hasUndated: Boolean = false,
    /**
     * AC-96: the shelf is empty only because of [period] — clearing it would draw works in the
     * current tab, kind and search — so the empty state says so and offers to clear the period.
     */
    val emptyByPeriod: Boolean = false,
    /**
     * AC-89 and AC-96: completed works inside the chosen [period] that match the current *All*
     * search while they are hidden, so an empty result can say they exist and offer to show them.
     */
    val hiddenCompletedMatches: Int = 0,
    /**
     * AC-96: the shelf is empty, and only showing completed works *and* clearing [period] would
     * draw a work, so the empty state says so and offers both actions.
     */
    val needsShowCompletedAndClearPeriod: Boolean = false,
    /**
     * AC-65: how many items each pill tab holds under the current [kind], so a count is never a
     * promise the tab does not keep once tapped.
     */
    val counts: Map<CollectionTab, Int>,
    /** AC-65: the visible entries — the tab's, the kind's, the query's, in [sort] order. */
    val entries: List<Entry>,
    /** AC-38: a pull-to-refresh is running; the shelf updates when the merge lands. */
    val refreshing: Boolean,
    /**
     * The library's first emission has landed, so an empty shelf is the truth and may draw its
     * empty state; before it, the shelf is unknown and draws nothing — the owner's
     * return-to-Collection ghost (review of 2026-12-20) was the pre-load frame reading as "Nothing
     * on the shelf yet". Defaults true, so a state built by hand reads as settled.
     */
    val loaded: Boolean = true,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState {
    /** The library holds nothing at all, so the empty state can offer the way to start one. */
    val emptyLibrary: Boolean
      get() = counts[CollectionTab.ALL] == 0
  }

  /** AC-65: one entry on the shelf, drawn as a poster card or a list tile. */
  data class Entry(
    val id: String,
    /** AC-9: the title the app owns. */
    val title: String,
    /** AC-29: the cover a link confirmed, or `null` and the entry draws its placeholder. */
    val coverUrl: String?,
    val kind: Kind,
    val status: Status,
    /** AC-9: `n / total` when the total is known, else `n`. */
    val progress: Int,
    val progressLabel: String,
  )

  sealed interface Event : CircuitUiEvent {
    /** AC-65: a status pill tab was tapped. */
    data class SelectTab(val tab: CollectionTab) : Event

    /** AC-65: a kind chip was tapped; `null` is *All*. */
    data class SelectKind(val kind: Kind?) : Event

    /** AC-65: the inline search's text changed. */
    data class Query(val text: String) : Event

    /** AC-65 and AC-92: a sort order was picked from the menu; the choice is stored. */
    data class SelectSort(val sort: SortOrder) : Event

    /** AC-66: a side of the Grid/List toggle was tapped; the choice is stored. */
    data class SelectView(val mode: CollectionViewMode) : Event

    /** AC-47 and AC-89: a grid size was picked from the shelf's display menu; stored. */
    data class SelectGridSize(val gridSize: GridSize) : Event

    /** AC-47 and AC-89: progress badges were toggled from the shelf's display menu; stored. */
    data class SetProgressBadges(val enabled: Boolean) : Event

    /** AC-89: *Show completed* was toggled on the shelf for this visit. */
    data class SetShowCompleted(val show: Boolean) : Event

    /**
     * AC-96: the period menu chose a year, a season or *No date*, or `null` for *Any time*; the
     * period chip's clear emits `null` too. The choice lasts for the visit only.
     */
    data class SelectPeriod(val period: PeriodFilter?) : Event

    /** AC-57 and AC-63: an entry opens the item's own screen. */
    data class OpenItem(val itemId: String) : Event

    /** US-4: an entry's status changed inline, from the card's or tile's menu. */
    data class SetStatus(val itemId: String, val status: Status) : Event

    /** AC-38: pull-to-refresh asks for a one-shot pull. */
    data object Refresh : Event
  }
}
