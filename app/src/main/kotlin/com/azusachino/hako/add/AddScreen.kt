package com.azusachino.hako.add

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-60: the Add & Track modal sheet. It is always opened with a [prefill] — the search result or
 * related work the owner tapped — and suggests that pick's counterparts on every *other* enabled,
 * signed-in plugin that supports the kind, each via `bestMatch` with 1-tap `Confirm`, `Change` (an
 * inline re-search on that plugin) or `Skip`, across 0, 1 or N plugins. `Add to Collection` and
 * `Mark Finished` then save the item and its confirmed links in one step (AC-61), idempotent on an
 * already-tracked work. The plain [AddScreen] with no prefill is the transitional no-pick answer:
 * it points at Global Search, where adding starts in v0.3.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data class AddScreen(val prefill: Prefill? = null) : Screen {

  /**
   * AC-59 and AC-60: one search result, as much of it as the sheet needs to start on it. [title] is
   * the pick's own name, which is the item's title (AC-9), exactly as a pick made inside this flow.
   * [original] is the pick's original-language name when the search knew one — the name the
   * counterpart side is more likely to hold, which the sheet's `queryFor` prefers for a Bangumi
   * pick before its Chinese display title.
   */
  @Serializable
  data class Prefill(
    val tracker: TrackerId,
    val remoteId: String,
    val kind: Kind,
    val title: String,
    val original: String? = null,
    val coverUrl: String? = null,
    /** The total the search result carried, before the pick's facts answer. */
    val total: Int? = null,
    /**
     * AC-58: the pick's names per language, so the item stores its own titles instead of only the
     * row's flattened list. `null` when the opener had none — the item then keeps what it has.
     */
    val names: Names? = null,
  ) {
    /** The four names as the item stores them; a field the tracker sent stays `null` until sent. */
    @Serializable
    data class Names(
      val original: String? = null,
      val localized: String? = null,
      val romaji: String? = null,
      val english: String? = null,
    )
  }

  data class State(
    val kind: Kind,
    /** The pick the sheet was opened on; `null` only in the no-prefill transitional answer. */
    val picked: Row?,
    /** The pick's hydrated total (a book's page count), or what its search result carried. */
    val total: Int?,
    /** One row per other enabled, signed-in plugin supporting [kind] — 0, 1 or N of them. */
    val counterparts: List<Counterpart>,
    /** The prefill's facts and suggestion searches are still out. */
    val loading: Boolean,
    /** The 1-step save is running; the buttons wait for it. */
    val saving: Boolean,
    val message: String?,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /** One candidate as a row; [selected] marks AC-36's pre-selected best match. */
  data class Row(
    val tracker: TrackerId,
    val remoteId: String,
    val title: String,
    val alternateTitle: String?,
    val total: Int? = null,
    /** AC-26: the cover the tracker sent, shown beside the names. */
    val coverUrl: String? = null,
    /** AC-26: every name the tracker holds for this work, each one once. */
    val titles: List<String> = emptyList(),
    val selected: Boolean = false,
    /** The form the tracker names (`TV`, `Light novel`) and the year it started, when known. */
    val format: String? = null,
    val year: Int? = null,
  )

  /**
   * AC-60: one other plugin's suggestion set — the query it was asked by, its candidates with the
   * best match pre-selected, and its own search state, so one plugin's failure is its row's only.
   */
  data class Counterpart(
    val plugin: TrackerId,
    val query: String,
    val candidates: List<Row>,
    /**
     * The confirmed candidate's id, pre-selected by `bestMatch`; `null` with no confident match.
     */
    val selected: String?,
    val searching: Boolean,
    val message: String?,
  )

  sealed interface Event : CircuitUiEvent {
    /** AC-60: confirm this plugin's candidate — it becomes a link on save. */
    data class Confirm(val plugin: TrackerId, val remoteId: String) : Event

    /** AC-60: link nothing on this plugin; the row goes. */
    data class Skip(val plugin: TrackerId) : Event

    /** AC-60's Change: the query this plugin's inline search is asked by next. */
    data class ChangeQuery(val plugin: TrackerId, val query: String) : Event

    /** AC-60's Change: re-search this plugin alone, by [ChangeQuery]'s query. */
    data class SearchCounterpart(val plugin: TrackerId) : Event

    /** AC-61: save in one step, `CURRENT`, progress starting at 0. */
    data object AddToCollection : Event

    /** AC-61: save in one step, `COMPLETED` (`progress = total ?: 0`). */
    data object MarkFinished : Event

    data object Close : Event
  }
}
