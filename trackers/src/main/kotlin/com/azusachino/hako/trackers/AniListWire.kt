package com.azusachino.hako.trackers

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * The GraphQL payloads and answers these operations read. Every field is named as AniList's schema
 * names it (introspected from `https://graphql.anilist.co`); the client parses with
 * `ignoreUnknownKeys`, so a field AniList adds later is not a break.
 */

/** One answer: `data` is the operation's object (or null), `errors` what AniList refused. */
@Serializable
internal data class AniListEnvelope(
  val data: JsonElement? = null,
  val errors: List<AniListError> = emptyList(),
)

/** An entry of `errors`. `status` is the HTTP status AniList means, even when it sent another. */
@Serializable internal data class AniListError(val message: String = "", val status: Int? = null)

@Serializable
internal data class AniListViewerData(@SerialName("Viewer") val viewer: AniListViewer? = null)

/** `User`: the account. */
@Serializable internal data class AniListViewer(val id: Int = 0, val name: String = "")

@Serializable internal data class AniListPageData(@SerialName("Page") val page: AniListPage? = null)

@Serializable internal data class AniListPage(val media: List<AniListMedia> = emptyList())

/**
 * `Media`: an anime's `episodes`, a manga's `chapters` and `volumes`, which are the item's `total`,
 * plus the `title` and `coverImage` AC-26 shows (<https://docs.anilist.co/reference/object/media>).
 */
@Serializable
internal data class AniListMedia(
  val id: Int,
  val title: AniListMediaTitle? = null,
  val coverImage: AniListCoverImage? = null,
  val episodes: Int? = null,
  val chapters: Int? = null,
  val volumes: Int? = null,
  /** `MediaFormat`, asked for by the search alone. */
  val format: String? = null,
  /**
   * `FuzzyDate`: any part can be missing (<https://docs.anilist.co/reference/object/fuzzydate>).
   * Kept as raw JSON so a value or part in another JSON type reads as absent instead of failing the
   * whole list (AC-95).
   */
  val startDate: JsonElement? = null,
)

/** AC-95: one `FuzzyDate` part read leniently; a value in another JSON type reads as absent. */
internal fun JsonElement?.fuzzyDatePart(key: String): Int? =
  ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

/**
 * `MediaCoverImage`: the cover at each size. Its own description says `extraLarge` is the largest
 * and that `large` is sent instead when that size is not available
 * (<https://docs.anilist.co/reference/object/mediacoverimage>).
 */
@Serializable
internal data class AniListCoverImage(val extraLarge: String? = null, val large: String? = null)

/**
 * `MediaTitle`: the media's names per language, which AC-26 maps to `Titles.original` (`native`),
 * `romaji` and `english` (<https://docs.anilist.co/reference/object/mediatitle>).
 */
@Serializable
internal data class AniListMediaTitle(
  val romaji: String = "",
  val english: String? = null,
  val native: String = "",
)

@Serializable
internal data class AniListEntryData(@SerialName("MediaList") val entry: AniListEntry? = null)

/**
 * `MediaList`: one of the account's entries. `updatedAt` is Unix seconds; `media` is the related
 * `Media`, asked for only to carry its title and cover alongside the entry (AC-26).
 */
@Serializable
internal data class AniListEntry(
  val mediaId: Int,
  val status: String? = null,
  val progress: Int? = null,
  val updatedAt: Int? = null,
  val media: AniListMedia? = null,
)

@Serializable
internal data class AniListCollectionData(
  @SerialName("MediaListCollection") val collection: AniListCollection? = null,
)

/** `MediaListCollection`: the account's lists, the status ones and the custom ones alike. */
@Serializable internal data class AniListCollection(val lists: List<AniListList> = emptyList())

@Serializable internal data class AniListList(val entries: List<AniListEntry> = emptyList())

@Serializable
internal data class AniListSaveData(
  @SerialName("SaveMediaListEntry") val saved: AniListSaved? = null,
)

@Serializable internal data class AniListSaved(val id: Int = 0)
