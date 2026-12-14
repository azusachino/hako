package com.azusachino.hako.core.sync

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.TrackerId

/** Rule 14's answer for one pulled entry: it auto-links, or it goes to triage. */
sealed interface AutoMergeDecision {
  /** Guards 1–6 all held: link [entry] onto [item] and merge it through rules 6 to 8. */
  data class Link(val entry: RemoteEntry, val item: Item) : AutoMergeDecision

  /** At least one guard failed; the entry persists in `inbox` with its cover and titles (AC-69). */
  data class Triage(val entry: RemoteEntry) : AutoMergeDecision
}

/**
 * Rule 14's silent remote auto-merge (AC-68), as one pure decision pass over one plugin's batch of
 * unlinked pulled entries. An entry auto-links **if and only if** all six guards hold:
 *
 * 1. Exact `Kind` match between the item and the pulled batch's kind.
 * 2. Free plugin slot: the item has no link for this plugin yet.
 * 3. Not ignored: `(plugin, remoteId)` is not marked ignored in the inbox.
 * 4. Exact identifier or title: an exact normalized ISBN-10/13 match — with *different* ISBNs
 *    disqualifying title matching, so Book Vol. 1 and Vol. 2 never merge — or an exact normalized
 *    title (at least 2 CJK or 4 ASCII alphanumeric characters, no fuzzy or substring matching)
 *    with a compatible `total`, so a TV series never merges with an OVA sharing a base alias.
 * 5. Unique local target: exactly one item passes guards 1–4.
 * 6. Unique remote candidate: exactly one entry in the batch matches that item.
 *
 * An entry failing any guard is triage; the caller persists it in `inbox`. The caller then merges
 * each linked entry through rules 6 to 8 and fans out, appending **zero** activity rows (rule 13).
 */
object AutoMerge {
  fun plan(
    items: List<Item>,
    tracker: TrackerId,
    kind: Kind,
    entries: List<RemoteEntry>,
    ignored: Set<Pair<TrackerId, String>>,
  ): List<AutoMergeDecision> =
    entries.map { entry ->
      // Guard 3: an ignored entry never returns, whatever else matches.
      if ((tracker to entry.remoteId) in ignored) return@map AutoMergeDecision.Triage(entry)
      val localTargets = items.filter { matches(it, tracker, kind, entry) } // guards 1, 2, 4
      if (localTargets.size != 1) return@map AutoMergeDecision.Triage(entry) // guard 5
      val item = localTargets.single()
      // Guard 6: the same item must not match two entries in this batch.
      val remoteCandidates = entries.count { matches(item, tracker, kind, it) }
      if (remoteCandidates != 1) return@map AutoMergeDecision.Triage(entry)
      AutoMergeDecision.Link(entry, item)
    }

  /** Guards 1, 2 and 4: whether one item and one pulled entry may pair at all. */
  internal fun matches(item: Item, tracker: TrackerId, kind: Kind, entry: RemoteEntry): Boolean {
    if (item.kind != kind) return false // guard 1: the batch's kind is the entry's kind
    if (item.link(tracker) != null) return false // guard 2: the plugin slot is taken
    return identifierOrTitle(item, entry) // guard 4
  }

  private fun identifierOrTitle(item: Item, entry: RemoteEntry): Boolean {
    val itemIsbn = item.isbn?.let(Match::normalizedIsbn)
    val entryIsbn = entry.isbn?.let(Match::normalizedIsbn)
    if (itemIsbn != null && entryIsbn != null) {
      // Both sides carry an ISBN: it alone decides, so Volume 1 and Volume 2 never merge.
      return itemIsbn == entryIsbn
    }
    val itemTitles = Match.titlesOf(null, item.titles).map(Match::normalized).toSet()
    val entryTitles = Match.titlesOf(entry.title, entry.titles).map(Match::normalized)
    val titleAgrees = entryTitles.any { it in itemTitles && Match.hasSignal(it) }
    if (!titleAgrees) return false
    // A compatible total, when both sides know one: a 12-episode TV series is not a 1-episode OVA.
    val total = item.total
    val entryTotal = entry.total
    if (total != null && entryTotal != null && total != entryTotal) return false
    return true
  }
}
