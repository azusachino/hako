package com.azusachino.hako.core.sync

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.TrackerId

/**
 * Rule 14's answer for one pulled entry: it auto-links, creates its own item, or goes to triage.
 */
sealed interface AutoMergeDecision {
  /** Guards 1–6 all held: link [entry] onto [item] and merge it through rules 6 to 8. */
  data class Link(val entry: RemoteEntry, val item: Item) : AutoMergeDecision

  /**
   * No local item matched (guard 5's zero case): [entry] becomes its own local item, linked to the
   * tracker it came from and born confirmed from the entry, so rule 9 owes it nothing.
   */
  data class Create(val entry: RemoteEntry) : AutoMergeDecision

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
 *    title (at least 2 CJK or 4 ASCII alphanumeric characters, no fuzzy or substring matching) with
 *    a compatible `total`, so a TV series never merges with an OVA sharing a base alias.
 * 5. Unique local target: exactly one item passes guards 1–4.
 * 6. Unique remote candidate: exactly one entry in the batch matches that item.
 *
 * Guard 5's zero case is the owner's auto-import (2026-12-20): an entry no local item matches
 * **creates** its own local item — the caller builds it from the entry's kind, status, progress,
 * `total`, cover, names and stored title — unless one of the create forms of the guards fails:
 * guard 2's, an item that already tracks this work on the very plugin being pulled (its slot is
 * taken, so the entry is that tracker's own second entry for a tracked work), or guard 6's, two
 * entries of one batch matching each other — one work twice, which creating both would duplicate.
 * Either falls to triage. Only what remains ambiguous asks for review: two or more local
 * candidates, the same work twice in one batch, an entry for an already-tracked work on its own
 * plugin, or an ignored entry. The caller merges each linked entry through rules 6 to 8 and fans
 * out, appending **zero** activity rows (rule 13).
 */
object AutoMerge {
  fun plan(
    items: List<Item>,
    tracker: TrackerId,
    kind: Kind,
    entries: List<RemoteEntry>,
    ignored: Set<Pair<TrackerId, String>>,
    /** Rule 15: pairs the owner called different works, which no title may link again. */
    different: Set<RemotePair> = emptySet(),
  ): List<AutoMergeDecision> = entries.map { entry ->
    // Guard 3: an ignored entry never returns, whatever else matches.
    if ((tracker to entry.remoteId) in ignored) return@map AutoMergeDecision.Triage(entry)
    val localTargets = items.filter {
      matches(it, tracker, kind, entry, different)
    } // guards 1, 2, 4
    when (localTargets.size) {
      1 -> {
        val item = localTargets.single()
        // Guard 6: the same item must not match two entries in this batch.
        val remoteCandidates = entries.count { matches(item, tracker, kind, it, different) }
        if (remoteCandidates != 1) AutoMergeDecision.Triage(entry)
        else AutoMergeDecision.Link(entry, item)
      }
      // Guard 5's zero case: the entry founds its own item — unless guard 2's create form says the
      // work is already tracked on this very plugin (a second entry for a tracked work: the owner
      // resolves it in triage), or guard 6's create form says the batch carries the same work
      // twice, which creating both would duplicate.
      0 -> {
        val trackedHere = items.any { item -> item.kind == kind && identifierOrTitle(item, entry) }
        val sameWork = entries.count { entriesMatch(entry, it) }
        if (trackedHere || sameWork != 1) {
          AutoMergeDecision.Triage(entry)
        } else {
          AutoMergeDecision.Create(entry)
        }
      }
      else -> AutoMergeDecision.Triage(entry) // guard 5's many case
    }
  }

  /**
   * The local items one entry matches (guards 1, 2 and 4) against a caller's list — the pull's
   * commit-time re-check: the reads planned against a stale snapshot, so the transaction applies a
   * create onto the state as the database holds it, linking instead when an item the owner added
   * while the reads ran now matches, and inboxing the entry when that add made it ambiguous.
   */
  fun rematch(
    items: List<Item>,
    tracker: TrackerId,
    kind: Kind,
    entry: RemoteEntry,
    different: Set<RemotePair> = emptySet(),
  ): List<Item> = items.filter { matches(it, tracker, kind, entry, different) }

  /** Guards 1, 2 and 4: whether one item and one pulled entry may pair at all. */
  internal fun matches(
    item: Item,
    tracker: TrackerId,
    kind: Kind,
    entry: RemoteEntry,
    different: Set<RemotePair> = emptySet(),
  ): Boolean {
    if (item.kind != kind) return false // guard 1: the batch's kind is the entry's kind
    if (item.link(tracker) != null) return false // guard 2: the plugin slot is taken
    val key = RemoteKey(tracker, entry.remoteId)
    if (item.links.any { RemotePair.of(RemoteKey(it.tracker, it.remoteId), key) in different }) {
      return false
    }
    return identifierOrTitle(item, entry) // guard 4
  }

  /**
   * Guard 4 between two entries of one batch: whether they would match the same hypothetical local
   * item — [identifierOrTitle] with the entry's own names on the item side, so two collections
   * entries of one work (the same title, or the same ISBN with no title at all) are the same work
   * twice, and two different volumes with different ISBNs are not.
   */
  internal fun entriesMatch(one: RemoteEntry, other: RemoteEntry): Boolean {
    val oneIsbn = one.isbn?.let(Match::normalizedIsbn)
    val otherIsbn = other.isbn?.let(Match::normalizedIsbn)
    if (oneIsbn != null && otherIsbn != null) return oneIsbn == otherIsbn
    val oneTitles = Match.titlesOf(one.title, one.titles).map(Match::normalized).toSet()
    val otherTitles = Match.titlesOf(other.title, other.titles).map(Match::normalized)
    val titleAgrees = otherTitles.any { it in oneTitles && Match.hasSignal(it) }
    if (!titleAgrees) return false
    val oneTotal = one.total
    val otherTotal = other.total
    if (oneTotal != null && otherTotal != null && oneTotal != otherTotal) return false
    return true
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
