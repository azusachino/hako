package com.azusachino.hako.item

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.data.TrackedRow
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-10 to AC-12: one item — its status, a +1, *correct progress* (rule 4's one action allowed to
 * lower a tracker) and what each linked tracker's last read or write did.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data class ItemScreen(val itemId: String) : Screen {
  data class State(
    val gone: Boolean,
    val title: String,
    val kind: Kind,
    val status: Status,
    val progress: Int,
    val total: Int?,
    val trackers: List<TrackedRow>,
    /** *Correct progress* is open while this is not `null`. */
    val correcting: Correction?,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /**
   * Rule 4: the one action that writes an exact value, lowering a tracker when it must. [exact] is
   * the number that will be written; `null` while the field holds something that is not a number.
   */
  data class Correction(val text: String, val exact: Int?) {
    val canConfirm: Boolean
      get() = exact != null && exact >= 0
  }

  sealed interface Event : CircuitUiEvent {
    /** AC-10 and rule 1: one more unit, owed to every link at once. */
    data object Increment : Event

    /** AC-10: a status change, owed to every link at once. */
    data class SetStatus(val status: Status) : Event

    /** Rule 4: ask for a number before anything is written. */
    data object StartCorrection : Event

    data class ChangeCorrection(val text: String) : Event

    data object ConfirmCorrection : Event

    data object CancelCorrection : Event

    data object Back : Event
  }
}
