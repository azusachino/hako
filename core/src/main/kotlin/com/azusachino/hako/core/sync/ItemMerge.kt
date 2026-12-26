package com.azusachino.hako.core.sync

import com.azusachino.hako.core.mapping.ProgressMapping
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.TrackerId
import java.text.Normalizer
import java.time.Instant

/** One tracker's entry, named the way it survives a merge, a split or a restore. */
data class RemoteKey(val tracker: TrackerId, val remoteId: String)

/** Two entries, in one fixed order, so a pair equals itself whichever side it is read from. */
data class RemotePair private constructor(val first: RemoteKey, val second: RemoteKey) {
  companion object {
    fun of(one: RemoteKey, other: RemoteKey): RemotePair =
      if (compareValuesBy(one, other, { it.tracker }, { it.remoteId }) <= 0) RemotePair(one, other)
      else RemotePair(other, one)
  }
}

/** Two items that look like one work; merging [dropId] into [keepId] writes to no tracker. */
data class Duplicate(
  val keepId: String,
  val dropId: String,
  val pair: RemotePair,
  /** Why the owner should look before agreeing, or `null` when nothing speaks against it. */
  val caution: Caution?,
) {
  enum class Caution {
    /** The names agree only without a mark that often numbers a sequel (`K-ON!`, `K-ON!!`). */
    MARKS,
    /** Both sides know a length and the lengths differ. */
    TOTALS,
  }
}

/**
 * Rule 15: one work the trackers' imports left as two items. Names are compared more loosely than
 * rule 14 does, which is why nothing here links on its own: the owner agrees to each pair.
 */
object ItemMerge {
  /**
   * The pairs worth offering: same kind, no tracker in common, a name in common once width, spacing
   * and punctuation are ignored, and no third item sharing it. A pair whose merge would owe a
   * tracker a write is left out, and so is one the owner called [different].
   */
  fun duplicates(items: List<Item>, different: Set<RemotePair>, now: Instant): List<Duplicate> {
    val names = items.filter { it.links.isNotEmpty() }.associateWith(::namesOf)
    val byName = mutableMapOf<Pair<Kind, String>, MutableSet<Item>>()
    for ((item, own) in names) {
      for (name in own.keys) byName.getOrPut(item.kind to name) { mutableSetOf() } += item
    }
    fun partners(item: Item): Set<Item> =
      names
        .getValue(item)
        .keys
        .flatMap { byName.getValue(item.kind to it) }
        .filter { it.id != item.id && disjoint(item, it) && sameIsbn(item, it) }
        .toSet()

    return names.keys.mapNotNull { item ->
      val other = partners(item).singleOrNull() ?: return@mapNotNull null
      if (partners(other).singleOrNull()?.id != item.id) return@mapNotNull null
      // Each pair is met from both sides; the side holding the first tracker is the one kept.
      if (item.firstTracker() > other.firstTracker()) return@mapNotNull null
      val pair = pairOf(item, other)
      if (pair in different || merged(item, other, now) == null) return@mapNotNull null
      Duplicate(
        item.id,
        other.id,
        pair,
        caution(item, names.getValue(item), other, names.getValue(other)),
      )
    }
  }

  /**
   * [keep] with [drop]'s links, or `null` when that would not be silent. The test is the pull
   * itself: read back what every tracker already confirmed, and nothing may move or be owed, so the
   * next pull's fan-out (rule 8) has nothing to send either.
   */
  fun merged(keep: Item, drop: Item, now: Instant): Item? {
    if (keep.id == drop.id || keep.kind != drop.kind || !disjoint(keep, drop)) return null
    if (keep.status != drop.status || keep.progress != drop.progress) return null
    val links = keep.links + drop.links
    if (links.any { it.owed != null || it.missing || it.confirmed == null }) return null
    val whole =
      keep.copy(
        links = links,
        total = keep.total ?: drop.total,
        isbn = keep.isbn ?: drop.isbn,
        statusChangedAt = maxOf(keep.statusChangedAt, drop.statusChangedAt),
        updatedAt = maxOf(keep.updatedAt, drop.updatedAt),
      )
    val state = SyncState(items = listOf(whole))
    val readings = links.map { PullReading(whole.id, it.tracker, it.confirmed) }
    return whole.takeIf { SyncEngine.mergePull(state, readings, now) == state }
  }

  /**
   * A merge taken back: [current] keeps what happened to it since, without the links that came from
   * [dropped], and [dropped] returns as it was. Where its tracker has moved on meanwhile it is owed
   * the old values exactly (rule 4), because the later logging was meant for the other work.
   */
  fun split(current: Item, kept: Item, dropped: Item): Pair<Item, Item> {
    val back =
      dropped.links.mapNotNull { old ->
        current.link(old.tracker)?.takeIf { it.remoteId == old.remoteId }
      }
    val returned =
      dropped.copy(
        links =
          back.map { link ->
            val target =
              ProgressMapping.toRemote(link.tracker, dropped.kind, dropped.progress, link.offset)
            val stands = link.confirmed?.stillAt(dropped, target) == true
            link.copy(
              owed =
                if (stands) null
                else OwedWrite(status = dropped.status, progress = dropped.progress, exact = true),
            )
          },
      )
    // An item nothing happened to since takes its own dates back too, not the merge's newest ones.
    val untouched = current.status == kept.status && current.progress == kept.progress
    val dated = if (untouched) kept else current
    val stays =
      current.copy(
        links = current.links - back.toSet(),
        total = kept.total,
        statusChangedAt = dated.statusChangedAt,
        updatedAt = dated.updatedAt,
      )
    return stays to returned
  }

  /** What the owner's "different works" remembers, by the entries rather than the items. */
  fun pairOf(one: Item, other: Item): RemotePair = RemotePair.of(one.key(), other.key())

  private fun RemoteEntry.stillAt(item: Item, target: Int?): Boolean =
    status == item.status && (target == null || progress == target)

  private fun Item.firstTracker(): TrackerId = links.minOf { it.tracker }

  private fun Item.key(): RemoteKey =
    links.minBy { it.tracker }.let { RemoteKey(it.tracker, it.remoteId) }

  private fun disjoint(one: Item, other: Item): Boolean =
    one.links.none {
      other.link(it.tracker) != null
    }

  private fun sameIsbn(one: Item, other: Item): Boolean {
    val mine = one.isbn?.let(Match::normalizedIsbn) ?: return true
    val theirs = other.isbn?.let(Match::normalizedIsbn) ?: return true
    return mine == theirs
  }

  private fun caution(
    one: Item,
    names: Map<String, Set<String>>,
    other: Item,
    otherNames: Map<String, Set<String>>,
  ): Duplicate.Caution? {
    val total = one.total
    val otherTotal = other.total
    val marksAgree = names.any { (name, marks) ->
      otherNames[name]?.any { it in marks } == true
    }
    return when {
      !marksAgree -> Duplicate.Caution.MARKS
      total != null && otherTotal != null && total != otherTotal -> Duplicate.Caution.TOTALS
      else -> null
    }
  }

  /**
   * Every name either the item or its trackers know it by: the loose form, and the marks it had.
   */
  private fun namesOf(item: Item): Map<String, Set<String>> =
    (Match.titlesOf(null, item.titles) +
        item.links.mapNotNull { it.confirmed }.flatMap { Match.titlesOf(it.title, it.titles) })
      .map { Normalizer.normalize(it, Normalizer.Form.NFKC).lowercase().replace('’', '\'') }
      .groupBy({ name -> name.filter(Char::isLetterOrDigit) }) { name ->
        name.filter { it in SEQUEL_MARKS }
      }
      .filterKeys(Match::hasSignal)
      .mapValues { it.value.toSet() }

  /** Marks that number a sequel or tell two seasons apart; everything else is typography. */
  private const val SEQUEL_MARKS = "!?'°♪☆★♥♡†"
}
