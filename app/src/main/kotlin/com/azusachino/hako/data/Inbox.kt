package com.azusachino.hako.data

import com.azusachino.hako.add.label
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId

/**
 * AC-22: one pulled collection entry that matches no link, as the inbox screen reads it. The three
 * answers are `link` (add a link on an existing item), `new` (make an item from it) and `ignore`
 * (keep the row, marked, so the next pull does not offer it again).
 */
data class InboxEntry(
  val tracker: TrackerId,
  val remoteId: String,
  val title: String,
  val kind: Kind,
  val status: Status,
  val progress: Int?,
  val updatedAt: java.time.Instant,
  /**
   * AC-69's cover and names, stored with the row by the pull (slice 4b) and shown by TriageSheet.
   */
  val coverUrl: String? = null,
  val titles: Titles? = null,
) {
  /** AC-22: the row's name. A collection read carries no title, so the fallback names the entry. */
  val label: String
    get() = title.ifBlank { "${tracker.label()} #$remoteId" }

  /** The state the entry was pulled with, which a link or a new item starts confirmed from. */
  fun confirmation(): RemoteEntry =
    RemoteEntry(remoteId = remoteId, status = status, progress = progress, updatedAt = updatedAt)
}

internal fun InboxEntity.toModel(): InboxEntry =
  InboxEntry(tracker, remoteId, title, kind, status, progress, updatedAt, coverUrl, titles)

/** AC-22's answers all start from a link born confirmed from the pulled entry (rule 9). */
internal fun InboxEntry.link(): Link =
  Link(tracker = tracker, remoteId = remoteId, confirmed = confirmation())
