package com.azusachino.hako.item

import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.LinkSync
import com.azusachino.hako.tracking.TrackingSheet
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import java.time.Instant
import kotlinx.serialization.Serializable

/**
 * AC-63's Detail page: one item — its hero header, its titles, its local status, progress and Rule
 * 4 *correct progress*, its remove control, a `Tracking` summary button opening AC-64's
 * [TrackingSheet], the Bangumi related works each one tap from being added, and the item's own
 * recent activity slice. Each tracker's last read or write rides with it (AC-31, AC-12).
 */
@CircuitSerializable(AppScope::class)
@Serializable
data class ItemScreen(val itemId: String) : Screen {
  data class State(
    val gone: Boolean,
    /**
     * The library's first emission has landed, so the header may draw its title and cover and
     * *gone* is the truth; before it the item is unknown and the page draws an empty header frame —
     * never the "(untitled)" placeholder or the *gone* ghost (the owner's phone review of
     * 2026-12-20, round 3). Defaults true, so a state built by hand reads as settled.
     */
    val loaded: Boolean = true,
    val title: String,
    /**
     * AC-31: the cover the header draws large and, blurred, behind it, read off the item's links in
     * the trackers' own order and falling back to the item's own app-owned cover when no link
     * confirmed one; `null` when neither has one, and the header draws a placeholder with [title]'s
     * first letter instead.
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
    /**
     * AC-63's `Tracking` summary button: `N trackers · Synced/Pending/Failed`, or `Local only` when
     * the item has no links at all. The sheet itself opens from the page.
     */
    val trackingSummary: String,
    /** AC-64: the Tracking sheet's state, hosted by this page. */
    val tracking: TrackingSheet.State,
    /** AC-63: the item's own recent activity, newest first. */
    val activity: List<ActivityRow>,
    /**
     * docs/spec.md's subject display data: what the item's Bangumi subject says about the work —
     * the description section's summary and tags, the header's air date, platform and rating — once
     * the page's one read answered. `null` before it, and after a failed one: the section renders
     * nothing until its first data, never placeholder text, so a failure or a 0-Bangumi item simply
     * draws no description.
     */
    val subject: Subject? = null,
    /**
     * The Bangumi link's remote id, or `null` without one — the action row's Bangumi button is
     * hidden then, and the subject read has nowhere to ask.
     */
    val bangumiId: String? = null,
    /** AC-32: the related works the item's trackers reported, as the last row of the page. */
    val related: Related,
    /** *Correct progress* is open while this is not `null`. */
    val correcting: Correction?,
    /** Rule 15: this item is a merge the menu can split. */
    val merged: Boolean = false,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /**
   * docs/spec.md's subject display data, as the page draws it: the [source]'s summary and its
   * most-used tags for the description section, the air date, platform and rating for the header's
   * info rows. Everything optional — the tracker decides what a subject has.
   */
  data class Subject(
    val summary: String,
    val tags: List<String>,
    val date: String?,
    val platform: String?,
    val score: Double?,
    /**
     * The subject's own episode count, when it knows one: the episode list of the airing anime
     * whose item total is still null takes it from here (the owner's round-2 review).
     */
    val totalEpisodes: Int? = null,
    /** The tracker these facts came from; the rating line names it, on that site's own scale. */
    val source: TrackerId = TrackerId.BANGUMI,
  ) {
    /** Whether the description section draws at all: a summary or a tag to show. */
    val describable: Boolean
      get() = summary.isNotBlank() || tags.isNotEmpty()
  }

  /**
   * AC-63: one of the item's own activity rows, as the slice draws it — the action's summary, the
   * badge its source earns, and when it happened. Rule 13's row is the presenter's input; this is
   * the page's display shape.
   */
  data class ActivityRow(
    val summary: String,
    val badge: String,
    val source: ActivitySource,
    val timestamp: Instant,
  )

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
   * AC-32: the related-works section — the cards it has and whether that read failed. A settled,
   * empty section is no section at all: an item with no relations and an item whose trackers are
   * all signed out both draw nothing. A read still running draws nothing too — no placeholders, no
   * flash (the owner's no-loading-flash rule for the rebuilt page).
   */
  data class Related(
    val cards: List<RelatedCard> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false,
  ) {
    /** Whether the page draws the section: something to show, or a failure to retry. */
    val shown: Boolean
      get() = failed || cards.isNotEmpty()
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

    /**
     * The episode list's tap: progress moves to [value] exactly, the way Home's keypad sets a page
     * — and downward, which only rule 4's correction may do, through the same exact write.
     */
    data class SetProgress(val value: Int) : Event

    /** AC-10: a status change, owed to every link at once. */
    data class SetStatus(val status: Status) : Event

    /** Rule 4: ask for a number before anything is written. */
    data object StartCorrection : Event

    data class ChangeCorrection(val text: String) : Event

    data object ConfirmCorrection : Event

    data object CancelCorrection : Event

    /** AC-63: remove the item from the collection — rule 11, no tracker is written. */
    data object Remove : Event

    /** Rule 15: take a merge back; the other work returns as its own item. */
    data object Split : Event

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
