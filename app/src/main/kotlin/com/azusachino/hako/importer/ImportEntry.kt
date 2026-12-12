package com.azusachino.hako.importer

import com.azusachino.hako.accounts.label
import com.azusachino.hako.core.model.TrackerId

/**
 * AC-50 and AC-51: who the import is offered to, and where the import runs from.
 *
 * AC-50's offer belongs to the first sign-in to Bangumi or AniList — the two trackers a collection
 * can come from — and the one import hako runs reads Bangumi's collection, its anime and its book
 * wiki together, and matches each entry on AniList (AC-19 to AC-21). So either sign-in is offered
 * the import, while *Import collection* sits on Bangumi's row: it names the collection the run
 * would read, and no other tracker's row promises one.
 */
object ImportEntry {
  /** AC-50: a sign-in to one of these two offers the import once; Hardcover's offers nothing. */
  fun offersAfterSignIn(tracker: TrackerId): Boolean =
    tracker == TrackerId.BANGUMI || tracker == TrackerId.ANILIST

  /** AC-51: the tracker whose row carries *Import collection*, the collection the run reads. */
  fun importsCollection(tracker: TrackerId): Boolean = tracker == TrackerId.BANGUMI

  /** AC-50: the one question the offer asks, with that collection's size as N. */
  fun question(tracker: TrackerId, count: Int): String =
    "Bring in your $count titles from ${tracker.label()}?"
}
