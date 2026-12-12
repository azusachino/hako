package com.azusachino.hako.data

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId

/**
 * What the screens read: the engine's items, the display title the app owns (AC-9), and rule 10's
 * signed-out trackers. It is a read model — nothing writes it back.
 */
data class Library(
  val items: List<Item> = emptyList(),
  val titles: Map<String, String> = emptyMap(),
  val signedOut: Set<TrackerId> = emptySet(),
) {
  fun title(itemId: String): String = titles[itemId] ?: UNTITLED

  /** AC-9: the *in progress* list is the `current` items; a completion leaves it (AC-11). */
  fun inProgress(): List<Item> = items.filter { it.status == Status.CURRENT }

  fun item(itemId: String): Item? = items.firstOrNull { it.id == itemId }

  /** AC-12: one row per linked tracker, in the order the links were stored. */
  fun trackers(item: Item): List<TrackedRow> =
    item.links.map { TrackedRow(it.tracker, it.sync(signedOut)) }

  private companion object {
    const val UNTITLED = "(untitled)"
  }
}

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

  data class Failed(val reason: String) : LinkSync

  val label: String
    get() =
      when (this) {
        Synced -> "synced"
        Pending -> "pending"
        SignedOut -> "signed out"
        Missing -> "missing"
        is Failed -> "failed: $reason"
      }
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
    failure != null -> LinkSync.Failed(failure.reason())
    owed != null -> LinkSync.Pending
    else -> LinkSync.Synced
  }
}

/** Rule 10's failure as the owner reads it; the engine reacts to the case, not to this text. */
private fun TrackerFailure.reason(): String =
  when (this) {
    TrackerFailure.Transient -> "the tracker could not be reached, retrying"
    is TrackerFailure.RateLimited -> "the tracker asked to wait ${retryAfter.inWholeSeconds}s"
    TrackerFailure.Unauthorized -> "the tracker rejected the token, sign in again"
    is TrackerFailure.Rejected -> reason
  }
