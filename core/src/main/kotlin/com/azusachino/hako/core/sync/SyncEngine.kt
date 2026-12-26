package com.azusachino.hako.core.sync

import com.azusachino.hako.core.mapping.ProgressMapping
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import java.time.Instant

/** One link's reading from a pull: the entry, or `null` when the tracker no longer has it. */
data class PullReading(
  val itemId: String,
  val tracker: TrackerId,
  val entry: RemoteEntry?,
)

/**
 * Rule 9: whether the tracker already stands at [target]. An entry with no progress stands at zero
 * (Hardcover sends none for a book with no page logged), so nothing is owed to say so; a `null`
 * [target] is a tracker that takes status only.
 */
internal fun RemoteEntry.standsAt(target: Int?): Boolean =
  target == null || (progress ?: 0) == target

/**
 * AC-58: whether this entry repeats what [confirmed] already held. Only its time can differ then,
 * and a tracker moves that on its own, so it says nothing about the work.
 */
fun RemoteEntry.repeats(confirmed: RemoteEntry?): Boolean =
  confirmed != null && status == confirmed.status && standsAt(confirmed.progress ?: 0)

/**
 * The sync rules as pure functions of (state, input, now). No I/O and no clock: the caller supplies
 * [Instant]s, and every rule that needs a tracker goes through [SyncDriver].
 */
object SyncEngine {
  /**
   * Rules 1, 2 and 5: the log action lands on the item at once, and every link's owed write is
   * replaced with the new target. [exact] is *correct progress* (rule 4).
   */
  fun log(
    state: SyncState,
    itemId: String,
    now: Instant,
    progress: Int? = null,
    status: Status? = null,
    exact: Boolean = false,
  ): SyncState {
    val item = state.item(itemId) ?: return state
    var next = item
    if (status != null && status != item.status)
      next = next.copy(status = status, statusChangedAt = now)
    if (progress != null) {
      next = next.copy(progress = progress.coerceAtLeast(0))
      val total = next.total
      if (total != null && next.progress >= total && next.status != Status.COMPLETED) {
        next = next.copy(status = Status.COMPLETED, statusChangedAt = now)
      }
    }
    // AC-58: every status or progress change updates updatedAt (device clock, UTC).
    if (next != item) next = next.copy(updatedAt = now)
    val owed = OwedWrite(status = next.status, progress = next.progress, exact = exact)
    return state.withItem(next.copy(links = next.links.map { it.copy(owed = owed) }))
  }

  /** Rule 1's +1: one more unit, then rule 2. */
  fun increment(state: SyncState, itemId: String, now: Instant): SyncState {
    val item = state.item(itemId) ?: return state
    return log(state, itemId, now, progress = item.progress + 1)
  }

  fun setStatus(state: SyncState, itemId: String, status: Status, now: Instant): SyncState =
    log(state, itemId, now, status = status)

  /** Rule 4's escape hatch: write this progress to every link, lowering it when it must. */
  fun correctProgress(state: SyncState, itemId: String, progress: Int, now: Instant): SyncState =
    log(state, itemId, now, progress = progress, exact = true)

  /**
   * Rules 6 to 9 and 11: adopt the highest remote progress, adopt a remote status only when it is
   * newer than the local change, then owe a write to every link that now differs. [now] is the
   * pull's instant: it stamps `Item.updatedAt` on every change the merge records (AC-58), the way a
   * local action stamps it.
   */
  fun mergePull(state: SyncState, readings: List<PullReading>, now: Instant): SyncState {
    val byItem = readings.groupBy { it.itemId }
    if (byItem.isEmpty()) return state
    return state.copy(
      items = state.items.map { item -> byItem[item.id]?.let { mergeItem(item, it, now) } ?: item },
    )
  }

  /** Rule 11: removing a link touches no tracker. */
  fun removeLink(state: SyncState, itemId: String, tracker: TrackerId): SyncState {
    val item = state.item(itemId) ?: return state
    return state.withItem(item.copy(links = item.links.filterNot { it.tracker == tracker }))
  }

  /** Rule 11: removing an item writes nothing anywhere. */
  fun removeItem(state: SyncState, itemId: String): SyncState =
    state.copy(items = state.items.filterNot { it.id == itemId })

  /**
   * Rule 2's bind: the caller reads the remote entry best-effort first (rule 2), so [remote] is
   * `null` when offline or missing. What the tracker already confirmed is merged through rules 6 to
   * 8 — against the link's confirmed state *before* the bind, so rule 7 can see the just-read entry
   * as a change — with the same merge and fan-out a pull runs ([mergeItem], the one implementation
   * every entry point shares): a link that already owes a write gets its target moved to the merged
   * state (rule 8), an exact one keeps its progress and follows the merged status (rule 6), a
   * tracker already holding the merged state owes nothing (rule 9), and a link nothing is confirmed
   * for yet joins with rule 2's initial write, aimed at the merged state.
   */
  fun bindLink(
    state: SyncState,
    itemId: String,
    link: Link,
    remote: RemoteEntry?,
    now: Instant,
  ): SyncState {
    val item = state.item(itemId) ?: return state
    if (!item.kind.allows(link.tracker)) return state
    // Rule 7's baseline is what this tracker confirmed *before* the bind: pre-setting
    // `confirmed = remote` would make the merge see no change and never adopt a tracker status
    // newer than the local statusChangedAt (AC-64). [mergeItem] stamps the read entry into
    // `confirmed` on the merged link, so the baseline only lives through the merge.
    val bound = link.copy(confirmed = item.link(link.tracker)?.confirmed)
    val withLink =
      state.withItem(
        item.copy(links = item.links.filterNot { it.tracker == link.tracker } + bound),
      )
    if (remote == null) {
      // The read failed or is still pending: owe the initial write and let the drain's read (rule
      // 3)
      // decide, so an offline bind loses nothing.
      val owed = OwedWrite(status = item.status, progress = item.progress)
      return withLink.withItem(
        withLink
          .item(itemId)!!
          .copy(
            links =
              withLink.item(itemId)!!.links.map {
                if (it.tracker == link.tracker) it.copy(owed = owed) else it
              },
          ),
      )
    }
    // Rules 6 to 8 through the pull's merge, with every other confirmed link bringing its own
    // reading — what a pull's read of that tracker would bring back — so the fan-out reaches a
    // link that already owes a write too. A link nothing is confirmed for was never read, so it
    // cannot bring a reading; [mergeItem] owes it rule 2's initial write at the merged state.
    val readings = buildList {
      add(PullReading(itemId, link.tracker, remote))
      withLink
        .item(itemId)!!
        .links
        .filter { it.tracker != link.tracker && it.confirmed != null }
        .forEach { add(PullReading(itemId, it.tracker, it.confirmed)) }
    }
    return withLink.withItem(mergeItem(withLink.item(itemId)!!, readings, now, oweUnread = true))
  }

  /**
   * Rule 14's silent hydration (AC-68): an `AutoMerge` [AutoMergeDecision.Link] becomes a real
   * link, and the just-read entry merges through rules 6 to 8 against every other link's last
   * confirmed state — which fans the merged state out (rule 8) and confirms the entry without
   * echoing anything back to the tracker it came from (rule 9). Rule 13: the caller logs
   * [com.azusachino.hako.core.activity.Action.SilentHydration] around this; the hydration itself
   * appends nothing. AC-58's link rule: the link is an import moment, so the item's `updatedAt`
   * takes the linked entries' newest `updatedAt` — clamped to the pull's clock and never moved back
   * over the item's own last edit — instead of the pull's instant; `statusChangedAt` moves only as
   * rule 7 moved it above, with an adopted status at the entry's own time.
   */
  fun hydrate(
    state: SyncState,
    tracker: TrackerId,
    decision: AutoMergeDecision.Link,
    now: Instant,
  ): SyncState {
    val itemId = decision.item.id
    val item = state.item(itemId) ?: return state
    val linked = addLink(state, itemId, Link(tracker, decision.entry.remoteId))
    // The entry merges against every other link's last confirmed state; a link nothing is
    // confirmed for (rule 2's pending initial write) keeps that write and joins on the next pull
    // (rule 3's read decides).
    val readings = buildList {
      add(PullReading(itemId, tracker, decision.entry))
      linked
        .item(itemId)!!
        .links
        .filter { it.tracker != tracker && it.confirmed != null }
        .forEach { add(PullReading(itemId, it.tracker, it.confirmed)) }
    }
    val merged = mergePull(linked, readings, now)
    // AC-58's link rule: the merge's own stamp is the pull's instant, but the link is an import
    // moment, so the item re-stamps from the entries' newest `updatedAt` — `max` against the
    // value the item carried *before* this hydration, so the merge's pull-instant stamp is never
    // what wins and an owner edit newer than the entry stands.
    val hydrated = merged.item(itemId) ?: return merged
    val before = linked.item(itemId)!!.updatedAt
    val newest = readings.mapNotNull { it.entry?.updatedAt }.maxOrNull() ?: now
    return merged.withItem(hydrated.copy(updatedAt = maxOf(before, minOf(newest, now))))
  }

  /**
   * Rule 2's anime episode-offset change: recompute that link's owed write against its confirmed
   * entry, keeping rule 9's no-echo — an offset that maps the local progress to exactly what the
   * tracker confirmed owes nothing.
   */
  fun changeOffset(
    state: SyncState,
    itemId: String,
    tracker: TrackerId,
    offset: Int,
    now: Instant,
  ): SyncState {
    val item = state.item(itemId) ?: return state
    val link = item.link(tracker) ?: return state
    val target = ProgressMapping.toRemote(tracker, item.kind, item.progress, offset)
    val confirmed = link.confirmed
    val equalsTarget =
      confirmed != null && confirmed.status == item.status && confirmed.standsAt(target)
    val owed = if (equalsTarget) null else OwedWrite(status = item.status, progress = item.progress)
    return state.withItem(
      item.copy(
        links =
          item.links.map {
            if (it.tracker == tracker) it.copy(offset = offset, owed = owed) else it
          },
      ),
    )
  }

  /**
   * Rule 10: a pull starts by clearing the backoff of every write that waits on it, so *Sync now*
   * sends what is owed instead of skipping it (AC-37). A rate limit keeps the tracker's own
   * deadline, a 401 waits for sign-in, and a rejected write waits for a new log action.
   */
  fun retry(state: SyncState): SyncState =
    state.copy(
      items =
        state.items.map { item ->
          item.copy(
            links =
              item.links.map { link ->
                val owed = link.owed ?: return@map link
                when (owed.failure) {
                  null,
                  TrackerFailure.Transient,
                  is TrackerFailure.BadAnswer ->
                    link.copy(owed = owed.copy(attempts = 0, dueAt = null, failure = null))
                  TrackerFailure.Unauthorized,
                  is TrackerFailure.RateLimited,
                  is TrackerFailure.Rejected -> link
                }
              },
          )
        },
    )

  /** Linking refuses a tracker the kind does not reach, and keeps at most one link per tracker. */
  fun addLink(state: SyncState, itemId: String, link: Link): SyncState {
    val item = state.item(itemId) ?: return state
    if (!item.kind.allows(link.tracker)) return state
    return state.withItem(
      item.copy(links = item.links.filterNot { it.tracker == link.tracker } + link),
    )
  }

  private fun mergeItem(
    item: Item,
    readings: List<PullReading>,
    now: Instant,
    oweUnread: Boolean = false,
  ): Item {
    val entries = readings.mapNotNull { reading ->
      item.link(reading.tracker)?.let { reading to it }
    }

    // Rule 7: a remote status counts as changed against that link's confirmed state, and only the
    // latest such change beats the local statusChangedAt.
    val adopted =
      entries
        .mapNotNull { (reading, link) ->
          val entry = reading.entry ?: return@mapNotNull null
          val changed = entry.status != link.confirmed?.status
          if (changed && entry.updatedAt.isAfter(item.statusChangedAt)) entry else null
        }
        .maxByOrNull { it.updatedAt }
    val status = adopted?.status ?: item.status
    val statusChangedAt = adopted?.updatedAt ?: item.statusChangedAt

    // Rule 6: progress is the maximum of local and every linked tracker's, mapped back — except
    // while a *correct progress* write is owed, when the corrected value stands until it drains.
    val exactOwed = item.links.any { it.owed?.exact == true }
    var progress = item.progress
    if (!exactOwed) {
      for ((reading, link) in entries) {
        val remote = reading.entry?.progress ?: continue
        progress =
          maxOf(progress, ProgressMapping.toLocal(link.tracker, item.kind, remote, link.offset))
      }
    }

    val links =
      item.links.map { link ->
        val reading = readings.firstOrNull { it.tracker == link.tracker }
        if (reading == null) {
          // A pull leaves a link it could not read alone, so its pending write keeps rule 10's
          // backoff (mergePull). A bind owes such a link rule 2's initial write at the merged
          // state: nothing is confirmed for it, so only the drain's read (rule 3) can decide —
          // while an exact write it already holds keeps its progress and follows the merged
          // status (rule 6), like any read link's exact write below.
          if (!oweUnread) return@map link
          val owed = link.owed
          val refreshed =
            if (owed?.exact == true) {
              owed.copy(status = status)
            } else {
              OwedWrite(status = status, progress = progress)
            }
          return@map link.copy(owed = refreshed)
        }
        // Rule 11: the tracker no longer has it; nothing is owed to an entry that is gone.
        val entry = reading.entry ?: return@map link.copy(missing = true)
        // Rule 6: a pending *correct progress* write keeps its exact progress, while its status
        // follows the merged status (rule 7) so the drain never writes back a stale status.
        val owed = link.owed
        if (owed?.exact == true) {
          return@map link.copy(
            confirmed = entry,
            missing = false,
            owed = owed.copy(status = status),
          )
        }
        val target = ProgressMapping.toRemote(link.tracker, item.kind, progress, link.offset)
        // Rules 8 and 9: owe a write only where the tracker's own state differs from the merge.
        val differs = entry.status != status || !entry.standsAt(target)
        link.copy(
          confirmed = entry,
          missing = false,
          owed = if (differs) OwedWrite(status = status, progress = progress) else null,
        )
      }

    val changed = status != item.status || progress != item.progress
    // AC-58: a pull merge that advances the item stamps updatedAt on the same clock as a local
    // edit — [now] records any status or progress change, even one an already-confirmed status
    // hides from statusChangedAt — and never moves it backwards: the max keeps the newest of the
    // item's own value, the adopted status's instant and the pull.
    return item.copy(
      status = status,
      statusChangedAt = statusChangedAt,
      progress = progress,
      links = links,
      updatedAt = if (changed) maxOf(item.updatedAt, statusChangedAt, now) else item.updatedAt,
    )
  }
}
