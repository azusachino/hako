package com.azusachino.hako.trackers

import com.azusachino.hako.core.mapping.AniListStatus
import com.azusachino.hako.core.mapping.StatusMapping
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.ReleaseDate
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.model.Viewer
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.request.accept
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

/**
 * AniList, through its GraphQL API. Source: <https://docs.anilist.co> — every request is a `POST`
 * to [BASE_URL] carrying `query` and `variables`, and every query below was checked against the
 * schema the public endpoint introspects (`__type`), not written from memory.
 *
 * The client is stateless except for one cache the API forces: `MediaList` and
 * `MediaListCollection` address the account by id and never infer it from the token, so a token's
 * viewer is remembered after `Viewer { id name }`.
 */
class AniListTracker(
  engine: HttpClientEngine,
  private val appVersion: String = HakoClient.VERSION,
) : Tracker {
  override val id: TrackerId = TrackerId.ANILIST

  private val http = HttpClient(engine) { expectSuccess = false }
  private val json = Json { ignoreUnknownKeys = true }

  private val viewers = ConcurrentHashMap<String, AniListViewer>()

  /** `Viewer { id name }`: the account a pasted token belongs to, and the id `read` addresses. */
  override suspend fun viewer(token: String): TrackerResult<Viewer> =
    when (val account = viewerOf(token)) {
      is TrackerResult.Failed -> account
      is TrackerResult.Ok -> TrackerResult.Ok(Viewer(account.value.name))
    }

  /**
   * `Page.media`, the one search AniList offers: a keyword plus the kind's `MediaType`. Manga and
   * light novels share that type — a light novel is `format: NOVEL` inside `type: MANGA` — so the
   * query filters on the type alone and lets both through. A book has no AniList counterpart (its
   * `MediaType` has two values), so it is answered without a request.
   */
  override suspend fun search(
    token: String,
    kind: Kind,
    query: String,
  ): TrackerResult<List<Candidate>> {
    if (kind == Kind.BOOK) return TrackerResult.Ok(emptyList())
    val variables = buildJsonObject {
      put("search", query)
      put("type", mediaType(kind))
    }
    return call(token, QUERY_SEARCH, variables) { data ->
      val page =
        json.decodeFromJsonElement<AniListPageData>(data).page
          ?: malformed("AniList returned no search page")
      page.media.map { it.candidate(kind) }
    }
  }

  /**
   * `Page(page:, perPage:)` on `media(type: ANIME, sort: TRENDING_DESC, isAdult: false)` —
   * AniList's own trending order, the one its browse page shows, adult media excluded
   * (<https://docs.anilist.co/guide/graphql/queries/media>, the browse page's query; `Page`'s
   * `perPage` max is 50, <https://docs.anilist.co/reference/query>). Paged by page number, not an
   * offset: AniList's `Page` takes `page` and `perPage`. It is unauthenticated — the endpoint
   * answers public anime data signed out, so no `Authorization` header goes out at all, the same
   * way a signed-out public search reads it (AC-59). A trending media is mapped exactly as a search
   * result is ([candidate]), the widest cover and every name — the Explore grid displays the native
   * one first, the owner's preference, the romaji one behind it — and the episode count rides along
   * where AniList keeps one, so a trending card opens the same flow a search result opens with the
   * same total a search result carries (design.md §5.3, §14 slice 4).
   */
  suspend fun trending(
    page: Int,
    perPage: Int,
    season: String? = null,
    seasonYear: Int? = null,
  ): TrackerResult<List<Candidate>> {
    val variables = buildJsonObject {
      put("page", page)
      put("perPage", perPage)
      season?.let { put("season", it) }
      seasonYear?.let { put("seasonYear", it) }
    }
    val query =
      when {
        seasonYear == null -> QUERY_TRENDING
        season == null -> QUERY_TRENDING_YEAR
        else -> QUERY_TRENDING_SEASON
      }
    // The blank token: trending is public data, so the exchange sends no header.
    return call("", query, variables) { data ->
      val trendingPage =
        json.decodeFromJsonElement<AniListPageData>(data).page
          ?: malformed("AniList returned no trending page")
      trendingPage.media.map { it.candidate(Kind.ANIME) }
    }
  }

  /**
   * A candidate's title is the English name or, untranslated, the romaji one; the alternate the
   * native title (AC-6 searches AniList by a Bangumi subject's original name). `total` is the
   * media's own count in the item's unit. AC-26 adds the cover and every title it has.
   */
  private fun AniListMedia.candidate(kind: Kind): Candidate {
    val titles = title ?: malformed("AniList returned media $id with no title")
    val name = titles.english?.takeIf { it.isNotBlank() } ?: titles.romaji
    if (name.isBlank()) malformed("AniList returned media $id with no name")
    return Candidate(
      remoteId = id.toString(),
      title = name,
      alternateTitle = titles.native.takeIf { it.isNotBlank() && it != name },
      total =
        when (kind) {
          Kind.ANIME -> episodes
          Kind.MANGA,
          Kind.BOOK -> chapters ?: volumes
        }?.takeIf { it > 0 },
      coverUrl = coverUrl(),
      titles = titles.perLanguage(),
      format = format?.let(::formatName),
      year = startDate.fuzzyDatePart("year"),
    )
  }

  /**
   * `MediaFormat` (<https://docs.anilist.co/reference/enum/mediaformat>) in the owner's words. A
   * `NOVEL` is a light novel inside `type: MANGA`, which its name alone would not show. A value
   * AniList adds later reads as it was sent.
   */
  private fun formatName(format: String): String =
    when (format) {
      "TV_SHORT" -> "TV short"
      "MOVIE" -> "Movie"
      "SPECIAL" -> "Special"
      "MUSIC" -> "Music"
      "MANGA" -> "Manga"
      "NOVEL" -> "Light novel"
      "ONE_SHOT" -> "One-shot"
      else -> format
    }

  /**
   * `coverImage`: `extraLarge`, the largest size, falling back to the `large` AniList sends when it
   * has no `extraLarge`; a media with neither is a null cover, not a failure.
   */
  private fun AniListMedia.coverUrl(): String? =
    coverImage?.extraLarge?.takeIf { it.isNotBlank() }
      ?: coverImage?.large?.takeIf { it.isNotBlank() }

  /** `title`: AC-26's three names; a blank one is absent, as if AniList had sent nothing. */
  private fun AniListMediaTitle.perLanguage(): Titles =
    Titles(
      original = native.takeIf { it.isNotBlank() },
      romaji = romaji.takeIf { it.isNotBlank() },
      english = english?.takeIf { it.isNotBlank() },
    )

  /**
   * `MediaList(userId:, mediaId:)`, the viewer's own entry: AniList never infers the account from
   * the token, so the id [viewerOf] cached is sent with the media's. No entry is `Ok(null)` (rule
   * 11); the endpoint says so with `data.MediaList: null`, and with a GraphQL `404` when the media
   * is on no list at all, both of which mean the same thing here.
   */
  override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> {
    val mediaId = remoteId.toIntOrNull() ?: return notAnId(remoteId)
    val account =
      when (val known = viewerOf(token)) {
        is TrackerResult.Failed -> return known
        is TrackerResult.Ok -> known.value
      }
    val variables = buildJsonObject {
      put("userId", account.id)
      put("mediaId", mediaId)
    }
    return when (val answer = exchange(token, QUERY_ENTRY, variables)) {
      is TrackerResult.Failed -> answer
      is TrackerResult.Ok ->
        if (answer.value.status == HttpStatusCode.NotFound) TrackerResult.Ok(null)
        else
          answer.value.answered { data ->
            json.decodeFromJsonElement<AniListEntryData>(data).entry?.let { entry(it) }
          }
    }
  }

  /**
   * `MediaListStatus` is read through `:core`'s mapping, which is what makes `REPEATING` current.
   */
  private fun entry(entry: AniListEntry): RemoteEntry {
    val status =
      AniListStatus.entries.firstOrNull { it.name == entry.status }
        ?: malformed("AniList list status ${entry.status} is not one of its six")
    val updatedAt =
      entry.updatedAt?.toLong()
        ?: malformed("AniList sent media ${entry.mediaId} with no update time")
    val titles = entry.media?.title
    return RemoteEntry(
      remoteId = entry.mediaId.toString(),
      status = StatusMapping.fromAniList(status),
      progress = entry.progress,
      updatedAt = Instant.ofEpochSecond(updatedAt),
      // `Media.title`: the English name the app shows first, then the romaji, then the native one.
      title =
        listOfNotNull(titles?.english, titles?.romaji, titles?.native).firstOrNull {
          it.isNotBlank()
        },
      coverUrl = entry.media?.coverUrl(),
      titles = titles?.perLanguage() ?: Titles(),
      // Rule 14's guard 4 reads the entry's count: an anime's `episodes`, a manga's `chapters`,
      // its `volumes` when no chapter count is kept — the same order the search mapping uses
      // (docs/spec.md, Rule 14).
      total =
        entry.media?.let { media ->
          listOfNotNull(media.episodes, media.chapters, media.volumes).firstOrNull { it > 0 }
        },
      // AC-95: `Media.startDate { year month day }`, each part nullable; never padded.
      releaseDate =
        entry.media?.startDate?.let {
          ReleaseDate.of(
            it.fuzzyDatePart("year"),
            it.fuzzyDatePart("month"),
            it.fuzzyDatePart("day"),
          )
        },
    )
  }

  /**
   * `SaveMediaListEntry`, which creates the entry when the media has none and updates it otherwise.
   * Only the fields the engine owed are sent (rule 6): a null `status` or `progress` leaves
   * AniList's own value alone, and a write with neither is not sent at all, so an empty write
   * cannot create a planned entry nobody asked for. The kind is only used to refuse a book:
   * AniList's list holds anime and manga, and both put their count in the same `progress` field.
   */
  override suspend fun write(
    token: String,
    remoteId: String,
    kind: Kind,
    status: Status?,
    progress: Int?,
  ): TrackerResult<Unit> {
    if (kind == Kind.BOOK) refuseBook("media $remoteId has no list entry to write")
    val mediaId = remoteId.toIntOrNull() ?: return notAnId(remoteId)
    if (status == null && progress == null) return TrackerResult.Ok(Unit)
    val variables = buildJsonObject {
      put("mediaId", mediaId)
      status?.let { put("status", StatusMapping.toAniList(it).name) }
      progress?.let { put("progress", it) }
    }
    return call(token, MUTATION_SAVE, variables) { data ->
      if (json.decodeFromJsonElement<AniListSaveData>(data).saved == null) {
        malformed("AniList did not confirm the write to media $mediaId")
      }
    }
  }

  /** AniList ids are numbers; a link holding anything else is a rejected request (rule 10). */
  private fun notAnId(remoteId: String): TrackerResult.Failed =
    TrackerResult.Failed(TrackerFailure.Rejected("AniList ids are numbers, not \"$remoteId\""))

  /** `docs/intent.md`'s table: AniList holds anime and manga, so a book never reaches it. */
  private fun refuseBook(what: String): Nothing =
    throw IllegalArgumentException("AniList has no books (docs/intent.md, trackers table): $what")

  /**
   * `MediaListCollection(userId:, type:)`, flattened across every list it returns: the docs warn
   * that an entry hidden from the status lists is still reachable through a custom one, so skipping
   * any list would lose entries. One media may appear in several lists, so the flattened result is
   * deduped by media id (AC-22).
   */
  override suspend fun collection(token: String, kind: Kind): TrackerResult<List<RemoteEntry>> {
    if (kind == Kind.BOOK) refuseBook("there is no book collection to read")
    val account =
      when (val known = viewerOf(token)) {
        is TrackerResult.Failed -> return known
        is TrackerResult.Ok -> known.value
      }
    val variables = buildJsonObject {
      put("userId", account.id)
      put("type", mediaType(kind))
    }
    return call(token, QUERY_COLLECTION, variables) { data ->
      val collection =
        json.decodeFromJsonElement<AniListCollectionData>(data).collection
          ?: malformed("AniList returned no collection")
      collection.lists.flatMap { it.entries }.map { entry(it) }.distinctBy { it.remoteId }
    }
  }

  /** The account behind a token, fetched once per token and remembered ([AniListViewer]). */
  private suspend fun viewerOf(token: String): TrackerResult<AniListViewer> =
    viewers[token]?.let { TrackerResult.Ok(it) }
      ?: call(token, QUERY_VIEWER, NO_VARIABLES) { data ->
        val account =
          json.decodeFromJsonElement<AniListViewerData>(data).viewer
            ?: malformed("AniList returned no viewer")
        if (account.name.isBlank()) malformed("AniList returned a viewer with no name")
        viewers[token] = account
        account
      }

  /** One GraphQL `POST`; `data` is handed to [decode], which reads the fields it asked for. */
  private suspend fun <T> call(
    token: String,
    query: String,
    variables: JsonObject,
    decode: (JsonObject) -> T,
  ): TrackerResult<T> =
    when (val answer = exchange(token, query, variables)) {
      is TrackerResult.Failed -> answer
      is TrackerResult.Ok -> answer.value.answered(decode)
    }

  /** The request, and the answer to it; an I/O failure is rule 10's retryable case. */
  private suspend fun exchange(
    token: String,
    query: String,
    variables: JsonObject,
  ): TrackerResult<Exchange> =
    try {
      val response =
        http.request(BASE_URL) {
          method = HttpMethod.Post
          // A signed-out account sends no `Authorization` header at all: the docs answer public
          // anime and manga data — search among it — without authentication
          // (<https://docs.anilist.co/guide/auth/>, "Do I need authentication?", AC-59).
          if (token.isNotBlank()) header(HttpHeaders.Authorization, "Bearer $token")
          header(HttpHeaders.UserAgent, HakoClient.userAgent(appVersion))
          contentType(ContentType.Application.Json)
          accept(ContentType.Application.Json)
          setBody(
            buildJsonObject {
              put("query", query)
              put("variables", variables)
            }
              .toString(),
          )
        }
      TrackerResult.Ok(
        Exchange(response.status, response.headers[HttpHeaders.RetryAfter], response.bodyAsText()),
      )
    } catch (e: IOException) {
      TrackerResult.Failed(TrackerFailure.Transient)
    }

  /**
   * Rule 10 for the failure, then `data` for the operation; a body this client cannot read is a
   * transient failure too.
   */
  private fun <T> Exchange.answered(decode: (JsonObject) -> T): TrackerResult<T> {
    val envelope =
      try {
        json.decodeFromString<AniListEnvelope>(body)
      } catch (e: SerializationException) {
        null
      }
    val errors = envelope?.errors ?: emptyList()
    if (!status.isSuccess() || errors.isNotEmpty()) return TrackerResult.Failed(failure(errors))
    val data =
      envelope?.data as? JsonObject
        ?: return TrackerResult.Failed(TrackerFailure.BadAnswer(status.value))
    return try {
      TrackerResult.Ok(decode(data))
    } catch (e: SerializationException) {
      TrackerResult.Failed(TrackerFailure.BadAnswer(status.value))
    } catch (e: MalformedBody) {
      TrackerResult.Failed(TrackerFailure.BadAnswer(status.value))
    }
  }

  private fun Exchange.failure(errors: List<AniListError>): TrackerFailure =
    HttpFailures.of(status, retryAfter, signedOut = signedOut(errors)) {
      errors.firstOrNull()?.message?.takeIf { it.isNotBlank() } ?: status.description
    }

  /**
   * A token AniList no longer accepts. Besides the 401 the API documents, a token it will not
   * accept at all comes back as `400` with `"Invalid token"` (`{"message":"Invalid
   * token","status":400}`) — measured against the live endpoint, not one of the documented cases.
   */
  private fun signedOut(errors: List<AniListError>): Boolean = errors.any {
    it.status == HttpStatusCode.Unauthorized.value ||
      it.message.contains(INVALID_TOKEN, ignoreCase = true)
  }

  private class Exchange(
    val status: HttpStatusCode,
    val retryAfter: String?,
    val body: String,
  )

  companion object {
    /** The one endpoint; the docs require `POST` here for every query and mutation. */
    const val BASE_URL: String = "https://graphql.anilist.co"

    /**
     * `Page(perPage:)` on the search; AniList's default is 50, this is what a search screen shows.
     */
    private const val SEARCH_LIMIT = 20

    /** What AniList calls a token it will not accept. */
    private const val INVALID_TOKEN = "invalid token"

    private val NO_VARIABLES: JsonObject = JsonObject(emptyMap())

    private val QUERY_VIEWER =
      """
      query {
        Viewer {
          id
          name
        }
      }
      """
        .trimIndent()

    private val QUERY_TRENDING =
      """
      query (${'$'}page: Int, ${'$'}perPage: Int) {
        Page(page: ${'$'}page, perPage: ${'$'}perPage) {
          media(type: ANIME, sort: TRENDING_DESC, isAdult: false) {
            id
            title {
              romaji
              english
              native
            }
            coverImage {
              extraLarge
              large
            }
            episodes
          }
        }
      }
      """
        .trimIndent()

    /**
     * AC-91's seasonal browse: `media(type: ANIME, season:, seasonYear:)` — AniList's own
     * `MediaSeason` (`WINTER`, `SPRING`, `SUMMER`, `FALL`) and the year
     * (<https://docs.anilist.co/reference/enum/mediaseason>).
     */
    private val QUERY_TRENDING_SEASON =
      """
      query (${'$'}page: Int, ${'$'}perPage: Int, ${'$'}season: MediaSeason, ${'$'}seasonYear: Int) {
        Page(page: ${'$'}page, perPage: ${'$'}perPage) {
          media(type: ANIME, season: ${'$'}season, seasonYear: ${'$'}seasonYear, sort: POPULARITY_DESC, isAdult: false) {
            id
            title {
              romaji
              english
              native
            }
            coverImage {
              extraLarge
              large
            }
            episodes
          }
        }
      }
      """
        .trimIndent()

    /** AC-91's whole-year browse: `media(type: ANIME, seasonYear:)`, with no `season` argument. */
    private val QUERY_TRENDING_YEAR =
      """
      query (${'$'}page: Int, ${'$'}perPage: Int, ${'$'}seasonYear: Int) {
        Page(page: ${'$'}page, perPage: ${'$'}perPage) {
          media(type: ANIME, seasonYear: ${'$'}seasonYear, sort: POPULARITY_DESC, isAdult: false) {
            id
            title {
              romaji
              english
              native
            }
            coverImage {
              extraLarge
              large
            }
            episodes
          }
        }
      }
      """
        .trimIndent()

    private val QUERY_SEARCH =
      """
      query (${'$'}search: String!, ${'$'}type: MediaType!) {
        Page(perPage: $SEARCH_LIMIT) {
          media(search: ${'$'}search, type: ${'$'}type) {
            id
            format
            startDate {
              year
            }
            title {
              romaji
              english
              native
            }
            coverImage {
              extraLarge
              large
            }
            episodes
            chapters
            volumes
          }
        }
      }
      """
        .trimIndent()

    private val QUERY_ENTRY =
      """
      query (${'$'}userId: Int!, ${'$'}mediaId: Int!) {
        MediaList(userId: ${'$'}userId, mediaId: ${'$'}mediaId) {
          mediaId
          status
          progress
          updatedAt
          media {
            id
            title {
              romaji
              english
              native
            }
            startDate {
              year
              month
              day
            }
            coverImage {
              extraLarge
              large
            }
            episodes
            chapters
            volumes
          }
        }
      }
      """
        .trimIndent()

    private val MUTATION_SAVE =
      """
      mutation (${'$'}mediaId: Int!, ${'$'}status: MediaListStatus, ${'$'}progress: Int) {
        SaveMediaListEntry(mediaId: ${'$'}mediaId, status: ${'$'}status, progress: ${'$'}progress) {
          id
        }
      }
      """
        .trimIndent()

    private val QUERY_COLLECTION =
      """
      query (${'$'}userId: Int!, ${'$'}type: MediaType!) {
        MediaListCollection(userId: ${'$'}userId, type: ${'$'}type) {
          lists {
            entries {
              mediaId
              status
              progress
              updatedAt
              media {
                id
                title {
                  romaji
                  english
                  native
                }
                startDate {
                  year
                  month
                  day
                }
                coverImage {
                  extraLarge
                  large
                }
                episodes
                chapters
                volumes
              }
            }
          }
        }
      }
      """
        .trimIndent()

    /** Search's `MediaType`; a book never reaches this, [search] answers it before building one. */
    private fun mediaType(kind: Kind): String =
      when (kind) {
        Kind.ANIME -> "ANIME"
        Kind.MANGA,
        Kind.BOOK -> "MANGA"
      }
  }
}
