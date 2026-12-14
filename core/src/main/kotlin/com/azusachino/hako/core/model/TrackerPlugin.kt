package com.azusachino.hako.core.model

/**
 * A registered sync and catalog backend, as `:core` describes it (AC-72): everything Global Search,
 * the Add & Track sheet, the TrackingSheet and Settings -> Trackers need to work through one
 * registry instead of branching on [TrackerId]. The implementations and their registry live in
 * `:app`/`:trackers` (later slices); `:core` owns only the shape.
 *
 * [searchRequiresAuth] is the auth gate AC-59 names: Bangumi and AniList search publicly when the
 * token is blank, Hardcover does not. [linkUrlTemplate] carries one `{id}` placeholder for the
 * entry's remote id, so every screen can offer *Open URL* without knowing the tracker.
 */
data class TrackerPlugin(
  val id: TrackerId,
  val displayName: String,
  val kinds: Set<Kind>,
  /** True when searching needs a signed-in token; false for public-search plugins. */
  val searchRequiresAuth: Boolean = false,
  /** True when the plugin can read the owner's collection for import (AC-50, AC-51). */
  val importCapable: Boolean = false,
  /** A URL template with one `{id}` placeholder, or the empty string when none is known. */
  val linkUrlTemplate: String = "",
) {
  fun supports(kind: Kind): Boolean = kind in kinds

  fun linkUrl(remoteId: String): String =
    if (linkUrlTemplate.isEmpty()) "" else linkUrlTemplate.replace("{id}", remoteId)
}
