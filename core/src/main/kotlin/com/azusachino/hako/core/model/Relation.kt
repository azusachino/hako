package com.azusachino.hako.core.model

/**
 * One work a subject relates to, as the tracker reports the relation (AC-27): the related subject's
 * own id and kind, the tracker's label for the relation, and the display data the tracker sent
 * beside it.
 *
 * Display data only, on the same terms as [Candidate.coverUrl] and [Titles]: the synced fields stay
 * status and progress, so nothing here is ever written back to a tracker (intent, v0.2 scope).
 */
data class Relation(
  /** The related subject's id on the tracker that reported it. */
  val remoteId: String,
  /**
   * The related subject's kind, or `null` when it is not one of the three kinds hako tracks: a
   * relation can name a music or game subject, which no tracker here collects.
   */
  val kind: Kind?,
  /**
   * The tracker's own label for the relation, exactly as given — Bangumi's `relation` is Chinese
   * text such as 前传 (prequel), 续集 (sequel) or 改编 (adaptation). Kept verbatim with no translation
   * table, so a label this project has never seen still reads as what the tracker said.
   */
  val relation: String,
  /** The related subject's names per language, mapped from the same fields a search result maps. */
  val titles: Titles = Titles(),
  /** The cover image URL, widest size first, as [Candidate.coverUrl]. */
  val coverUrl: String? = null,
)
