package com.azusachino.hako.trackers

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerPlugin

/**
 * The three plugins this module implements, as `:core`'s [TrackerPlugin] describes them (AC-72).
 * `:app`'s registry pairs each descriptor with its [com.azusachino.hako.core.model.Tracker] by
 * [TrackerPlugin.id], so Global Search, the Add & Track sheet and Settings -> Trackers work through
 * one description instead of branching on a [TrackerId].
 *
 * The search gate is AC-59's: Bangumi's v0 marks its public reads `OptionalHTTPBearer` —
 * authentication is not required, it only hides sensitive content
 * (<https://bangumi.github.io/api/>, `open-api/v0.yaml` in <https://github.com/bangumi/api>) — and
 * AniList answers public anime and manga data without authentication
 * (<https://docs.anilist.co/guide/auth/>, "Do I need authentication?"). Both therefore search
 * signed out. Hardcover puts the `authorization` header on every request
 * (<https://docs.hardcover.app/api/getting-started/>), so its search needs the token.
 */
object TrackerPlugins {
  /** The book wiki holds manga and novels together, so one descriptor covers all three kinds. */
  val bangumi: TrackerPlugin =
    TrackerPlugin(
      id = TrackerId.BANGUMI,
      displayName = "Bangumi",
      kinds = setOf(Kind.ANIME, Kind.MANGA, Kind.BOOK),
      searchRequiresAuth = false,
      importCapable = true,
      linkUrlTemplate = "https://bgm.tv/subject/{id}",
    )

  /**
   * AniList holds anime and manga; a book has no `MediaType` there. Its entry URLs differ by kind
   * (`/anime/{id}`, `/manga/{id}`), which one `{id}` template cannot say, so no link URL is known.
   */
  val anilist: TrackerPlugin =
    TrackerPlugin(
      id = TrackerId.ANILIST,
      displayName = "AniList",
      kinds = setOf(Kind.ANIME, Kind.MANGA),
      searchRequiresAuth = false,
      importCapable = true,
    )

  val hardcover: TrackerPlugin =
    TrackerPlugin(
      id = TrackerId.HARDCOVER,
      displayName = "Hardcover",
      kinds = setOf(Kind.BOOK),
      searchRequiresAuth = true,
      importCapable = true,
    )

  /** The descriptors in `docs/intent.md`'s trackers-table order. */
  val all: List<TrackerPlugin> = listOf(bangumi, anilist, hardcover)
}
