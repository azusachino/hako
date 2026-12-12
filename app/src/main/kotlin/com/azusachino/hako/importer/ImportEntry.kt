package com.azusachino.hako.importer

import com.azusachino.hako.accounts.label
import com.azusachino.hako.core.model.TrackerId

/**
 * AC-50 and AC-51: who the import is offered to, where the import runs from, and whose collection a
 * run reads.
 *
 * AC-50's offer belongs to the first sign-in to Bangumi or AniList — the two trackers hako keeps a
 * collection for — and it names that tracker's own collection. Accepting it therefore runs the
 * import on the same tracker's collection ([counterpart] is then the tracker whose entries are
 * offered as the match), and AC-51's *Import collection* sits on each of their rows, because each
 * one now names a collection the run reads. Hardcover has neither: its sign-in and its row promise
 * no import.
 */
object ImportEntry {
  /** AC-50: a sign-in to one of these two offers the import once; Hardcover's offers nothing. */
  fun offersAfterSignIn(tracker: TrackerId): Boolean = importsCollection(tracker)

  /** AC-51: the tracker whose row carries *Import collection*, the collection a run reads. */
  fun importsCollection(tracker: TrackerId): Boolean =
    tracker == TrackerId.BANGUMI || tracker == TrackerId.ANILIST

  /**
   * AC-20 and AC-50: the tracker whose entries a run on [tracker]'s collection offers as the match
   * — the other side of the same pair — or `null` when [tracker] keeps no collection to import.
   */
  fun counterpart(tracker: TrackerId): TrackerId? =
    when (tracker) {
      TrackerId.BANGUMI -> TrackerId.ANILIST
      TrackerId.ANILIST -> TrackerId.BANGUMI
      TrackerId.HARDCOVER -> null
    }

  /** AC-50: the one question the offer asks, with that collection's size as N. */
  fun question(tracker: TrackerId, count: Int): String =
    "Bring in your $count titles from ${tracker.label()}?"
}
