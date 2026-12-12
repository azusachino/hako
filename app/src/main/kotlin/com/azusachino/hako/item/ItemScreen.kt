package com.azusachino.hako.item

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.LinkSync
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-10 to AC-12: one item — its status, a +1, *correct progress* (rule 4's one action allowed to
 * lower a tracker) and what each linked tracker's last read or write did. AC-31 gives the same
 * screen the detail page's header: the cover, the app's title and the names the trackers have, and
 * AC-32 gives it the related works, each one tap from being opened or added.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data class ItemScreen(val itemId: String) : Screen {
  data class State(
    val gone: Boolean,
    val title: String,
    /**
     * AC-31: the cover the header draws large and, blurred, behind it, read off the item's links in
     * the trackers' own order; `null` when no link confirmed one, and the header draws a
     * placeholder with [title]'s first letter instead.
     */
    val coverUrl: String?,
    /**
     * AC-31: every name a tracker confirmed for the work that is not [title], each one once, so a
     * Japanese original shows under the app's own title.
     */
    val otherTitles: List<String>,
    val kind: Kind,
    val status: Status,
    val progress: Int,
    val total: Int?,
    /** AC-12 and AC-31: one row per link, in the order the links were stored. */
    val trackers: List<TrackerRow>,
    /** AC-32: the related works the item's trackers reported, as the last row of the page. */
    val related: Related,
    /** *Correct progress* is open while this is not `null`. */
    val correcting: Correction?,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /**
   * AC-31: one linked tracker as the detail page draws it — the name that tracker has for the work,
   * the status and progress it last confirmed, and AC-12's state for the link. The status and the
   * progress are `null` until the link has read or owed something, and the row says so.
   */
  data class TrackerRow(
    val tracker: TrackerId,
    val title: String?,
    val status: Status?,
    val progress: Int?,
    val state: LinkSync,
  )

  /**
   * AC-32: the related-works section — the cards it has, whether it is still reading them, and
   * whether that read failed. A settled, empty section is no section at all: an item with no
   * relations and an item whose trackers are all signed out both draw nothing.
   */
  data class Related(
    val cards: List<RelatedCard> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false,
  ) {
    /**
     * Whether the page draws the section: something to show, still coming, or a failure to retry.
     */
    val shown: Boolean
      get() = loading || failed || cards.isNotEmpty()
  }

  /**
   * AC-32: one related work as a card — the cover, the title and the tracker's own relation label.
   * [inLibrary] is decided against the library, so a tap can open that item instead of the add
   * flow.
   */
  data class RelatedCard(
    val tracker: TrackerId,
    val remoteId: String,
    val kind: Kind,
    val title: String,
    val relation: String,
    val coverUrl: String?,
    val inLibrary: Boolean = false,
  )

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

    /**
     * AC-32: a related card was tapped — the item when the library already links it, the add flow
     * with that work prefilled when it does not.
     */
    data class OpenRelated(val tracker: TrackerId, val remoteId: String) : Event

    /** AC-32: the failure line's Retry reads the relations again. */
    data object RetryRelated : Event

    data object Back : Event
  }
}
