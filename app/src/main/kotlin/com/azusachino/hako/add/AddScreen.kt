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
 * AC-5 to AC-8. With [itemId] `null` it is the add journey: pick a kind, search one tracker, pick a
 * result, then confirm or skip the other side's suggestion. With an [itemId] it is that item's
 * links: re-search one, remove one, and set an anime link's episode offset (rule 11: removing a
 * link changes no tracker).
 *
 * [prefill] is AC-34's way in: the Search tab hands over the result the owner tapped, so the
 * journey starts at the counterpart step with that pick already chosen instead of asking for a
 * search the owner just made. `null` is the plain add journey every existing caller gets.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data class AddScreen(val itemId: String? = null, val prefill: Prefill? = null) : Screen {
  val editing: Boolean
    get() = itemId != null

  /**
   * AC-34: one search result, as much of it as the add journey needs to start on it. [title] is the
   * pick's own name, which is the item's title (AC-9), exactly as a pick made inside this flow.
   */
  @Serializable
  data class Prefill(
    val tracker: TrackerId,
    val remoteId: String,
    val kind: Kind,
    val title: String,
  )

  data class State(
    val kind: Kind,
    val sources: List<TrackerId>,
    val source: TrackerId,
    val query: String,
    val candidates: List<Row>,
    val picked: Row?,
    val counterpart: TrackerId?,
    val suggestions: List<Row>,
    val links: List<LinkRow>,
    val message: String?,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /** AC-5: [title] is the Chinese name and [alternateTitle] the original one, both on the row. */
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
    /** AC-36: the pre-selected best match, so one confirm tap links it; false when none matched. */
    val selected: Boolean = false,
  )

  /** AC-8: one confirmed link, with the offset an anime's is editable through. */
  data class LinkRow(
    val tracker: TrackerId,
    val remoteId: String,
    val offset: Int,
    val editableOffset: Boolean,
    val missing: Boolean,
  )

  sealed interface Event : CircuitUiEvent {
    data class ChooseKind(val kind: Kind) : Event

    data class ChooseSource(val tracker: TrackerId) : Event

    data class ChangeQuery(val query: String) : Event

    data object Search : Event

    /** AC-5: one result of the first search. */
    data class Pick(val remoteId: String) : Event

    /** AC-6, AC-7 and AC-36: the counterpart's row, pre-selected or not, is the confirm tap. */
    data class Confirm(val remoteId: String) : Event

    /** AC-6 and AC-7: the owner links nothing else. */
    data object Skip : Event

    /** AC-8: search this link's tracker again, replacing it on confirm. */
    data class ReSearch(val tracker: TrackerId) : Event

    data class RemoveLink(val tracker: TrackerId) : Event

    data class SetOffset(val tracker: TrackerId, val offset: Int) : Event

    data object Back : Event
  }
}
