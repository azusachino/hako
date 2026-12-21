package com.azusachino.hako.search

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-59: Global Search, searching as the owner types (design.md §5.4): an edit to the query — or a
 * kind change — restarts a 400 ms quiet window, and the settled query asks *every* enabled, pinned
 * [TrackerPlugin] that supports the chosen kind concurrently — each plugin's answer lands as its
 * rows finish, so a slow or failing plugin costs only its own answer, and a keystroke stream asks
 * the trackers (AniList rate-limits) only once. The IME search action asks at once, without the
 * wait, and never repeats the query already in flight or done; a recent query is recorded only on
 * that submit or on a result's tap. Signed-out Bangumi and AniList are asked all the same (the
 * caller hands the blank token their public endpoints expect); an auth-gated signed-out plugin is
 * not asked and is named in [signedOut]. A result the collection already links is badged `In
 * Collection` and opens [com.azusachino.hako.item.ItemScreen]; an untracked one opens
 * [com.azusachino.hako.item.WorkScreen] — the work's own page, whose *Add to tracking* opens the
 * pre-filled sheet. Pre-search, the screen shows [recents] and *Create local item*, which writes a
 * 0-link item and stays here. This screen is the root of the shell's Explore tab (AC-57), so the
 * shell's top bar titles it and it draws no bar of its own.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object SearchScreen : Screen {
  data class State(
    val kind: Kind,
    /** The enabled, pinned plugins that support [kind] — the registry answers, not a hard list. */
    val pinned: List<TrackerId>,
    val query: String,
    val recents: List<String>,
    val results: List<Row>,
    /** One entry per plugin whose search failed; every other plugin's rows are unaffected. */
    val failures: Map<TrackerId, String>,
    /** Auth-gated pinned plugins with no token, which were therefore not asked. */
    val signedOut: List<TrackerId>,
    /** At least one plugin's answer is still out. */
    val searching: Boolean,
    /** Every plugin answered for this query, so an empty [results] means "No results". */
    val searched: Boolean,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /**
   * One result as a row. [title] is the headline — the native name first, the owner's title
   * preference, falling back through the tracker's other names (AC-26) — and [originalTitle] the
   * localized one under it, when it differs. [pickTitle] is the name the Add & Track sheet records
   * for the item (AC-9), and [titles] the names per language the item stores as its own (AC-58).
   * [inCollection] badges a result the collection already links, with [itemId] naming the item it
   * opens.
   */
  data class Row(
    val tracker: TrackerId,
    val remoteId: String,
    val kind: Kind,
    val title: String,
    val originalTitle: String?,
    val pickTitle: String,
    val coverUrl: String?,
    val total: Int? = null,
    /** AC-58: the candidate's names per language, carried whole onto the item. */
    val titles: Titles = Titles(),
    val inCollection: Boolean = false,
    val itemId: String? = null,
  )

  sealed interface Event : CircuitUiEvent {
    data class ChooseKind(val kind: Kind) : Event

    /**
     * One edit of the query; the presenter debounces the stream and searches as the owner types.
     */
    data class ChangeQuery(val query: String) : Event

    /**
     * The search IME action: the trackers are asked at once, with no debounce, and a query already
     * in flight or answered is not asked again. Records the query as a recent.
     */
    data object Search : Event

    /**
     * A tapped result: the item when it is in the collection, the work's own page otherwise. The
     * row is named by its (tracker, remote id) — two plugins can answer the same id, and the tap
     * must open the tapped row's plugin, not the first row that carries the id. Records the query
     * as a recent: a tapped result is a search that proved itself.
     */
    data class Open(val tracker: TrackerId, val remoteId: String) : Event

    data class RemoveRecent(val query: String) : Event

    data object ClearRecents : Event

    /**
     * AC-59: a manual title for an offline or unlisted work — one 0-link item, written at once. The
     * search stays where it is: it is the Explore tab's root, and a pop there is the system back.
     */
    data class CreateLocalItem(val title: String, val total: Int?, val status: Status) : Event
  }
}
