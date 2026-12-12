package com.azusachino.hako.trackers

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/**
 * The Bangumi v0 payloads these operations read, named as the OpenAPI document names them
 * (`https://github.com/bangumi/api`, `open-api/v0.yaml`). Only the fields the client needs are
 * declared; the client parses with `ignoreUnknownKeys`, so a new field is not a break.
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
 * `Subject`, the search result and the detail answer alike. `name` is the original title, `name_cn`
 * the Chinese one; `total_episodes` is the database's chapter count, `eps`/`volumes` the wiki's
 * (the schema says a book's `eps` is its 话数).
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
)

/**
 * `SlimSubject`: the subject summary a collection entry embeds. It documents no `platform`, which
 * is why AC-19's manga-or-book rule reads the subject itself (see [Collected]).
 */
@Serializable
internal data class BangumiSlimSubject(
  val id: Int = 0,
  val type: Int = 0,
  val name: String = "",
  @SerialName("name_cn") val nameCn: String = "",
  val eps: Int = 0,
  val volumes: Int = 0,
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
