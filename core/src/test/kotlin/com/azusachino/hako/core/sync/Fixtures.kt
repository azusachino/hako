package com.azusachino.hako.core.sync

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.TrackerId
import java.time.Instant

/** The test clock's zero. No test reads the real clock. */
val T0: Instant = Instant.parse("2026-12-12T00:00:00Z")

val T1: Instant = T0.plusSeconds(60)

val T2: Instant = T1.plusSeconds(60)

val tokens: Map<TrackerId, String> =
  mapOf(TrackerId.BANGUMI to "t-bangumi", TrackerId.ANILIST to "t-anilist")

fun link(
  tracker: TrackerId,
  offset: Int = 0,
  confirmed: RemoteEntry? = null,
  owed: OwedWrite? = null,
): Link = Link(tracker, "remote-$tracker", offset, confirmed, owed)

fun remote(
  tracker: TrackerId,
  status: Status = Status.CURRENT,
  progress: Int? = null,
  updatedAt: Instant = T0,
): RemoteEntry = RemoteEntry("remote-$tracker", status, progress, updatedAt)

fun anime(
  status: Status = Status.CURRENT,
  progress: Int = 3,
  total: Int? = 12,
  statusChangedAt: Instant = T0,
  links: List<Link> = listOf(link(TrackerId.BANGUMI), link(TrackerId.ANILIST)),
): Item = Item("a1", Kind.ANIME, status, progress, total, statusChangedAt, links)

fun state(item: Item): SyncState = SyncState(listOf(item))
