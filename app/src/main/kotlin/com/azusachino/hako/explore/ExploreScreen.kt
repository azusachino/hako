package com.azusachino.hako.explore

import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.search.SearchScreen
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * design.md §5.1 and §14 slices 1–2: the Explore tab's Bangumi trending grid. The presenter pages
 * `BangumiTracker.trending` (unauthenticated, anime subjects) and the Ui draws §4's poster card — a
 * 0.65 cover with a w500 two-line title — showing the native name first, the owner's title
 * preference. A card opens exactly what a Global Search result opens today (the tracked item, or
 * the Add & Track sheet prefilled), so a card *is* a [SearchScreen.Row]: the same mapping, the same
 * flow, nothing copied. Search itself stays reachable from the shell's top bar on this tab (§5's
 * search glyph), not here. Slice 2 adds Kazumi's tag menu over `/v0/search/subjects`: a selected
 * tag swaps the grid's source to [Event.SelectTag]'s tagged read and titles the section with the
 * tag; *Popular* returns to trending.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object ExploreScreen : Screen {
  data class State(
    /** The loaded cards, in the tracker's ranked order, one page after another. */
    val cards: List<SearchScreen.Row>,
    /** The tag the grid reads, or `null` for trending; the header title reads it too. */
    val selectedTag: String? = null,
    /** The first page is still out; the section header's 4dp bar covers this and load-more. */
    val loading: Boolean,
    /** A next page is out; the same bar. */
    val loadingMore: Boolean,
    /** §12: the first page failed and nothing is on screen, so the Retry state shows. */
    val failed: Boolean,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  sealed interface Event : CircuitUiEvent {
    /** §12: the error state's Retry reloads the first page of the source on screen. */
    data object Retry : Event

    /**
     * Kazumi's tag menu chose a tag — `null` for *Popular*, which returns to trending. A tag swap
     * restarts the grid: the source's first page, ranked by Bangumi's wiki rank.
     */
    data class SelectTag(val tag: String?) : Event

    /** The grid reached about 200px from its end; the next page is asked for. */
    data object LoadMore : Event

    /**
     * A tapped card, named by its (tracker, remote id) — the key two plugins answering the same id
     * are told apart by, exactly as a search row's tap is.
     */
    data class Open(val tracker: TrackerId, val remoteId: String) : Event
  }
}
