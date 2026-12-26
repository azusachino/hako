package com.azusachino.hako.trackers

import com.azusachino.hako.core.mapping.HardcoverStatus
import com.azusachino.hako.core.mapping.StatusMapping
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.CandidateFacts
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
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Hardcover, through its GraphQL API. Sources, all read 2026-12-11:
 * <https://docs.hardcover.app/api/getting-started/> (the endpoint, the `authorization` header, the
 * response codes, the User-Agent recommendation), the Guides under
 * <https://docs.hardcover.app/api/guides/> (search, progress, reading journal) and the published
 * `schema.graphql` in <https://github.com/hardcoverapp/hardcover-docs>, which every field and
 * variable below is named from.
 *
 * Hardcover carries books only, so `search` answers any other kind with an empty list and `write`
 * and `collection` refuse one. It is stateless except for the account behind a token: `user_books`
 * is addressed by `user_id` and never infers the account from the token, so a token's account id is
 * remembered after `me { id username }` — which is a function returning a one-element array.
 *
 * A pasted token may carry its `Bearer ` prefix; it is stripped here and the header built once.
 */
class HardcoverTracker(
  engine: HttpClientEngine,
  private val appVersion: String = HakoClient.VERSION,
) : Tracker {
  override val id: TrackerId = TrackerId.HARDCOVER

  private val http = HttpClient(engine) { expectSuccess = false }
  private val json = Json { ignoreUnknownKeys = true }

  private val viewers = ConcurrentHashMap<String, HardcoverUser>()

  /**
   * `me { id username }`: the account a pasted token belongs to, and the id shelf reads address.
   */
  override suspend fun viewer(token: String): TrackerResult<Viewer> =
    when (val account = account(token)) {
      is TrackerResult.Failed -> account
      is TrackerResult.Ok -> TrackerResult.Ok(Viewer(account.value.username))
    }

  /**
   * A book lookup in two steps. An ISBN-10/13 query asks `editions` for the works that edition
   * belongs to (`isbn_13` or `isbn_10`); any other text asks `search(query:, query_type: "Book")`
   * for ids. Both then read `books` for the title and the author the candidate carries, because
   * `SearchOutput.results` is untyped `jsonb` and its shape is not part of the schema.
   */
  override suspend fun search(
    token: String,
    kind: Kind,
    query: String,
  ): TrackerResult<List<Candidate>> {
    if (kind != Kind.BOOK) return TrackerResult.Ok(emptyList())
    val ids =
      when (val found = bookIds(token, query)) {
        is TrackerResult.Failed -> return found
        is TrackerResult.Ok -> found.value
      }
    if (ids.isEmpty()) return TrackerResult.Ok(emptyList())
    val variables = buildJsonObject {
      put("ids", buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } })
    }
    return call(token, QUERY_BOOKS, variables) { data ->
      val books =
        json.decodeFromJsonElement<HardcoverBooksData>(data).books
          ?: malformed("Hardcover returned no books")
      val byId = books.associateBy { it.id }
      // Search relevance is the order found above, so the hydrated books follow it.
      ids.mapNotNull { byId[it]?.candidate() }
    }
  }

  /**
   * A candidate is the work's id and title; its alternate the author, or the year without one; its
   * `total` the work's page count, a book's unit in `docs/spec.md`; its cover the `url` on the
   * book's `image` (AC-26). Hardcover names a book once, so its title is [Titles.original] and
   * every other language stays unset.
   */
  private fun HardcoverBook.candidate(): Candidate {
    val name = title?.takeIf { it.isNotBlank() } ?: malformed("Hardcover returned book $id unnamed")
    val author = contributions.firstNotNullOfOrNull { it.author?.name?.takeIf(String::isNotBlank) }
    return Candidate(
      remoteId = id.toString(),
      title = name,
      alternateTitle = author ?: releaseYear?.toString(),
      total = pages?.takeIf { it > 0 },
      coverUrl = coverUrl(),
      titles = Titles(original = name),
      year = releaseYear,
    )
  }

  /**
   * The cover a book shows. Hardcover's schema types `books.cached_image` as `jsonb`, so its keys
   * are not part of the contract; the `books.image` relationship's `url` is, and a book with no
   * image answers `null` there.
   */
  private fun HardcoverBook.coverUrl(): String? = image?.url?.takeIf { it.isNotBlank() }

  /**
   * AC-7's other direction: a picked book's page count and its ISBN. Both are one answer — `books`
   * carries `pages` and `editions` the ISBNs — so a Bangumi search after a Hardcover pick can go by
   * ISBN rather than by a title that may not translate.
   */
  override suspend fun facts(token: String, remoteId: String): TrackerResult<CandidateFacts> {
    val bookId = bookIdOf(remoteId) ?: return notAnId(remoteId)
    val variables = buildJsonObject { put("id", bookId) }
    return call(token, QUERY_FACTS, variables) { data ->
      val facts = json.decodeFromJsonElement<HardcoverFactsData>(data)
      CandidateFacts(
        total = facts.books?.firstOrNull()?.pages?.takeIf { it > 0 },
        isbn =
          facts.editions
            .orEmpty()
            .mapNotNull {
              it.isbn13?.takeIf(String::isNotBlank) ?: it.isbn10?.takeIf(String::isNotBlank)
            }
            .firstOrNull(),
      )
    }
  }

  /**
   * One book's display facts for the detail page: `books.description`, `release_date`, `rating`
   * (the average, 0 to 5, rounded here to one decimal) and the tags of `taggable_counts`, most used
   * first. Tags mostly marked as spoilers and content warnings are left out. All read 2026-12-26
   * from <https://docs.hardcover.app/api/graphql/schemas/books/> and
   * <https://docs.hardcover.app/api/graphql/schemas/tags/>; the `taggable_counts` fields and the
   * `ContentWarning` category name are from `schema.graphql` in
   * <https://github.com/hardcoverapp/hardcover-docs>. `cached_tags` is untyped `jsonb`, so it is
   * not read.
   *
   * AC-90: every display field this read takes is read leniently — one sent in another JSON type
   * than the schema names reads as absent (a number sent as text reads as its number), and one bad
   * tag drops that tag alone — so a single mistyped field never hides the book's other details. A
   * tag whose spoiler or warning mark is present but unreadable is dropped, never shown.
   */
  suspend fun subject(token: String, remoteId: String): TrackerResult<SubjectDetail> {
    val bookId = bookIdOf(remoteId) ?: return notAnId(remoteId)
    val variables = buildJsonObject { put("id", bookId) }
    return call(token, QUERY_SUBJECT, variables) { data ->
      val book =
        (data["books"] as? JsonArray)?.firstOrNull() as? JsonObject
          ?: malformed("Hardcover returned no book $bookId")
      SubjectDetail(
        summary = book.lenientString("description")?.trim().orEmpty(),
        tags =
          (book["taggable_counts"] as? JsonArray)
            .orEmpty()
            .mapNotNull { (it as? JsonObject)?.shown() }
            .distinct()
            .take(TAG_LIMIT),
        date = book.lenientString("release_date")?.takeIf { it.isNotBlank() },
        platform = null,
        score =
          book.lenientNumber("rating")?.takeIf { it > 0 }?.let { (it * 10).roundToInt() / 10.0 },
        totalEpisodes = null,
      )
    }
  }

  /**
   * A tag's name, or `null` when it is not shown: a spoiler ratio above the limit, a content
   * warning, or a spoiler or warning mark that is present but unreadable — an unexpected type
   * rather than a missing or null one. A missing or null mark reads as no spoiler and no warning.
   */
  private fun JsonObject.shown(): String? {
    if (present("spoiler_ratio") != null) {
      val ratio = lenientNumber("spoiler_ratio") ?: return null
      if (ratio > SPOILER_LIMIT) return null
    }
    val tag = present("tag") as? JsonObject ?: return null
    val categoryNode = tag.present("tag_category")
    val category =
      if (categoryNode == null) null
      else {
        val categoryObject = categoryNode as? JsonObject ?: return null
        if (categoryObject.present("category") == null) null
        else categoryObject.lenientString("category") ?: return null
      }
    if (category?.replace(" ", "").equals(CONTENT_WARNING, ignoreCase = true)) {
      return null
    }
    return tag.lenientString("tag")?.trim()?.takeIf { it.isNotEmpty() }
  }

  /** A field that is present and not `null`; absent and `null` both read as `null` here. */
  private fun JsonObject.present(key: String): JsonElement? =
    this[key]?.takeUnless { it is JsonNull }

  /** The ids a query names: editions' works for an ISBN, `search`'s ids for anything else. */
  private suspend fun bookIds(token: String, query: String): TrackerResult<List<Int>> {
    val isbn = isbnOf(query)
    if (isbn == null) {
      val variables = buildJsonObject {
        put("query", query)
        put("perPage", SEARCH_LIMIT)
      }
      return call(token, QUERY_SEARCH, variables) { data ->
        val search =
          json.decodeFromJsonElement<HardcoverSearchData>(data).search
            ?: malformed("Hardcover returned no search")
        search.error?.takeIf { it.isNotBlank() }?.let { rejected(it) }
        search.ids.orEmpty()
      }
    }
    val variables = buildJsonObject { put("isbns", buildJsonArray { add(JsonPrimitive(isbn)) }) }
    return call(token, QUERY_EDITIONS_BY_ISBN, variables) { data ->
      val editions =
        json.decodeFromJsonElement<HardcoverEditionsData>(data).editions
          ?: malformed("Hardcover returned no editions")
      editions.map { it.bookId }.distinct()
    }
  }

  /**
   * The viewer's own `user_books` row for the book. No row is `Ok(null)` (rule 11): the shelf has
   * the book missing, and nothing on Hardcover has to be deleted to say so.
   */
  override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> {
    val bookId = bookIdOf(remoteId) ?: return notAnId(remoteId)
    return shelf(token, bookId) { row -> row?.let { entry(it) } }
  }

  /**
   * An entry is the row's `status_id` through `:core`'s mapping, its pages the latest
   * `user_book_reads` row's `progress_pages` (a book with no read yet has none), and its time
   * `updated_at`. `status_id` 6, Ignored, is not one of the local statuses: the row is not tracked,
   * so it reads as no entry rather than as a status this app would then write back. The row's own
   * `book` adds the title and the cover, with the title also as [Titles.original] (AC-26); both are
   * optional, because a book may have no cover and the relationship may carry nothing.
   */
  private fun entry(row: HardcoverUserBook): RemoteEntry? {
    val statusId = row.statusId ?: malformed("Hardcover sent shelf row ${row.id} with no status")
    val status = HardcoverStatus.byId(statusId) ?: return null
    val bookId = row.bookId ?: malformed("Hardcover sent shelf row ${row.id} with no book")
    val updatedAt =
      row.updatedAt?.takeIf { it.isNotBlank() }
        ?: malformed("Hardcover sent book $bookId with no update time")
    val book = row.book
    val title = book?.title?.takeIf { it.isNotBlank() }
    return RemoteEntry(
      remoteId = bookId.toString(),
      status = StatusMapping.fromHardcover(status),
      progress = row.reads.firstOrNull()?.progressPages,
      updatedAt = offsetDate(updatedAt),
      title = title,
      coverUrl = book?.coverUrl(),
      titles = Titles(original = title),
      // Rule 14's guard 4 reads the entry's ISBN and total (docs/spec.md, Rule 14): the work's own
      // `pages`, and the ISBN of its first edition, the same field `facts` reads.
      total = book?.pages?.takeIf { it > 0 },
      // AC-95: `books.release_date`, read as leniently as `subject` reads it — a value sent in
      // another JSON type than the schema names is absent, never a failed list.
      releaseDate =
        ReleaseDate.parse(
          (book?.releaseDate as? JsonPrimitive)?.takeIf { it.isString }?.content,
        ),
      isbn =
        book
          ?.editions
          .orEmpty()
          .mapNotNull {
            it.isbn13?.takeIf(String::isNotBlank) ?: it.isbn10?.takeIf(String::isNotBlank)
          }
          .firstOrNull(),
    )
  }

  /**
   * What the engine owes, as Hardcover's own shape (rule 6: only the non-null fields):
   * - no shelf row yet -> `insert_user_book`, which `UserBookCreateInput` documents as taking the
   *   book and, when one is owed, the status;
   * - a row -> `update_user_book(id:, object: {status_id:})`, and nothing when no status is owed;
   * - pages -> the latest read's `progress_pages` through `update_user_book_read`, or
   *   `insert_user_book_read` when the row has no read at all (a book only ever added to a shelf).
   *
   * The status write runs first: setting a row to Currently Reading starts a read server-side, and
   * the mutation returns the read the pages then belong to.
   */
  override suspend fun write(
    token: String,
    remoteId: String,
    kind: Kind,
    status: Status?,
    progress: Int?,
  ): TrackerResult<Unit> {
    if (kind != Kind.BOOK) refuseKind("book $remoteId")
    val bookId = bookIdOf(remoteId) ?: return notAnId(remoteId)
    if (status == null && progress == null) return TrackerResult.Ok(Unit)
    val shelfRow =
      when (val read = shelf(token, bookId) { row -> row }) {
        is TrackerResult.Failed -> return read
        is TrackerResult.Ok -> read.value
      }
    var row = shelfRow
    if (row == null) {
      val created =
        when (val written = create(token, bookId, status)) {
          is TrackerResult.Failed -> return written
          is TrackerResult.Ok -> written.value
        }
      row = created
    } else if (status != null) {
      val updated =
        when (val written = updateStatus(token, row.id, status)) {
          is TrackerResult.Failed -> return written
          is TrackerResult.Ok -> written.value ?: row
        }
      row = updated
    }
    if (progress == null) return TrackerResult.Ok(Unit)
    val read = row.reads.firstOrNull()
    return if (read == null) insertRead(token, row.id, progress)
    else updateRead(token, read.id, progress)
  }

  /**
   * `insert_user_book`: the row, then whatever read the server started for the status it was given.
   */
  private suspend fun create(
    token: String,
    bookId: Int,
    status: Status?,
  ): TrackerResult<HardcoverUserBook> {
    val variables = buildJsonObject {
      put("bookId", bookId)
      status?.let { put("statusId", StatusMapping.toHardcover(it).id) }
    }
    return call(token, MUTATION_INSERT_USER_BOOK, variables) { data ->
      val answer =
        json.decodeFromJsonElement<HardcoverInsertUserBookData>(data).inserted
          ?: malformed("Hardcover did not answer the insert for book $bookId")
      answer.confirmed()
        ?: answer.id?.let { HardcoverUserBook(id = it) }
        ?: malformed("Hardcover sent no shelf row for book $bookId")
    }
  }

  /** `update_user_book`: the row after the status, with the read a new status may have started. */
  private suspend fun updateStatus(
    token: String,
    id: Int,
    status: Status,
  ): TrackerResult<HardcoverUserBook?> {
    val variables = buildJsonObject {
      put("id", id)
      put("statusId", StatusMapping.toHardcover(status).id)
    }
    return call(token, MUTATION_UPDATE_USER_BOOK, variables) { data ->
      val answer =
        json.decodeFromJsonElement<HardcoverUpdateUserBookData>(data).updated
          ?: malformed("Hardcover did not answer the update of shelf row $id")
      answer.confirmed()
    }
  }

  /** `update_user_book_read`: the read in progress takes the page count. */
  private suspend fun updateRead(token: String, id: Int, progress: Int): TrackerResult<Unit> {
    val variables = buildJsonObject {
      put("id", id)
      put("progressPages", progress)
    }
    return call(token, MUTATION_UPDATE_USER_BOOK_READ, variables) { data ->
      val answer =
        json.decodeFromJsonElement<HardcoverUpdateReadData>(data).updated
          ?: malformed("Hardcover did not answer the update of read $id")
      if (answer.error?.isNotBlank() == true) rejected(answer.error)
      if (answer.id == null) malformed("Hardcover sent no read id for the write to read $id")
    }
  }

  /** `insert_user_book_read`: a row with no read yet gains one holding the pages. */
  private suspend fun insertRead(
    token: String,
    userBookId: Int,
    progress: Int,
  ): TrackerResult<Unit> {
    val variables = buildJsonObject {
      put("userBookId", userBookId)
      put("progressPages", progress)
    }
    return call(token, MUTATION_INSERT_USER_BOOK_READ, variables) { data ->
      val answer =
        json.decodeFromJsonElement<HardcoverInsertReadData>(data).inserted
          ?: malformed("Hardcover did not answer the read insert for shelf row $userBookId")
      if (answer.error?.isNotBlank() == true) rejected(answer.error)
      if (answer.id == null) malformed("Hardcover sent no id for the read of shelf row $userBookId")
    }
  }

  /**
   * `user_books(where: {user_id:}, order_by: {id: asc}, limit:, offset:)`, paged until a page comes
   * back short — the docs' own rule for reading a table in full. Rows Hardcover does not track
   * (Ignored) are dropped, which is why the offset advances by the rows returned and not by the
   * entries kept.
   */
  override suspend fun collection(token: String, kind: Kind): TrackerResult<List<RemoteEntry>> {
    if (kind != Kind.BOOK) refuseKind("the book collection")
    val account =
      when (val known = account(token)) {
        is TrackerResult.Failed -> return known
        is TrackerResult.Ok -> known.value
      }
    val entries = mutableListOf<RemoteEntry>()
    var offset = 0
    while (true) {
      val variables = buildJsonObject {
        put("userId", account.id)
        put("limit", COLLECTION_PAGE)
        put("offset", offset)
      }
      val page =
        when (
          val answer =
            call(token, QUERY_COLLECTION, variables) { data ->
              val rows =
                json.decodeFromJsonElement<HardcoverUserBooksData>(data).userBooks
                  ?: malformed("Hardcover returned no user_books")
              rows.mapNotNull { entry(it) } to rows.size
            }
        ) {
          is TrackerResult.Failed -> return answer
          is TrackerResult.Ok -> answer.value
        }
      entries += page.first
      offset += page.second
      if (page.second < COLLECTION_PAGE) return TrackerResult.Ok(entries)
    }
  }

  /** The account behind a token, fetched once per token and remembered ([HardcoverUser]). */
  private suspend fun account(token: String): TrackerResult<HardcoverUser> =
    viewers[credential(token)]?.let { TrackerResult.Ok(it) }
      ?: call(token, QUERY_VIEWER, NO_VARIABLES) { data ->
        val me =
          json.decodeFromJsonElement<HardcoverMeData>(data).me?.firstOrNull()
            ?: malformed("Hardcover returned no viewer")
        if (me.username.isBlank()) malformed("Hardcover returned a viewer with no name")
        viewers[credential(token)] = me
        me
      }

  /** The viewer's shelf row for one book, or `null` when the book is not on it. */
  private suspend fun <T> shelf(
    token: String,
    bookId: Int,
    decode: (HardcoverUserBook?) -> T,
  ): TrackerResult<T> {
    val account =
      when (val known = account(token)) {
        is TrackerResult.Failed -> return known
        is TrackerResult.Ok -> known.value
      }
    val variables = buildJsonObject {
      put("userId", account.id)
      put("bookId", bookId)
    }
    return call(token, QUERY_USER_BOOK, variables) { data ->
      val rows =
        json.decodeFromJsonElement<HardcoverUserBooksData>(data).userBooks
          ?: malformed("Hardcover returned no user_books")
      decode(rows.firstOrNull())
    }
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
          header(HttpHeaders.Authorization, "Bearer ${credential(token)}")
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
   * transient failure too, and a field the operation refuses is a rejection.
   */
  private fun <T> Exchange.answered(decode: (JsonObject) -> T): TrackerResult<T> {
    val envelope = envelope()
    val errors = envelope?.errors ?: emptyList()
    if (!status.isSuccess() || errors.isNotEmpty()) {
      return TrackerResult.Failed(
        HttpFailures.of(status, retryAfter, signedOut = signedOut(errors, envelope)) {
          reason(errors, envelope)
        },
      )
    }
    val data =
      envelope?.data as? JsonObject
        ?: return TrackerResult.Failed(TrackerFailure.BadAnswer(status.value))
    return try {
      TrackerResult.Ok(decode(data))
    } catch (e: RejectedBody) {
      TrackerResult.Failed(TrackerFailure.Rejected(e.reason))
    } catch (e: SerializationException) {
      TrackerResult.Failed(TrackerFailure.BadAnswer(status.value))
    } catch (e: MalformedBody) {
      TrackerResult.Failed(TrackerFailure.BadAnswer(status.value))
    }
  }

  private fun Exchange.envelope(): HardcoverEnvelope? =
    try {
      json.decodeFromString<HardcoverEnvelope>(body)
    } catch (e: SerializationException) {
      null
    }

  /**
   * A token Hardcover no longer accepts. The getting-started page documents the 401 with
   * `{"error":"invalid_token"}`; a GraphQL answer can also carry the refusal in `errors`, with
   * `invalid-jwt` in `extensions.code`, which is why both bodies are read.
   */
  private fun signedOut(
    errors: List<HardcoverGraphQLError>,
    envelope: HardcoverEnvelope?,
  ): Boolean {
    if (envelope?.error?.trim()?.equals(INVALID_TOKEN, ignoreCase = true) == true) return true
    return errors.any { error ->
      val code = error.extensions?.get("code")?.jsonPrimitive?.content.orEmpty()
      (error.message + " " + code).containsAnyOf(AUTH_HINTS)
    }
  }

  private fun String.containsAnyOf(hints: List<String>): Boolean = hints.any {
    contains(it, ignoreCase = true)
  }

  /**
   * Why Hardcover refused: the GraphQL error if it sent one, else the plain `error` (and
   * `error_description`) its response-code table documents, else the body, else the status' name.
   */
  private fun Exchange.reason(
    errors: List<HardcoverGraphQLError>,
    envelope: HardcoverEnvelope?,
  ): String {
    errors
      .firstOrNull()
      ?.message
      ?.takeIf { it.isNotBlank() }
      ?.let {
        return it
      }
    val described =
      listOfNotNull(
          envelope?.error?.takeIf { it.isNotBlank() },
          envelope?.errorDescription?.takeIf { it.isNotBlank() },
        )
        .joinToString(": ")
    return described.ifBlank {
      body.trim().take(REASON_LIMIT).ifBlank { status.description }
    }
  }

  /** A pasted token with or without its `Bearer ` prefix, which the header adds back once. */
  private fun credential(token: String): String {
    val trimmed = token.trim()
    return trimmed.substringAfter(BEARER, trimmed).trim()
  }

  private fun bookIdOf(remoteId: String): Int? = remoteId.trim().toIntOrNull()?.takeIf { it > 0 }

  /** Hardcover ids are numbers; a link holding anything else is a rejected request (rule 10). */
  private fun notAnId(remoteId: String): TrackerResult.Failed =
    TrackerResult.Failed(TrackerFailure.Rejected("Hardcover ids are numbers, not \"$remoteId\""))

  /** The ISBN-10/13 form of a query, or `null` when the query is a title. */
  private fun isbnOf(query: String): String? {
    val compact = query.filterNot { it.isWhitespace() || it == '-' }
    return compact.takeIf { ISBN_10.matches(it) || ISBN_13.matches(it) }
  }

  private fun offsetDate(text: String): Instant =
    try {
      OffsetDateTime.parse(text).toInstant()
    } catch (e: DateTimeParseException) {
      malformed("Hardcover sent an unreadable update time: $text")
    }

  /**
   * A mutation's own `error` field is rule 10's rejection; what it answers otherwise is the row it
   * wrote, or nothing when it confirmed only by id.
   */
  private fun HardcoverUserBookIdType.confirmed(): HardcoverUserBook? {
    error?.takeIf { it.isNotBlank() }?.let { rejected(it) }
    return userBook
  }

  /** `docs/intent.md`'s table: Hardcover holds books, so another kind never reaches it. */
  private fun refuseKind(what: String): Nothing =
    throw IllegalArgumentException(
      "Hardcover has books only (docs/intent.md, trackers table): $what",
    )

  private class Exchange(
    val status: HttpStatusCode,
    val retryAfter: String?,
    val body: String,
  )

  companion object {
    /** The one endpoint; the getting-started page requires `POST` here for every operation. */
    const val BASE_URL: String = "https://api.hardcover.app/v1/graphql"

    /** `search`'s `per_page`, the same size a search screen shows elsewhere in the app. */
    private const val SEARCH_LIMIT = 20

    /** `user_books` has no cap; a page this large keeps a pull to a couple of requests. */
    private const val COLLECTION_PAGE = 100

    /** The chips the description draws, and the rows asked for so filtering still leaves them. */
    private const val TAG_LIMIT = 10
    private const val TAG_ROWS = 30

    /** A tag more than half of its uses mark as a spoiler stays off the page. */
    private const val SPOILER_LIMIT = 0.5

    private const val CONTENT_WARNING = "ContentWarning"

    /** The reason text stops here, so a rejection never carries a whole page. */
    private const val REASON_LIMIT = 200

    /** What the response-code table calls an invalid token. */
    private const val INVALID_TOKEN = "invalid_token"

    /** The prefix a pasted token may carry, which the `authorization` header adds once. */
    private const val BEARER = "Bearer "

    /** How Hardcover's bodies say a token is no longer accepted. */
    private val AUTH_HINTS: List<String> =
      listOf("invalid_token", "invalid jwt", "invalid-jwt", "invalid token", "not authenticated")

    /** The `user_books` fields every shelf read wants, with the read the pages live on. */
    private val SHELF_FIELDS =
      """
      id
      book_id
      status_id
      updated_at
      book {
        title
        release_date
        pages
        image {
          url
        }
        editions(order_by: {id: asc}, limit: 1) {
          isbn_13
          isbn_10
        }
      }
      user_book_reads(order_by: {id: desc}, limit: 1) {
        id
        progress_pages
      }
      """
        .trimIndent()

    private val ISBN_10 = Regex("\\d{9}[\\dXx]")
    private val ISBN_13 = Regex("\\d{13}")

    private val NO_VARIABLES: JsonObject = JsonObject(emptyMap())

    private val QUERY_VIEWER =
      """
      query Viewer {
        me {
          id
          username
        }
      }
      """
        .trimIndent()

    private val QUERY_SEARCH =
      """
      query Search(${'$'}query: String!, ${'$'}perPage: Int!) {
        search(query: ${'$'}query, query_type: "Book", per_page: ${'$'}perPage, page: 1) {
          ids
          error
        }
      }
      """
        .trimIndent()

    private val QUERY_EDITIONS_BY_ISBN =
      """
      query EditionsByIsbn(${'$'}isbns: [String!]!) {
        editions(where: {_or: [{isbn_13: {_in: ${'$'}isbns}}, {isbn_10: {_in: ${'$'}isbns}}]}) {
          book_id
        }
      }
      """
        .trimIndent()

    private val QUERY_BOOKS =
      """
      query Books(${'$'}ids: [Int!]!) {
        books(where: {id: {_in: ${'$'}ids}}) {
          id
          title
          release_year
          pages
          image {
            url
          }
          contributions(order_by: {id: asc}, limit: 1) {
            author {
              name
            }
          }
        }
      }
      """
        .trimIndent()

    /**
     * One book's page count and the ISBNs its editions carry (AC-7); `limit` keeps the read small.
     */
    private val QUERY_FACTS =
      """
      query Facts(${'$'}id: Int!) {
        books(where: {id: {_eq: ${'$'}id}}) {
          pages
        }
        editions(where: {book_id: {_eq: ${'$'}id}}, order_by: {id: asc}, limit: 5) {
          isbn_13
          isbn_10
        }
      }
      """
        .trimIndent()

    private val QUERY_SUBJECT =
      """
      query Subject(${'$'}id: Int!) {
        books(where: {id: {_eq: ${'$'}id}}) {
          description
          release_date
          rating
          taggable_counts(order_by: {count: desc}, limit: $TAG_ROWS) {
            spoiler_ratio
            tag {
              tag
              tag_category {
                category
              }
            }
          }
        }
      }
      """
        .trimIndent()

    private val QUERY_USER_BOOK =
      """
      query UserBook(${'$'}userId: Int!, ${'$'}bookId: Int!) {
        user_books(where: {user_id: {_eq: ${'$'}userId}, book_id: {_eq: ${'$'}bookId}}, limit: 1) {
          $SHELF_FIELDS
        }
      }
      """
        .trimIndent()

    private val QUERY_COLLECTION =
      """
      query Collection(${'$'}userId: Int!, ${'$'}limit: Int!, ${'$'}offset: Int!) {
        user_books(where: {user_id: {_eq: ${'$'}userId}}, order_by: {id: asc}, limit: ${'$'}limit, offset: ${'$'}offset) {
          $SHELF_FIELDS
        }
      }
      """
        .trimIndent()

    private val MUTATION_INSERT_USER_BOOK =
      """
      mutation InsertUserBook(${'$'}bookId: Int!, ${'$'}statusId: Int) {
        insert_user_book(object: {book_id: ${'$'}bookId, status_id: ${'$'}statusId}) {
          id
          error
          user_book {
            $SHELF_FIELDS
          }
        }
      }
      """
        .trimIndent()

    private val MUTATION_UPDATE_USER_BOOK =
      """
      mutation UpdateUserBook(${'$'}id: Int!, ${'$'}statusId: Int!) {
        update_user_book(id: ${'$'}id, object: {status_id: ${'$'}statusId}) {
          id
          error
          user_book {
            $SHELF_FIELDS
          }
        }
      }
      """
        .trimIndent()

    private val MUTATION_UPDATE_USER_BOOK_READ =
      """
      mutation UpdateUserBookRead(${'$'}id: Int!, ${'$'}progressPages: Int!) {
        update_user_book_read(id: ${'$'}id, object: {progress_pages: ${'$'}progressPages}) {
          id
          error
          user_book_read {
            id
            progress_pages
          }
        }
      }
      """
        .trimIndent()

    private val MUTATION_INSERT_USER_BOOK_READ =
      """
      mutation InsertUserBookRead(${'$'}userBookId: Int!, ${'$'}progressPages: Int!) {
        insert_user_book_read(user_book_id: ${'$'}userBookId, user_book_read: {progress_pages: ${'$'}progressPages}) {
          id
          error
          user_book_read {
            id
            progress_pages
          }
        }
      }
      """
        .trimIndent()
  }
}
