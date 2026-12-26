package com.azusachino.hako.trackers

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/**
 * The Bangumi v0 payloads these operations read, named as the OpenAPI document names them
 * (`https://github.com/bangumi/api`, `open-api/v0.yaml`, published at
 * <https://bangumi.github.io/api/>). Only the fields the client needs are declared; the client
 * parses with `ignoreUnknownKeys`, so a new field is not a break. Every field below is covered by a
 * query the client sends: the API documents no field selection, so a page is asked for whole and
 * nothing is requested that this file does not read.
 */
@Serializable
internal data class BangumiUser(
  val username: String = "",
  val nickname: String = "",
)

/** `Page` and `Paged_*`: the same offset pagination envelope on every list endpoint. */
@Serializable
internal data class BangumiPage<T>(
  val total: Int = 0,
  val limit: Int = 0,
  val offset: Int = 0,
  val data: List<T> = emptyList(),
)

/**
 * `Images`, the cover sizes a subject carries (`Images` in `open-api/v0.yaml`, all five required:
 * `large`, `common`, `medium`, `small`, `grid`). The schema types them as strings, and the API
 * sends an empty one when a subject has no cover, so a blank is read as absent. Source:
 * <https://bangumi.github.io/api/>.
 */
@Serializable
internal data class BangumiImages(
  val large: String = "",
  val common: String = "",
  val medium: String = "",
) {
  /**
   * The cover AC-26 shows, widest first: `large`, then `common`, then `medium`. A blank comes back
   * as `null` rather than an empty URL, so a coverless subject reads as having no cover.
   */
  val cover: String?
    get() = listOf(large, common, medium).firstOrNull { it.isNotBlank() }
}

/**
 * `Subject`, the search result and the detail answer alike. `name` is the original title, `name_cn`
 * the Chinese one; `total_episodes` is the database's chapter count, `eps`/`volumes` the wiki's
 * (the schema says a book's `eps` is its 话数); `images` carries the covers AC-26 shows. The display
 * fields the detail read maps — `summary`, `date`, `tags`, `rating` — are optional here with empty
 * defaults, so the list answers that omit them parse unchanged. Source:
 * <https://bangumi.github.io/api/>.
 */
@Serializable
internal data class BangumiSubject(
  val id: Int,
  val name: String = "",
  @SerialName("name_cn") val nameCn: String = "",
  @SerialName("total_episodes") val totalEpisodes: Int = 0,
  val eps: Int = 0,
  val volumes: Int = 0,
  val infobox: List<BangumiInfoboxItem> = emptyList(),
  /** `Subject.platform`: an anime's broadcast form, a book wiki entry's 漫画 / 小说 / 画集. */
  val platform: String = "",
  /** `Subject.images`, required by the schema; nullable here so a partial answer still parses. */
  val images: BangumiImages? = null,
  /** `Subject.summary`: the wiki's description, the detail page's description section. */
  val summary: String = "",
  /**
   * `Subject.date`: the air date, `YYYY-MM-DD`; empty or `null` when the wiki has none. Read as raw
   * JSON so a value in another type is absent, never a decode failure (AC-95).
   */
  val date: JsonElement? = null,
  /** `Subject.tags`, most-used first; the detail page draws the first ones as chips. */
  val tags: List<BangumiTag> = emptyList(),
  /** `Subject.rating`, nullable here so an unrated subject still parses. */
  val rating: BangumiRating? = null,
)

/** `Subject.tags[]`: one wiki tag — the name is what the page draws, the count its rank. */
@Serializable internal data class BangumiTag(val name: String = "", val count: Int = 0)

/** `Subject.rating`: the community's score; the rest (rank, vote counts) the page leaves. */
@Serializable internal data class BangumiRating(val score: Double = 0.0)

/**
 * `SlimSubject`: the subject summary a collection entry embeds. It documents no `platform`, which
 * is why AC-19's manga-or-book rule reads the subject itself (see [Collected]); it does document
 * `name`, `name_cn` and `images`, which is where a collection entry's titles and cover come from.
 * Source: <https://bangumi.github.io/api/>.
 */
@Serializable
internal data class BangumiSlimSubject(
  val id: Int = 0,
  val type: Int = 0,
  val name: String = "",
  @SerialName("name_cn") val nameCn: String = "",
  val eps: Int = 0,
  val volumes: Int = 0,
  val images: BangumiImages? = null,
  /**
   * `SlimSubject.date`: the release date, `YYYY-MM-DD`, optional
   * (<https://bangumi.github.io/api/>). Read as raw JSON so a value in another type is absent,
   * never a decode failure (AC-95).
   */
  val date: JsonElement? = null,
)

/** AC-95: a string field read leniently — another JSON type reads as absent, never a failure. */
internal fun JsonElement?.lenientText(): String? =
  (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `v0_subject_relation` (`SubjectRelation` in the OpenAPI document): one work a subject relates to,
 * as `getRelatedSubjectsBySubjectId` returns it. Its `id` and `type` are the related subject's own
 * (`SubjectType`, the same numbers a search filter takes), `relation` is the wiki's label for the
 * link (前传, 续集, 改编, ...), and `images` and the two names are the display fields AC-26 maps
 * elsewhere. The schema documents no `platform`, so a book-wiki relation cannot be split into manga
 * or book here. Source: <https://bangumi.github.io/api/>.
 */
@Serializable
internal data class BangumiSubjectRelation(
  val id: Int,
  val type: Int = 0,
  val name: String = "",
  @SerialName("name_cn") val nameCn: String = "",
  val relation: String = "",
  val images: BangumiImages? = null,
)

/**
 * `GET /p1/trending/subjects`'s envelope on Bangumi's next-generation host (`next.bgm.tv`): a
 * ranked page whose every entry wraps the subject that earned it. The p1 payloads name their fields
 * in camelCase (`nameCN`, unlike the v0 schema's `name_cn`) — each host's own document is the
 * source for its own names, so nothing here is shared with the v0 wire. The client parses with
 * `ignoreUnknownKeys`, so the fields it does not read (`info`, `metaTags`, `rating`, `platform`)
 * are not declared. Shape checked against a live `GET
 * https://next.bgm.tv/p1/trending/subjects?type=2&limit=2` (read-only, no auth).
 */
@Serializable
internal data class BangumiTrendingPage(
  val data: List<BangumiTrendingEntry> = emptyList(),
  val total: Int = 0,
)

/**
 * One trending entry: the subject, and the activity count that ranked it (which the client leaves).
 */
@Serializable
internal data class BangumiTrendingEntry(
  val subject: BangumiTrendingSubject? = null,
  val count: Int = 0,
)

/** The trending subject's fields the client reads: the id, both names, and the covers. */
@Serializable
internal data class BangumiTrendingSubject(
  val id: Int,
  val type: Int = 0,
  val name: String = "",
  @SerialName("nameCN") val nameCn: String = "",
  val images: BangumiImages? = null,
)

/**
 * One entry of `GET /p1/calendar`'s answer on the next-generation host (design.md §5.2, §14 slice
 * 3): the subject airing that day — the same p1 subject shape trending wraps, camelCase names and
 * all — and the watcher count that ranks it (which the client leaves). Shape checked against a live
 * `GET https://next.bgm.tv/p1/calendar` (read-only, no auth).
 */
@Serializable
internal data class BangumiCalendarEntry(
  val subject: BangumiTrendingSubject? = null,
  val watchers: Int = 0,
)

/** `WikiV0`: the typed key/value list a subject's wiki page carries, the book ISBN among it. */
@Serializable
internal data class BangumiInfoboxItem(
  val key: String = "",
  val value: JsonElement = JsonPrimitive(""),
)

/** `UserSubjectCollection`: one entry of the user's collection, with the episode progress. */
@Serializable
internal data class BangumiCollection(
  @SerialName("subject_id") val subjectId: Int,
  val type: Int = 0,
  @SerialName("ep_status") val epStatus: Int = 0,
  @SerialName("updated_at") val updatedAt: String = "",
  @SerialName("subject_type") val subjectType: Int = 0,
  val subject: BangumiSlimSubject? = null,
)

/** `Episode`. `sort` orders episodes inside a subject and is what progress counts. */
@Serializable
internal data class BangumiEpisode(
  val id: Int = 0,
  val sort: Double = 0.0,
)

/** `UserEpisodeCollection`: one episode plus whether the user has marked it watched (`type` 2). */
@Serializable
internal data class BangumiEpisodeCollection(
  val episode: BangumiEpisode = BangumiEpisode(),
  val type: Int = 0,
)
