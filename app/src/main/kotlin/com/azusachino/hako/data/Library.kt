package com.azusachino.hako.data

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId

/**
 * What the screens read: the engine's items, the display title the app owns (AC-9), and rule 10's
 * signed-out trackers. It is a read model — nothing writes it back.
 */
data class Library(
  val items: List<Item> = emptyList(),
  /**
   * The title each screen draws: the item's own `titles` native-first, the owner's preference, or
   * the stored title when the item carries no names at all.
   */
  val titles: Map<String, String> = emptyMap(),
  /** AC-9's stored title, kept for AC-65's match: a query typed for it still finds the item. */
  val storedTitles: Map<String, String> = emptyMap(),
  val signedOut: Set<TrackerId> = emptySet(),
) {
  fun title(itemId: String): String = titles[itemId] ?: UNTITLED

  /**
   * AC-62 and AC-88's *in progress* list: works started and not finished — `CURRENT`, progress
   * above zero, and below the known total when one is known. Home's desk and Stats' In progress
   * both read this one rule (AC-93), so the two counts cannot drift.
   */
  fun inProgress(): List<Item> = items.filter { it.canContinue() }

  /** AC-88: works marked current that already stand at their known total. */
  fun finished(): List<Item> = items.filter { it.looksFinished() }

  /** One lookup index per library, so building a shelf never rescans the whole list per entry. */
  private val byId: Map<String, Item> by lazy { items.associateBy { it.id } }

  fun item(itemId: String): Item? = byId[itemId]

  /**
   * AC-29: the cover the screens draw for one item — the first non-blank cover any of its links
   * confirmed, read in the trackers' own order ([DISPLAY_ORDER], Bangumi first), so the same item
   * always shows the same cover. When no link confirmed one — a *missing* link keeps none (rule
   * 11) — the item's own app-owned cover answers, the art the add flow stored and Home already
   *     shows. An item with neither, or with no links at all, answers `null` and the screens draw
   *     their placeholder.
   */
  fun cover(itemId: String): String? {
    val item = item(itemId) ?: return null
    return item.displayLinks().firstNotNullOfOrNull {
      it.confirmed?.coverUrl?.takeIf(String::isNotBlank)
    } ?: item.coverUrl?.takeIf(String::isNotBlank)
  }

  /**
   * AC-29: the names the grid and an item's detail can show, merged field by field across the
   * item's links in [DISPLAY_ORDER]: a field the first tracker did not send falls back to the next
   * one that did, so a Bangumi item still shows its English name when only AniList has one. Every
   * field stays `null` when no link carries it, exactly as [Titles] defaults.
   */
  fun titles(itemId: String): Titles {
    val confirmed = item(itemId)?.displayLinks().orEmpty().mapNotNull { it.confirmed?.titles }
    return Titles(
      original = confirmed.firstNotNullOfOrNull { it.original },
      localized = confirmed.firstNotNullOfOrNull { it.localized },
      romaji = confirmed.firstNotNullOfOrNull { it.romaji },
      english = confirmed.firstNotNullOfOrNull { it.english },
    )
  }

  /** AC-12: one row per linked tracker, in the order the links were stored. */
  fun trackers(item: Item): List<TrackedRow> =
    item.links.map { TrackedRow(it.tracker, it.sync(signedOut)) }

  private companion object {
    const val UNTITLED = "(untitled)"
  }
}

/**
 * AC-29's display order: Bangumi, AniList, Hardcover. It is not the storage order — a link is
 * stored in the order it was confirmed — so reading a cover or a name out of it is a lookup by
 * tracker, never by position.
 */
private val DISPLAY_ORDER: List<TrackerId> =
  listOf(TrackerId.BANGUMI, TrackerId.ANILIST, TrackerId.HARDCOVER)

/** One item's links in [DISPLAY_ORDER], each tracker at most once. */
private fun Item.displayLinks(): List<Link> = DISPLAY_ORDER.mapNotNull { link(it) }

/** AC-88: marked current, and already at the known total. */
internal fun Item.looksFinished(): Boolean {
  val end = total ?: return false
  return status == Status.CURRENT && progress > 0 && progress >= end
}

/** AC-62: started and not finished, which is what Home offers to continue. */
internal fun Item.canContinue(): Boolean =
  status == Status.CURRENT && progress > 0 && !looksFinished()

/** AC-9: `n / total` when the total is known, else `n`. */
fun Item.progressLabel(): String = if (total == null) "$progress" else "$progress / $total"

/** One linked tracker and what its last read or write did, as AC-12 names the states. */
data class TrackedRow(val tracker: TrackerId, val state: LinkSync)

/** AC-12's five states. Order of relevance: rule 11's missing, a 401, rule 10's failure, owed. */
sealed interface LinkSync {
  data object Synced : LinkSync

  data object Pending : LinkSync

  data object SignedOut : LinkSync

  data object Missing : LinkSync

  /** [retrying] when hako sends the write again on its own, so there is nothing for the owner. */
  data class Failed(val reason: String, val retrying: Boolean = false) : LinkSync
}

/**
 * AC-12: a link is *signed out* when rule 10's 401 flagged the tracker and *missing* when the
 * tracker no longer has the entry (rule 11); otherwise an owed write is *pending* until it fails
 * with a reason.
 */
internal fun Link.sync(signedOut: Set<TrackerId>): LinkSync {
  val failure = owed?.failure
  return when {
    missing -> LinkSync.Missing
    tracker in signedOut -> LinkSync.SignedOut
    failure != null -> LinkSync.Failed(failure.reason(), retrying = failure.retries())
    owed != null -> LinkSync.Pending
    else -> LinkSync.Synced
  }
}

/** Rule 10: whether hako sends the write again by itself after this failure. */
private fun TrackerFailure.retries(): Boolean =
  when (this) {
    TrackerFailure.Transient,
    is TrackerFailure.BadAnswer,
    is TrackerFailure.RateLimited -> true
    TrackerFailure.Unauthorized,
    is TrackerFailure.Rejected -> false
  }

/** What a tracker that answered did wrong, as the end of a sentence that names it. */
internal fun TrackerFailure.BadAnswer.problem(): String =
  if (status >= 500) "had a server error ($status)"
  else "sent an answer hako could not read ($status)"

/** Rule 10's failure as the owner reads it; the engine reacts to the case, not to this text. */
private fun TrackerFailure.reason(): String =
  when (this) {
    TrackerFailure.Transient -> "the tracker could not be reached, retrying"
    is TrackerFailure.BadAnswer -> "the tracker ${problem()}, retrying"
    is TrackerFailure.RateLimited -> "the tracker asked to wait ${retryAfter.inWholeSeconds}s"
    TrackerFailure.Unauthorized -> "the tracker rejected the token, sign in again"
    is TrackerFailure.Rejected -> reason
  }
