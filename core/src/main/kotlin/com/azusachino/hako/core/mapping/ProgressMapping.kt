package com.azusachino.hako.core.mapping

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId

/** Local progress in the kind's unit to the tracker's own unit, and back. */
object ProgressMapping {
  /**
   * The tracker's progress for a local value, or `null` when the tracker gets status only: a book's
   * pages go to Hardcover, and Bangumi receives a book's status alone. Anime adds the link's
   * offset.
   */
  fun toRemote(tracker: TrackerId, kind: Kind, progress: Int, offset: Int = 0): Int? =
    when {
      kind == Kind.BOOK && tracker == TrackerId.BANGUMI -> null
      kind == Kind.ANIME -> progress + offset
      else -> progress
    }

  fun toLocal(tracker: TrackerId, kind: Kind, remoteProgress: Int, offset: Int = 0): Int =
    when (kind) {
      Kind.ANIME -> (remoteProgress - offset).coerceAtLeast(0)
      Kind.MANGA,
      Kind.BOOK -> remoteProgress
    }
}
