package com.azusachino.hako.item

import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.trackers.SubjectDetail
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * The session's last successful subject reads, in memory only: one entry per tracker and remote id
 * (both sites number their works), so revisiting an item's page within the session draws the
 * description from the cache instead of asking the tracker again (the Explore tab's session cache,
 * same reasoning — don't spend a tracker twice on what is already drawn). A failed read is not
 * kept, so the next visit asks again; a process death clears everything — no disk cache.
 *
 * One app-scoped instance: the presenters come and go with the page, the session does not.
 */
@SingleIn(AppScope::class)
@Inject
class SubjectSessionCache {
  private val subjects = mutableMapOf<Pair<TrackerId, String>, ItemScreen.Subject>()

  /** The subject the session last read for this link, or `null` when it has none. */
  fun subject(tracker: TrackerId, remoteId: String): ItemScreen.Subject? =
    subjects[tracker to remoteId]

  fun put(tracker: TrackerId, remoteId: String, subject: ItemScreen.Subject) {
    subjects[tracker to remoteId] = subject
  }
}

/**
 * docs/spec.md's subject display data, as the pages draw it: the client's answer trimmed to what a
 * detail page shows — the tags cut to the chips the description draws, a blank field reading as
 * absent. The item's and the remote work's page share the one mapping.
 */
internal fun SubjectDetail.drawn(source: TrackerId): ItemScreen.Subject =
  ItemScreen.Subject(
    summary = summary,
    tags = tags,
    date = date?.takeIf { it.isNotBlank() },
    platform = platform?.takeIf { it.isNotBlank() },
    score = score,
    totalEpisodes = totalEpisodes,
    source = source,
  )
