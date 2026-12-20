package com.azusachino.hako.core.activity

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Titles
import java.time.Instant

/** Rule 13's three sources: local logging, a remote-pull advance, and a downward correction. */
enum class ActivitySource {
  LOCAL,
  REMOTE_PULL,
  CORRECTION,
}

/** The action that produced a state change; rule 13 classifies rows by it, not by the diff. */
enum class Action {
  /** `+1`, a page edit, `Finish`, a status change, an add or quick-finish (rule 13). */
  LocalLog,

  /** Rule 4's downward *Correct progress*. */
  Correction,

  /** A pull (rules 6 and 7); rows are appended only when local state actually advances. */
  RemotePull,

  /** AC-19's bulk collection import: zero rows, however many titles arrive. */
  Import,

  /** Rule 14's silent auto-merge hydration: zero rows. */
  SilentHydration,
}

/**
 * Rule 13's append-only row (AC-67): timestamp, `itemId`, the item's title and kind snapshots, the
 * previous and new status and progress, and the signed `delta = newProgress - oldProgress`. The
 * snapshots are taken when the row is written, so Stats and the Recent log still describe an item
 * the owner later renamed or removed; removing an item keeps its historical rows. The backup
 * document defines its own shape for this row (as it does for every section), so this model stays
 * free of a file format.
 */
data class ActivityEvent(
  val timestamp: Instant,
  val itemId: String,
  /** The item's names per language, as they were when the row was written (AC-26). */
  val itemTitles: Titles,
  /** AC-9's stored display title, as it was when the row was written (rule 13's `itemTitle`). */
  val itemTitle: String? = null,
  val kind: Kind,
  val source: ActivitySource,
  val previousStatus: Status,
  val previousProgress: Int,
  val newStatus: Status,
  val newProgress: Int,
  /** Signed: a downward correction is negative, which lets Stats net it against its day. */
  val delta: Int,
)

/**
 * Rule 13 as pure functions of (before, after, now): which rows an action appends, and what each
 * carries. Rows are built here and stored by the app's repository; the engine itself appends
 * nothing, so a caller that forgets to log loses nothing the engine needs.
 */
object ActivityLog {
  /**
   * The rows [action] appends for the change from [before] to [after]. An import and a silent
   * hydration append zero rows (rule 13); a remote pull appends a row only for an item whose local
   * progress or status actually advanced; a local action appends one row per changed item, and an
   * item [before] does not hold is an add: its previous state is the default one.
   */
  fun log(action: Action, before: SyncState, after: SyncState, now: Instant): List<ActivityEvent> =
    when (action) {
      Action.Import,
      Action.SilentHydration -> emptyList()
      else ->
        changed(action, before, after).map { (previous, current) ->
          row(action, previous, current, now)
        }
    }

  private fun changed(
    action: Action,
    before: SyncState,
    after: SyncState,
  ): List<Pair<Item, Item>> =
    after.items.mapNotNull { current ->
      val stored = before.item(current.id)
      // Rule 13's add/quick-finish (AC-61): the item itself is new, so its previous state is the
      // default one (progress 0, PLANNING) and the add appends its one row however quiet the edit
      // was. No other action creates items, so only LocalLog treats absence this way.
      if (stored == null && action != Action.LocalLog) return@mapNotNull null
      val previous =
        stored
          ?: Item(id = current.id, kind = current.kind, statusChangedAt = current.statusChangedAt)
      if (
        stored != null && previous.progress == current.progress && previous.status == current.status
      ) {
        return@mapNotNull null
      }
      previous to current
    }

  private fun row(action: Action, previous: Item, current: Item, now: Instant): ActivityEvent {
    val source =
      when {
        action == Action.Correction -> ActivitySource.CORRECTION
        action == Action.RemotePull -> ActivitySource.REMOTE_PULL
        else -> ActivitySource.LOCAL
      }
    return ActivityEvent(
      timestamp = now,
      itemId = current.id,
      itemTitles = current.titles,
      kind = current.kind,
      source = source,
      previousStatus = previous.status,
      previousProgress = previous.progress,
      newStatus = current.status,
      newProgress = current.progress,
      delta = current.progress - previous.progress,
    )
  }
}
