package com.azusachino.hako.item

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Relation
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.plugin.TrackerPluginRegistry
import dev.zacsweers.metro.Inject

/**
 * AC-32's domain half: the item's related works, read through `Tracker.related` for every link the
 * app holds a token for. It holds no state — [ItemPresenter] keeps the section's state and this
 * class answers one question, from the trackers [HakoRepository] reads and writes with.
 *
 * Nothing here is stored: a relation is the tracker's display data (AC-27) and the sync rules never
 * write it back, so the section is read once per screen and forgotten. The token is the same
 * [TokenStore] every other screen reads (AC-1) — `related` answers an empty list by default, so a
 * tracker with nothing to report costs no request; a public-search plugin signed out is asked with
 * the blank token (AC-59), while an auth-gated one is simply not asked.
 */
@Inject
class RelatedWorks(
  private val trackers: Map<TrackerId, Tracker>,
  private val tokens: TokenStore,
  /** AC-59: the descriptor tells a public-search plugin from an auth-gated one. */
  private val registry: TrackerPluginRegistry,
) {
  /**
   * AC-32: every relation the item's linked trackers report for it. A link without a stored token
   * is signed out and is not asked; when no link has one the section has nothing to show, which is
   * the same settled-empty answer as an item with no relations at all.
   *
   * One request per linked tracker, each with that tracker's own token. Relations are de-duplicated
   * by (tracker, remote id), and a relation whose kind is `null` — a music or game subject, which
   * hako does not collect — is dropped rather than drawn as a card that could never be added.
   */
  suspend fun of(item: Item): ItemScreen.Related {
    // AC-59: a public-search plugin (Bangumi, AniList) is asked with the blank token when the
    // owner is signed out — `token.orEmpty()`, no short-circuit, so a 0-tracker user's relations
    // still load; an auth-gated plugin (Hardcover) without a token is not asked at all.
    val asked =
      item.links.mapNotNull { link ->
        val token = tokens.token(link.tracker)
        val public = registry.plugin(link.tracker)?.searchRequiresAuth == false
        if (token == null && !public) return@mapNotNull null
        link to token.orEmpty()
      }
    if (asked.isEmpty()) return ItemScreen.Related()

    val cards = mutableListOf<ItemScreen.RelatedCard>()
    var failed = false
    for ((link: Link, token: String) in asked) {
      val client = trackers[link.tracker] ?: continue
      when (val read = client.related(token, link.remoteId)) {
        is TrackerResult.Failed -> failed = true
        is TrackerResult.Ok ->
          cards += read.value.mapNotNull { relation -> relation.card(link.tracker) }
      }
    }
    return ItemScreen.Related(
      cards = if (failed) emptyList() else cards.distinctBy { it.tracker to it.remoteId },
      failed = failed,
    )
  }
}

/**
 * AC-32: one relation as the card the detail page draws — the tracker that reported it, the related
 * work's own id and kind, the relation label exactly as the tracker gave it (AC-27), and the name
 * and cover to draw. `null` when the related work is not one of the three kinds hako tracks.
 */
private fun Relation.card(tracker: TrackerId): ItemScreen.RelatedCard? {
  val related = this.kind ?: return null
  return ItemScreen.RelatedCard(
    tracker = tracker,
    remoteId = remoteId,
    kind = related,
    // AC-26: the name in the owner's language first, and the related work's id rather than a
    // blank card when the tracker sent no name at all.
    title = titles.display(preferLocalized = true) ?: remoteId,
    relation = relation,
    coverUrl = coverUrl,
  )
}
