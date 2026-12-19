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
 * design.md §5.1, §5.2 and §14 slices 1–3: the Explore tab. The presenter pages
 * `BangumiTracker.trending` (unauthenticated, anime subjects) and the Ui draws §4's poster card — a
 * 0.65 cover with a w500 two-line title — showing the native name first, the owner's title
 * preference. A card opens exactly what a Global Search result opens today (the tracked item, or
 * the Add & Track sheet prefilled), so a card *is* a [SearchScreen.Row]: the same mapping, the same
 * flow, nothing copied. Search itself stays reachable from the shell's top bar on this tab (§5's
 * search glyph), not here. Slice 2 adds Kazumi's tag menu over `/v0/search/subjects`: a selected
 * tag swaps the grid's source to [Event.SelectTag]'s tagged read and titles the section with the
 * tag; *Popular* returns to trending. Slice 3 adds the weekly calendar above the grid (the lead's
 * placement: the grid loads more forever, so anything below it is unreachable) — one read of
 * `/p1/calendar`, a pill day selector defaulting to today, and one horizontal row of the selected
 * day's cards.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object ExploreScreen : Screen {
  data class State(
    /** The loaded cards, in the tracker's ranked order, one page after another. */
    val cards: List<SearchScreen.Row>,
    /** The tag the grid reads, or `null` for trending; the header title reads it too. */
    val selectedTag: String? = null,
    /** §5.2's weekly calendar, above the trending grid. */
    val calendar: Calendar = Calendar(),
    /** The first page is still out; the section header's 4dp bar covers this and load-more. */
    val loading: Boolean,
    /** A next page is out; the same bar. */
    val loadingMore: Boolean,
    /** §12: the first page failed and nothing is on screen, so the Retry state shows. */
    val failed: Boolean,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState {
    /**
     * §5.2's calendar section: the week's rows per Bangumi day key (`1` Monday .. `7` Sunday), the
     * day on screen, and the day the device says is today — selector labels and the default read
     * both. Rows are [SearchScreen.Row]s, so a calendar card opens the flow a search result opens,
     * and an absent day key reads as an empty day.
     */
    data class Calendar(
      val days: Map<Int, List<SearchScreen.Row>> = emptyMap(),
      val selectedDay: Int = 1,
      val today: Int = 1,
      /** The one `/p1/calendar` read is still out; the section's 4dp bar covers it. */
      val loading: Boolean = false,
      /** §12: the calendar read failed and nothing is on screen; its Retry is alone. */
      val failed: Boolean = false,
    )
  }

  sealed interface Event : CircuitUiEvent {
    /** §12: the error state's Retry reloads the first page of the source on screen. */
    data object Retry : Event

    /**
     * Kazumi's tag menu chose a tag — `null` for *Popular*, which returns to trending. A tag swap
     * restarts the grid: the source's first page, ranked by Bangumi's wiki rank.
     */
    data class SelectTag(val tag: String?) : Event

    /** §5.2: the day selector chose a Bangumi day key (`1` Monday .. `7` Sunday). */
    data class SelectDay(val day: Int) : Event

    /** §12: the calendar's own Retry reloads `/p1/calendar`; the trending grid stays up. */
    data object RetryCalendar : Event

    /** The grid reached about 200px from its end; the next page is asked for. */
    data object LoadMore : Event

    /**
     * A tapped card — trending's or the calendar day's — named by its (tracker, remote id), the key
     * two plugins answering the same id are told apart by, exactly as a search row's tap is.
     */
    data class Open(val tracker: TrackerId, val remoteId: String) : Event
  }
}
