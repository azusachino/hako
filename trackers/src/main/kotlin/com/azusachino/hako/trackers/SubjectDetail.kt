package com.azusachino.hako.trackers

/**
 * A subject's read-only display facts, as [BangumiTracker.subject] and [HardcoverTracker.subject]
 * answer them: everything the Detail page draws beside the local item that no sync field carries —
 * the summary and tags to describe it, the air date and platform to place it, the rating to weigh
 * it, and the episode count (docs/spec.md's read-only display data: hako never writes any of this
 * back).
 */
data class SubjectDetail(
  /** The summary, newlines and all, as the tracker wrote it; empty when it has none. */
  val summary: String,
  /** The tags, most-used first. */
  val tags: List<String>,
  /** The air date, `YYYY-MM-DD`, or `null` when the wiki has none. */
  val date: String?,
  /** The platform — `TV`, `Web`, 漫画 — or `null` when the wiki has none. */
  val platform: String?,
  /** The community rating on the tracker's own scale, or `null` when not enough votes name one. */
  val score: Double?,
  /**
   * The database's episode count, `total_episodes` falling back to `eps` (the wiki's own count), or
   * `null` when neither is known.
   */
  val totalEpisodes: Int?,
)
