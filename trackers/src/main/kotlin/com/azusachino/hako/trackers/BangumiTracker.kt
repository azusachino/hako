package com.azusachino.hako.trackers

import com.azusachino.hako.core.mapping.BangumiCollectionType
import com.azusachino.hako.core.mapping.StatusMapping
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.CandidateFacts
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Relation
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
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Bangumi, through its v0 API. Source: <https://bangumi.github.io/api/>, OpenAPI `open-api/v0.yaml`
 * in <https://github.com/bangumi/api>; each endpoint is named where it is used.
 *
 * The client is stateless except for one cache the API forces: collection reads address the user by
 * name, so a token's username is remembered after `GET /v0/me`.
 */
class BangumiTracker(
  engine: HttpClientEngine,
  private val appVersion: String = HakoClient.VERSION,
) : Tracker {
  override val id: TrackerId = TrackerId.BANGUMI

  private val http = HttpClient(engine) { expectSuccess = false }
  private val json = Json { ignoreUnknownKeys = true }

  private val usernames = ConcurrentHashMap<String, String>()

  /**
   * `getMyself`. The name the account shows is its nickname, falling back to the username; the
   * viewer endpoint is also how a pasted token is checked, so it answers 401 for a bad one.
   */
  override suspend fun viewer(token: String): TrackerResult<Viewer> =
    call(token, HttpMethod.Get, "/v0/me") { body ->
      val me = json.decodeFromString<BangumiUser>(body)
      val name = me.nickname.ifBlank { me.username }
      if (name.isBlank()) malformed("Bangumi returned a user with no name")
      if (me.username.isNotBlank()) usernames[token] = me.username
      Viewer(name)
    }

  /**
   * `searchSubjects` (the OpenAPI document marks it experimental): a keyword plus the subject type
   * filter, anime 2 and both book-shaped kinds 1. A candidate's title is the Chinese name and its
   * alternate the original one, which is what the AniList lookup in AC-6 searches by. Each result
   * also carries the cover and both names AC-26 asks for, from the same `Subject` it already reads;
   * the endpoint documents no field selection, so nothing extra is requested.
   */
  override suspend fun search(
    token: String,
    kind: Kind,
    query: String,
  ): TrackerResult<List<Candidate>> =
    call(
      token,
      HttpMethod.Post,
      "/v0/search/subjects?limit=$SEARCH_LIMIT",
      buildJsonObject {
        put("keyword", query)
        put("sort", "match")
        put(
          "filter",
          buildJsonObject { put("type", buildJsonArray { add(JsonPrimitive(subjectType(kind))) }) },
        )
      }
        .toString(),
    ) { body ->
      subjectResults(body, kind)
    }

  /**
   * `GET /p1/trending/subjects` on Bangumi's next-generation host, the endpoint Kazumi's popular
   * page reads (`vendor/kazumi/lib/request/apis/bangumi_api.dart:169-190`, design.md §5.1): anime
   * subjects (`type=2`) ranked by activity, one [Candidate] per entry, paged with `limit`/`offset`.
   * It is unauthenticated — the host answers signed out, so no `Authorization` header goes out at
   * all, the same way a signed-out public search reads `api.bgm.tv` (AC-59). A trending subject is
   * mapped exactly as a search result is: both names, the widest cover, no episode count (the p1
   * subject carries none) — which is what lets a trending card open the same flow a search result
   * opens, while the app decides which name to *display* (the owner reads native titles first).
   */
  suspend fun trending(limit: Int, offset: Int): TrackerResult<List<Candidate>> {
    val path = "/p1/trending/subjects?type=$SUBJECT_ANIME&limit=$limit&offset=$offset"
    // The blank token: the trending host is unauthenticated, so the exchange sends no header.
    return call("", HttpMethod.Get, path, base = NEXT_BASE_URL) { body ->
      json
        .decodeFromString<BangumiTrendingPage>(body)
        .data
        .mapNotNull { it.subject }
        .map(::candidateOf)
    }
  }

  /**
   * `GET /p1/calendar` on Bangumi's next-generation host (design.md §5.2, §14 slice 3), the
   * endpoint Kazumi's timeline page reads
   * (`vendor/kazumi/lib/request/apis/bangumi_api.dart:14-36`): one object keyed `"1"`..`"7"` —
   * Monday first, Bangumi's own week order and ISO's — each key that day's airing list,
   * unauthenticated like the trending host (no `Authorization` header at all, AC-59). One call,
   * paged by nothing. Each entry's subject maps exactly as a trending subject does: both names, the
   * widest cover, no episode count (the p1 subject carries none) — which is what lets a calendar
   * card open the same flow a search result opens. A day the answer omits, or one it sends empty,
   * is a day with nothing airing, which the calendar shows as its empty day — not as a failure; a
   * key outside the week is not a day at all and is dropped.
   */
  suspend fun calendar(): TrackerResult<Map<Int, List<Candidate>>> =
    call("", HttpMethod.Get, CALENDAR_PATH, base = NEXT_BASE_URL) { body ->
      json
        .decodeFromString<Map<String, List<BangumiCalendarEntry>>>(body)
        .mapKeys { (day, _) ->
          day.toIntOrNull() ?: malformed("Bangumi sent an unreadable calendar day key: $day")
        }
        .filterKeys { it in CALENDAR_DAYS }
        .mapValues { (_, entries) -> entries.mapNotNull { it.subject }.map(::candidateOf) }
    }

  /**
   * `searchSubjects` with a tag filter (design.md §5.1, §14 slice 2): the OpenAPI document's 条目搜索
   * body — required `keyword`, `sort` one of match/heat/rank/score, `filter.tag` an AND'd string
   * array, `filter.type` a `SubjectType` array, `filter.rank` an AND'd list of comparisons, `nsfw:
   * false` leaving NSFW excluded (<https://bangumi.github.io/api/>) — asked for anime subjects
   * ranked by wiki rank with the unranked excluded: `rank: [">0"]`, because `sort: rank` alone
   * leads with the rank-0 subjects, the comparison Kazumi pairs with the same sort
   * (`vendor/kazumi/lib/request/apis/bangumi_api.dart:155-162`). Paged with `limit`/`offset`, and
   * unauthenticated — the endpoint is `OptionalHTTPBearer`, so a blank token sends no header at
   * all, exactly as a signed-out public search reads it (AC-59). The answer is the same
   * `Page<Subject>` search maps, so a tagged card carries both names, the widest cover and the
   * episode count, and opens the flow a search result opens.
   */
  suspend fun tagged(
    tag: String?,
    limit: Int,
    offset: Int,
    airDateFrom: String? = null,
    airDateTo: String? = null,
  ): TrackerResult<List<Candidate>> =
    call(
      "",
      HttpMethod.Post,
      "/v0/search/subjects?limit=$limit&offset=$offset",
      buildJsonObject {
        put("keyword", "")
        val period = airDateFrom != null || airDateTo != null
        // AC-91: new shows have no rank yet, so a period browses by heat with no rank filter;
        // a tag with no period keeps the ranked wiki-rank body unchanged.
        put("sort", if (period) "heat" else "rank")
        put(
          "filter",
          buildJsonObject {
            put("type", buildJsonArray { add(JsonPrimitive(SUBJECT_ANIME)) })
            // AC-91: with no tag chosen the filter is sent without a `tag` key at all.
            if (tag != null) put("tag", buildJsonArray { add(JsonPrimitive(tag)) })
            if (!period) {
              // An unranked subject reads as rank 0, and sort:rank would lead with it; this
              // comparison keeps the grid on ranked subjects only.
              put("rank", buildJsonArray { add(JsonPrimitive(RANKED_ONLY)) })
            }
            if (period) {
              put(
                "air_date",
                buildJsonArray {
                  airDateFrom?.let { add(JsonPrimitive(">=$it")) }
                  airDateTo?.let { add(JsonPrimitive("<$it")) }
                },
              )
            }
            put("nsfw", false)
          },
        )
      }
        .toString(),
    ) { body ->
      subjectResults(body, Kind.ANIME)
    }

  /**
   * `getSubjectById`'s display face ([SubjectDetail], docs/spec.md's read-only display data): the
   * summary, tags, air date, platform, rating and episode count the Detail page draws beside the
   * local item — the fields AC-7's [facts] pass over. Unauthenticated: the endpoint is
   * `OptionalHTTPBearer`, so a blank token sends no `Authorization` header at all, the way every
   * public read here asks (<https://bangumi.github.io/api/>). A name the wiki never set is no
   * failure — the page draws none of the fields it does not get.
   */
  suspend fun subject(remoteId: String): TrackerResult<SubjectDetail> =
    call("", HttpMethod.Get, "/v0/subjects/${remoteId.encodeURLPathPart()}") { body ->
      subjectDetail(json.decodeFromString<BangumiSubject>(body))
    }

  /**
   * `getSubjectById`, which AC-7 reads for a picked book's ISBN and page count. Both live in the
   * subject's infobox (`WikiV0`): its `ISBN` key and its `页数` key. A subject with neither is not an
   * error, it is a book whose second side can only be searched by title.
   */
  override suspend fun facts(token: String, remoteId: String): TrackerResult<CandidateFacts> =
    call(token, HttpMethod.Get, "/v0/subjects/${remoteId.encodeURLPathPart()}") { body ->
      val subject = json.decodeFromString<BangumiSubject>(body)
      CandidateFacts(
        total = subject.infoValue(PAGES).toIntOrNull()?.takeIf { it > 0 },
        isbn = subject.infoValues(ISBN).firstNotNullOfOrNull(::isbnOf),
      )
    }

  /**
   * `getUserCollection`, which answers 404 when the entry is not collected (or is private), the
   * case rule 11 renders as *missing*. Progress is `ep_status` and the update time `updated_at` (an
   * offset date-time, so it is turned into the same [Instant] the device clock reads).
   */
  override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> {
    val username =
      when (val cached = username(token)) {
        is TrackerResult.Failed -> return cached
        is TrackerResult.Ok -> cached.value
      }
    val path =
      "/v0/users/${username.encodeURLPathPart()}/collections/${remoteId.encodeURLPathPart()}"
    return when (val exchange = exchange(token, HttpMethod.Get, path, null)) {
      is TrackerResult.Failed -> exchange
      is TrackerResult.Ok ->
        when {
          exchange.value.status == HttpStatusCode.NotFound -> TrackerResult.Ok(null)
          exchange.value.status.isSuccess() -> readable(exchange.value) { entry(it) }
          else -> TrackerResult.Failed(exchange.value.failure)
        }
    }
  }

  /**
   * Writes only the fields it is given, in three shapes the API documents:
   * - the collection type, to `postUserCollection` (creates or modifies, 204);
   * - a manga's `ep_status`, on the same payload, which the schema allows for book-type subjects
   *   only — a Bangumi manga is exactly that;
   * - an anime's progress as per-episode state, never as `ep_status`: the schema says that field is
   *   for books, and Bangumi derives an anime's completion from its episodes.
   *
   * The kind is the engine's ([Kind]), never a guess from a subject type: Bangumi's book type 1
   * covers both manga and books, so a page count must never reach `ep_status`.
   */
  override suspend fun write(
    token: String,
    remoteId: String,
    kind: Kind,
    status: Status?,
    progress: Int?,
  ): TrackerResult<Unit> {
    if (progress != null && kind == Kind.BOOK) refuseBookProgress(remoteId)
    val episodeStatus = progress != null && progress > 0 && kind == Kind.MANGA
    val payload = buildJsonObject {
      status?.let { put("type", StatusMapping.toBangumi(it).id) }
      if (episodeStatus) put("ep_status", progress)
    }
    if (payload.isNotEmpty()) {
      val written = call(token, HttpMethod.Post, collectionPath(remoteId), payload.toString()) {}
      if (written is TrackerResult.Failed) return written
    }
    return if (progress != null && progress > 0 && !episodeStatus) {
      markEpisodesWatched(token, remoteId, progress)
    } else {
      TrackerResult.Ok(Unit)
    }
  }

  /**
   * `getUserCollectionsByUsername`, paged with the kind's `subject_type` until the envelope's
   * `total` is reached, so a pulled entry belongs to the collection its kind was asked for (AC-19,
   * AC-22).
   */
  override suspend fun collection(token: String, kind: Kind): TrackerResult<List<RemoteEntry>> {
    val username =
      when (val cached = username(token)) {
        is TrackerResult.Failed -> return cached
        is TrackerResult.Ok -> cached.value
      }
    val entries = mutableListOf<RemoteEntry>()
    var offset = 0
    while (true) {
      val path =
        "/v0/users/${username.encodeURLPathPart()}/collections" +
          "?subject_type=${subjectType(kind)}&limit=$COLLECTION_PAGE&offset=$offset"
      val page =
        when (val read = call(token, HttpMethod.Get, path) { collectionPage(it) }) {
          is TrackerResult.Failed -> return read
          is TrackerResult.Ok -> read.value
        }
      entries += page.data
      offset += page.data.size
      if (page.data.isEmpty() || offset >= page.total) return TrackerResult.Ok(entries)
    }
  }

  /**
   * `getUserCollectionsByUsername` over both wiki types AC-19 imports — anime (2) and the book wiki
   * (1, which holds manga and novels together) — paged the same way [collection] pages one, with
   * each entry's names and wiki type kept for the import ([Collected]). The kind of a book-wiki
   * entry is not guessed here: see [platform] and [BangumiKinds.kindOf].
   */
  suspend fun collected(token: String): TrackerResult<List<Collected>> {
    val username =
      when (val cached = username(token)) {
        is TrackerResult.Failed -> return cached
        is TrackerResult.Ok -> cached.value
      }
    val all = mutableListOf<Collected>()
    for (subjectType in IMPORTED_SUBJECT_TYPES) {
      var offset = 0
      while (true) {
        val path =
          "/v0/users/${username.encodeURLPathPart()}/collections" +
            "?subject_type=$subjectType&limit=$COLLECTION_PAGE&offset=$offset"
        val page =
          when (val read = call(token, HttpMethod.Get, path) { collectedPage(it) }) {
            is TrackerResult.Failed -> return read
            is TrackerResult.Ok -> read.value
          }
        all += page.data
        offset += page.data.size
        if (page.data.isEmpty() || offset >= page.total) break
      }
    }
    return TrackerResult.Ok(all)
  }

  /**
   * `getSubjectById`'s `platform`, the one value AC-19's manga-or-book rule reads: the collection
   * entry itself embeds a `SlimSubject`, which documents no platform.
   */
  suspend fun platform(token: String, remoteId: String): TrackerResult<String> =
    call(token, HttpMethod.Get, "/v0/subjects/${remoteId.encodeURLPathPart()}") { body ->
      json.decodeFromString<BangumiSubject>(body).platform
    }

  /**
   * `getRelatedSubjectsBySubjectId`: a subject's related works (AC-27), as a bare array rather than
   * the paged envelope the list endpoints use. Each entry carries the related subject's id and
   * `SubjectType`, the relation's own label, and the `name`/`name_cn`/`images` a search result
   * carries, so a related work is shown with a title and a cover. Nothing is paged: the endpoint
   * documents no offset parameters. Source: <https://bangumi.github.io/api/>.
   */
  override suspend fun related(token: String, remoteId: String): TrackerResult<List<Relation>> =
    call(token, HttpMethod.Get, "/v0/subjects/${remoteId.encodeURLPathPart()}/subjects") { body ->
      json.decodeFromString<List<BangumiSubjectRelation>>(body).map { it.toRelation() }
    }

  /**
   * `patchUserSubjectEpisodeCollection`: one call marks a set of episodes watched, and the endpoint
   * recomputes the subject's completion, so `ep_status` follows without a write of its own. The
   * first [progress] main episodes by `sort` are taken and the marked ones skipped, which is why
   * progress can only ever go up: nothing here un-marks an episode (rule 4).
   */
  private suspend fun markEpisodesWatched(
    token: String,
    remoteId: String,
    progress: Int,
  ): TrackerResult<Unit> {
    val episodes = mutableListOf<BangumiEpisodeCollection>()
    var offset = 0
    while (true) {
      val path =
        "/v0/users/-/collections/${remoteId.encodeURLPathPart()}/episodes" +
          "?episode_type=$MAIN_STORY&limit=$EPISODE_PAGE&offset=$offset"
      val page =
        when (
          val read =
            call(token, HttpMethod.Get, path) {
              json.decodeFromString<BangumiPage<BangumiEpisodeCollection>>(it)
            }
        ) {
          is TrackerResult.Failed -> return read
          is TrackerResult.Ok -> read.value
        }
      episodes += page.data
      offset += page.data.size
      if (page.data.isEmpty() || offset >= page.total) break
    }
    val ids =
      episodes
        .sortedBy { it.episode.sort }
        .take(progress)
        .filter { it.type != EPISODE_WATCHED }
        .map { it.episode.id }
    if (ids.isEmpty()) return TrackerResult.Ok(Unit)
    val body = buildJsonObject {
      put("episode_id", buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } })
      put("type", EPISODE_WATCHED)
    }
    return call(
      token,
      HttpMethod.Patch,
      "/v0/users/-/collections/${remoteId.encodeURLPathPart()}/episodes",
      body.toString(),
    ) {}
  }

  /** The name collection reads address, learned once per token from `getMyself`. */
  private suspend fun username(token: String): TrackerResult<String> =
    usernames[token]?.let { TrackerResult.Ok(it) }
      ?: call(token, HttpMethod.Get, "/v0/me") { body ->
        val me = json.decodeFromString<BangumiUser>(body)
        if (me.username.isBlank()) malformed("Bangumi returned no username")
        usernames[token] = me.username
        me.username
      }

  private fun entry(body: String): RemoteEntry =
    entry(json.decodeFromString<BangumiCollection>(body))

  private fun entry(collection: BangumiCollection): RemoteEntry {
    val type =
      BangumiCollectionType.entries.firstOrNull { it.id == collection.type }
        ?: malformed("Bangumi collection type ${collection.type} is not one of 1..5")
    val subject = collection.subject
    return RemoteEntry(
      remoteId = collection.subjectId.toString(),
      status = StatusMapping.fromBangumi(type),
      progress = collection.epStatus,
      updatedAt = offsetDate(collection.updatedAt),
      // `SlimSubject` carries both names; the Chinese one is what the app shows (AC-5).
      title = subject?.let { slim -> slim.nameCn.ifBlank { slim.name }.takeIf { it.isNotBlank() } },
      coverUrl = subject?.images?.cover,
      titles = titlesOf(subject?.name.orEmpty(), subject?.nameCn.orEmpty()),
      // Rule 14's guard 4 reads the entry's count: `SlimSubject.eps` is 话数 — an anime's episode
      // count, a manga's chapter count — and `volumes` the 卷数 a manga with no chapter count
      // offers, the same order the search mapping uses. A book's unit is pages, which the slim
      // subject never carries, so an entry's count a page-count item cannot match reads as
      // incompatible there and goes to triage, never to a wrong merge (docs/spec.md, Rule 14).
      total = subject?.let { it.eps.takeIf { eps -> eps > 0 } ?: it.volumes.takeIf { v -> v > 0 } },
      // AC-95: `SlimSubject.date`, a `YYYY-MM-DD` string, optional; unreadable or empty is absent.
      releaseDate = ReleaseDate.parse(subject?.date.lenientText()),
    )
  }

  /** One collection page kept whole, names and wiki type included, for AC-19's import. */
  private fun collectedPage(body: String): BangumiPage<Collected> {
    val parsed = json.decodeFromString<BangumiPage<BangumiCollection>>(body)
    return BangumiPage(
      total = parsed.total,
      limit = parsed.limit,
      offset = parsed.offset,
      data = parsed.data.map { collectedOf(it) },
    )
  }

  private fun collectedOf(collection: BangumiCollection): Collected {
    val subject = collection.subject
    val name = subject?.name.orEmpty()
    val nameCn = subject?.nameCn.orEmpty()
    if (name.isBlank() && nameCn.isBlank()) {
      malformed("Bangumi returned a collection entry with no subject name")
    }
    return Collected(
      entry = entry(collection),
      name = name,
      nameCn = nameCn,
      subjectType = collection.subjectType.takeIf { it != 0 } ?: subject?.type ?: 0,
    )
  }

  private fun collectionPage(body: String): BangumiPage<RemoteEntry> {
    val parsed = json.decodeFromString<BangumiPage<BangumiCollection>>(body)
    return BangumiPage(
      total = parsed.total,
      limit = parsed.limit,
      offset = parsed.offset,
      data = parsed.data.map { entry(it) },
    )
  }

  /** `docs/spec.md`'s progress mapping: Bangumi takes a book's status and never its page count. */
  private fun refuseBookProgress(remoteId: String): Nothing =
    throw IllegalArgumentException(
      "Bangumi receives a book's status only (docs/spec.md, progress mapping): " +
        "no endpoint takes a page count for subject $remoteId",
    )

  private fun collectionPath(remoteId: String): String =
    "/v0/users/-/collections/${remoteId.encodeURLPathPart()}"

  /**
   * The `Page<Subject>` both subject-list reads answer — `searchSubjects` and the tag-filtered
   * [tagged] — mapped exactly alike: the Chinese name as the candidate's title, the original one as
   * its alternate, the widest cover and both names AC-26 asks for, and the count in the kind's own
   * unit. A nameless subject is retried, never drawn as a nameless card.
   */
  private fun subjectResults(body: String, kind: Kind): List<Candidate> =
    json.decodeFromString<BangumiPage<BangumiSubject>>(body).data.map { subject ->
      val title = subject.nameCn.ifBlank { subject.name }
      if (title.isBlank()) malformed("Bangumi returned a subject with no name")
      Candidate(
        remoteId = subject.id.toString(),
        title = title,
        alternateTitle = subject.name.takeIf { it.isNotBlank() && it != title },
        total = subject.totalOf(kind),
        coverUrl = subject.images?.cover,
        titles = titlesOf(subject.name, subject.nameCn),
        format = subject.platform.takeIf { it.isNotBlank() },
        year = subject.date.lenientText()?.take(4)?.toIntOrNull(),
      )
    }

  private fun offsetDate(text: String): Instant =
    try {
      OffsetDateTime.parse(text).toInstant()
    } catch (e: DateTimeParseException) {
      malformed("Bangumi sent an unreadable update time: $text")
    }

  /** One exchange, with the failure the engine reacts to already mapped (rule 10). */
  private suspend fun exchange(
    token: String,
    method: HttpMethod,
    path: String,
    body: String?,
    base: String = BASE_URL,
  ): TrackerResult<Exchange> =
    try {
      val response =
        http.request("$base$path") {
          this.method = method
          // A signed-out account sends no `Authorization` header at all: the OpenAPI document marks
          // the public reads `OptionalHTTPBearer` — authentication is not required, it only decides
          // whether sensitive content shows (<https://bangumi.github.io/api/>, AC-59).
          if (token.isNotBlank()) header(HttpHeaders.Authorization, "Bearer $token")
          header(HttpHeaders.UserAgent, HakoClient.userAgent(appVersion))
          if (body != null) {
            contentType(ContentType.Application.Json)
            setBody(body)
          }
        }
      TrackerResult.Ok(
        Exchange(
          response.status,
          response.headers[HttpHeaders.RetryAfter],
          response.bodyAsText(),
        ),
      )
    } catch (e: IOException) {
      TrackerResult.Failed(TrackerFailure.Transient)
    }

  private suspend fun <T> call(
    token: String,
    method: HttpMethod,
    path: String,
    body: String? = null,
    base: String = BASE_URL,
    decode: (String) -> T,
  ): TrackerResult<T> =
    when (val exchange = exchange(token, method, path, body, base)) {
      is TrackerResult.Failed -> exchange
      is TrackerResult.Ok ->
        if (exchange.value.status.isSuccess()) readable(exchange.value, decode)
        else TrackerResult.Failed(exchange.value.failure)
    }

  /** A body this client cannot read is never a reason to crash: it is retried like a timeout. */
  private fun <T> readable(answer: Exchange, decode: (String) -> T): TrackerResult<T> =
    try {
      TrackerResult.Ok(decode(answer.body))
    } catch (e: SerializationException) {
      TrackerResult.Failed(TrackerFailure.BadAnswer(answer.status.value))
    } catch (e: MalformedBody) {
      TrackerResult.Failed(TrackerFailure.BadAnswer(answer.status.value))
    }

  private class Exchange(
    val status: HttpStatusCode,
    val retryAfter: String?,
    val body: String,
  ) {
    /** Rule 10's cases, in [HttpFailures]; Bangumi's own body says why a 4xx was rejected. */
    val failure: TrackerFailure
      get() = HttpFailures.of(status, retryAfter) { reason(body, status) }
  }

  companion object {
    const val BASE_URL: String = "https://api.bgm.tv"

    /**
     * The next-generation host the trending read asks (design.md §5.1); it documents no v0 path.
     */
    const val NEXT_BASE_URL: String = "https://next.bgm.tv"

    /** The p1 path the week calendar read asks (design.md §5.2). */
    private const val CALENDAR_PATH = "/p1/calendar"

    /** `/p1/calendar`'s day keys: `1` is Monday and `7` Sunday, Bangumi's own week order. */
    private val CALENDAR_DAYS = 1..7

    /** The infobox keys AC-7 needs: a book's ISBN and its page count. */
    private const val ISBN = "ISBN"

    private const val PAGES = "页数"

    /** How many tags the detail read keeps — the page draws chips, not the wiki's whole list. */
    private const val TAG_LIMIT = 10

    private val ISBN_13 = Regex("\\d{13}")

    private val ISBN_10 = Regex("\\d{9}[\\dX]")

    /** `limit` on `searchSubjects`; the endpoint documents one but no maximum. */
    private const val SEARCH_LIMIT = 20

    /** The rank comparison a tag browse sends, excluding the unranked (rank 0) subjects. */
    private const val RANKED_ONLY = ">0"

    /** `default_query_limit`'s maximum, so a collection page is as large as it can be. */
    private const val COLLECTION_PAGE = 50

    /** `getUserSubjectEpisodeCollection`'s `limit` maximum. */
    private const val EPISODE_PAGE = 1000

    /** `SubjectType`: 1 is a book and 2 an anime; there is no 5. */
    private const val SUBJECT_BOOK = 1
    private const val SUBJECT_ANIME = 2

    /** AC-19's two collections, read in one import. */
    private val IMPORTED_SUBJECT_TYPES = listOf(SUBJECT_ANIME, SUBJECT_BOOK)

    /** `EpType`: 0 is a main-story episode. */
    private const val MAIN_STORY = 0

    /** `EpisodeCollectionType`: 2 is watched (看过). A client never sends 0, so nothing is undone. */
    private const val EPISODE_WATCHED = 2

    private fun subjectType(kind: Kind): Int =
      when (kind) {
        Kind.ANIME -> SUBJECT_ANIME
        Kind.MANGA,
        Kind.BOOK -> SUBJECT_BOOK
      }

    /**
     * AC-27's kind for a related subject, the inverse of [subjectType]. Bangumi's 2 is an anime, so
     * it is a [Kind.ANIME]; 1 is the book wiki, which holds manga and novels together and whose
     * `platform` is the only field that tells them apart — and `v0_subject_relation` documents
     * none, so it reads as a [Kind.BOOK], exactly as [BangumiKinds.kindOf] reads a book-wiki
     * subject whose platform the wiki never set. Every other `SubjectType` (music 3, game 4,
     * real 6) is a subject hako does not track, so it is no kind at all rather than a guessed one.
     */
    private fun kindOf(subjectType: Int): Kind? =
      when (subjectType) {
        SUBJECT_ANIME -> Kind.ANIME
        SUBJECT_BOOK -> Kind.BOOK
        else -> null
      }

    /**
     * One `v0_subject_relation` as AC-27's [Relation]: the id and kind from the entry's own
     * `id`/`type`, the label as Bangumi wrote it, and the titles and cover from the fields AC-26
     * already maps (a blank `name_cn` or a missing `images` reads as absent, not as empty text or
     * an empty URL). A relation with no label at all is retried instead, because the label is the
     * one thing this endpoint exists to carry.
     */
    private fun BangumiSubjectRelation.toRelation(): Relation {
      if (relation.isBlank()) malformed("Bangumi returned a related subject with no relation")
      return Relation(
        remoteId = id.toString(),
        kind = kindOf(type),
        relation = relation,
        titles = titlesOf(name, nameCn),
        coverUrl = images?.cover,
      )
    }

    /**
     * One `Subject` as the page's [SubjectDetail]: the summary as written, the tags' names in
     * Bangumi's own most-used order cut at the display limit, a blank date, platform or score
     * reading as absent (the API sends `0` where it has no rating), and the count the wiki knows —
     * `total_episodes` first, `eps` beside it.
     */
    private fun subjectDetail(subject: BangumiSubject): SubjectDetail =
      SubjectDetail(
        summary = subject.summary,
        tags = subject.tags.map { it.name }.filter { it.isNotBlank() }.take(TAG_LIMIT),
        date = subject.date.lenientText()?.takeIf { it.isNotBlank() },
        platform = subject.platform.takeIf { it.isNotBlank() },
        score = subject.rating?.score?.takeIf { it > 0.0 },
        totalEpisodes = subject.totalEpisodes.takeIf { it > 0 } ?: subject.eps.takeIf { it > 0 },
      )

    /**
     * A subject's own count, in the item's unit: an anime's episodes, a manga's chapters. A book's
     * unit is pages and the API has no page count here, so a book leaves it to [facts].
     */
    private fun BangumiSubject.totalOf(kind: Kind): Int? =
      when (kind) {
        Kind.ANIME -> totalEpisodes.takeIf { it > 0 } ?: eps.takeIf { it > 0 }
        Kind.MANGA -> eps.takeIf { it > 0 } ?: volumes.takeIf { it > 0 }
        Kind.BOOK -> null
      }

    /**
     * One p1 subject — a trending entry's or a calendar entry's, the same shape — as a [Candidate],
     * mapped exactly as a search result is: both names, the widest cover, no episode count (the p1
     * subject carries none). A nameless subject is retried, never drawn as a nameless card.
     */
    private fun candidateOf(subject: BangumiTrendingSubject): Candidate {
      val title = subject.nameCn.ifBlank { subject.name }
      if (title.isBlank()) malformed("Bangumi returned a p1 subject with no name")
      return Candidate(
        remoteId = subject.id.toString(),
        title = title,
        alternateTitle = subject.name.takeIf { it.isNotBlank() && it != title },
        coverUrl = subject.images?.cover,
        titles = titlesOf(subject.name, subject.nameCn),
      )
    }

    /**
     * AC-26's Bangumi titles: `name` is the original one and `name_cn` the localized one, and a
     * blank — which is what the API sends for a name it does not have — reads as absent.
     */
    private fun titlesOf(name: String, nameCn: String): Titles =
      Titles(
        original = name.takeIf { it.isNotBlank() },
        localized = nameCn.takeIf { it.isNotBlank() },
      )

    /**
     * One infobox value as text: the first the wiki lists for the key. A single-valued key such as
     * `页数` carries one value, so joining a list would only invent text.
     */
    private fun BangumiSubject.infoValue(key: String): String =
      infoValues(key).firstOrNull { it.isNotBlank() }.orEmpty().trim()

    /** Every value of one infobox key, in wiki order; a missing key has none. */
    private fun BangumiSubject.infoValues(key: String): List<String> =
      infobox.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value?.let(::texts).orEmpty()

    /**
     * The texts a `WikiV0` value holds: the string itself, or each list item's `v` (with or without
     * a `k`). Each item stays separate, so a key listing several ISBNs never reads as one number.
     */
    private fun texts(value: JsonElement): List<String> =
      when (value) {
        is JsonPrimitive -> listOfNotNull(value.contentOrNull)
        is JsonArray -> value.flatMap(::texts)
        is JsonObject -> listOfNotNull((value["v"] as? JsonPrimitive)?.contentOrNull)
      }

    /**
     * One infobox value as an ISBN, or `null` when it is not one. Printed hyphens and spaces are
     * dropped, the check digit may be `X`, and nothing else is allowed through: a value that is not
     * an ISBN-10 or ISBN-13 is skipped so the next one is read (AC-7).
     */
    private fun isbnOf(value: String): String? {
      val compact = value.filterNot { it.isWhitespace() || it == '-' }.uppercase()
      return compact.takeIf { ISBN_13.matches(it) || ISBN_10.matches(it) }
    }

    /** The `ErrorDetail` the API sends on a 4xx, or the body, or the status' own name. */
    private fun reason(body: String, status: HttpStatusCode): String {
      val detail =
        try {
          Json.decodeFromString<ErrorDetail>(body)
        } catch (e: SerializationException) {
          null
        }
      val described =
        listOfNotNull(
            detail?.title?.takeIf { it.isNotBlank() },
            detail?.description?.takeIf {
              it.isNotBlank()
            },
          )
          .joinToString(": ")
      return described.ifBlank { body.trim().take(REASON_LIMIT).ifBlank { status.description } }
    }

    private const val REASON_LIMIT = 200
  }
}

/** The `ErrorDetail` the API sends on a 4xx, or the body, or the status' own name. */
@kotlinx.serialization.Serializable
private data class ErrorDetail(
  val title: String = "",
  val description: String = "",
  val details: kotlinx.serialization.json.JsonElement? = null,
)
