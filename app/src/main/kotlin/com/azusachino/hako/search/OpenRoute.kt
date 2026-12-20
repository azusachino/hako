package com.azusachino.hako.search

import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.item.WorkScreen
import com.slack.circuit.runtime.screen.Screen

/**
 * Where a tapped work goes (owner request 2026-12-20: "why not display a detail page for the work?
 * then add to tracking features"): the item when the collection already links it, by (tracker,
 * remote id) — the badge's own key — and the work's own detail page otherwise, carrying the pick
 * whole so its *Add to tracking* opens exactly the pre-filled add sheet this tap used to open
 * directly. One decision for Explore's cards and Global Search's rows alike.
 */
internal fun SearchScreen.Row.openTarget(ownedBy: Map<Pair<TrackerId, String>, String>): Screen {
  ownedBy[tracker to remoteId]?.let {
    return ItemScreen(it)
  }
  return WorkScreen(
    tracker = tracker,
    remoteId = remoteId,
    title = title,
    pick =
      AddScreen.Prefill(
        tracker = tracker,
        remoteId = remoteId,
        kind = kind,
        // The pick keeps the tracker's own name, which is what the sheet records (AC-9); the
        // page's headline is the tapped row's own.
        title = pickTitle,
        // The original-language name itself, the one queryFor prefers for a Bangumi pick — not
        // the row's secondary line, which names the owner's language.
        original = titles.original?.takeIf { it.isNotBlank() } ?: originalTitle,
        coverUrl = coverUrl,
        total = total,
        // AC-58: the pick's names per language ride along when the tracker sent any, so the item
        // stores its own titles; a candidate that carried none opens the flow without.
        names =
          titles
            .takeIf { it != Titles() }
            ?.let {
              AddScreen.Prefill.Names(
                original = it.original,
                localized = it.localized,
                romaji = it.romaji,
                english = it.english,
              )
            },
      ),
  )
}

/** The `In Collection` index: every link the collection holds, to the item that owns it. */
internal fun List<Item>.ownedBy(): Map<Pair<TrackerId, String>, String> = buildMap {
  for (item in this@ownedBy) {
    for (link in item.links) put(link.tracker to link.remoteId, item.id)
  }
}
