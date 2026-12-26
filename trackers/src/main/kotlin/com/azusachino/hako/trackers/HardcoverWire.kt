package com.azusachino.hako.trackers

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * The GraphQL payloads and answers these operations read. Every type and field is named as
 * Hardcover's published schema names it (`schema.graphql` in hardcoverapp/hardcover-docs, and the
 * pages under `docs.hardcover.app/api/`); the client parses with `ignoreUnknownKeys`, so a field
 * Hardcover adds later is not a break.
 */

/**
 * One answer. `data` is the operation's object, `errors` what GraphQL refused; `error` and
 * `error_description` are the plain body the API documents for its HTTP error codes, which a
 * rejected request answers instead of an envelope.
 */
@Serializable
internal data class HardcoverEnvelope(
  val data: JsonElement? = null,
  val errors: List<HardcoverGraphQLError> = emptyList(),
  val error: String? = null,
  @SerialName("error_description") val errorDescription: String? = null,
)

/** One entry of `errors`; `extensions.code` is where an auth failure says `invalid-jwt`. */
@Serializable
internal data class HardcoverGraphQLError(
  val message: String = "",
  val extensions: JsonObject? = null,
)

/** `me` is a function returning `[users!]!`, so the account is the array's one element. */
@Serializable
internal data class HardcoverMeData(@SerialName("me") val me: List<HardcoverUser>? = null)

/** `users`: the account a token belongs to. */
@Serializable internal data class HardcoverUser(val id: Int = 0, val username: String = "")

/** `search` returns `SearchOutput`; `ids` are book ids and `error` is Typesense's refusal. */
@Serializable
internal data class HardcoverSearchData(@SerialName("search") val search: HardcoverSearch? = null)

@Serializable
internal data class HardcoverSearch(
  val ids: List<Int>? = null,
  val error: String? = null,
)

/** `editions`: one row per edition, whose `book_id` is the work a candidate names. */
@Serializable
internal data class HardcoverEditionsData(val editions: List<HardcoverEdition>? = null)

/**
 * One `editions` row, read two ways: top level, where [bookId] names the work an ISBN belongs to
 * (search by ISBN, `facts`), and nested under `books` in a shelf read, where the ISBNs are what
 * Rule 14's guard 4 reads from a pulled entry. Only the fields a query asks for are sent.
 */
@Serializable
internal data class HardcoverEdition(
  @SerialName("book_id") val bookId: Int = 0,
  @SerialName("isbn_13") val isbn13: String? = null,
  @SerialName("isbn_10") val isbn10: String? = null,
)

/** `books`: the work a candidate describes, with its first contribution's author. */
@Serializable internal data class HardcoverBooksData(val books: List<HardcoverBook>? = null)

/**
 * `books`: the work a candidate or a shelf entry describes (AC-26).
 *
 * The cover is [image], the `books.image` object relationship, whose `url` is the typed path to
 * one. `books.cached_image` is `jsonb!` — an untyped blob whose keys are not part of the schema —
 * so `image { url }` is the only field this client reads a cover from. It is `null` when a book has
 * no image, which stays a null cover on the candidate or entry rather than a failure.
 *
 * Source: <https://docs.hardcover.app/api/getting-started/> and the published `schema.graphql` in
 * <https://github.com/hardcoverapp/hardcover-docs>, `type books` and `type images`.
 */
@Serializable
internal data class HardcoverBook(
  val id: Int = 0,
  val title: String? = null,
  @SerialName("release_year") val releaseYear: Int? = null,
  val pages: Int? = null,
  val contributions: List<HardcoverContribution> = emptyList(),
  val image: HardcoverImage? = null,
  /** The work's first edition, as a shelf row asks for it: Rule 14's ISBN comes from here. */
  val editions: List<HardcoverEdition> = emptyList(),
)

/** `images`: the row `books.image` points at; `url` is the cover image's address. */
@Serializable internal data class HardcoverImage(val url: String? = null)

/** What `facts` reads in one answer: the work's page count and its editions' ISBNs. */
@Serializable
internal data class HardcoverFactsData(
  val books: List<HardcoverBook>? = null,
  val editions: List<HardcoverEdition>? = null,
)

@Serializable internal data class HardcoverContribution(val author: HardcoverAuthor? = null)

@Serializable internal data class HardcoverAuthor(val name: String = "")

/** `user_books`: the viewer's shelf row for a book, and the read its pages live on. */
@Serializable
internal data class HardcoverUserBooksData(
  @SerialName("user_books") val userBooks: List<HardcoverUserBook>? = null,
)

@Serializable
internal data class HardcoverUserBook(
  val id: Int,
  @SerialName("book_id") val bookId: Int? = null,
  @SerialName("status_id") val statusId: Int? = null,
  @SerialName("updated_at") val updatedAt: String? = null,
  @SerialName("user_book_reads") val reads: List<HardcoverRead> = emptyList(),
  /**
   * The `user_books.book` relationship, asked for so the entry carries its own title and cover
   * (AC-26) and Rule 14's inputs: `books.pages` and the first edition's ISBNs (guard 4).
   */
  val book: HardcoverBook? = null,
)

@Serializable
internal data class HardcoverRead(
  val id: Int,
  @SerialName("progress_pages") val progressPages: Int? = null,
)

/** What `insert_user_book` and `update_user_book` answer: the id, `error`, and the row it wrote. */
@Serializable
internal data class HardcoverUserBookIdType(
  val id: Int? = null,
  val error: String? = null,
  @SerialName("user_book") val userBook: HardcoverUserBook? = null,
)

/** What `insert_user_book_read` and `update_user_book_read` answer. */
@Serializable
internal data class HardcoverReadIdType(
  val id: Int? = null,
  val error: String? = null,
  @SerialName("user_book_read") val read: HardcoverRead? = null,
)

@Serializable
internal data class HardcoverInsertUserBookData(
  @SerialName("insert_user_book") val inserted: HardcoverUserBookIdType? = null,
)

@Serializable
internal data class HardcoverUpdateUserBookData(
  @SerialName("update_user_book") val updated: HardcoverUserBookIdType? = null,
)

@Serializable
internal data class HardcoverUpdateReadData(
  @SerialName("update_user_book_read") val updated: HardcoverReadIdType? = null,
)

@Serializable
internal data class HardcoverInsertReadData(
  @SerialName("insert_user_book_read") val inserted: HardcoverReadIdType? = null,
)

/** `books`, as the detail page's one read asks for it; every display field is nullable. */
@Serializable
internal data class HardcoverSubjectData(val books: List<HardcoverSubjectBook>? = null)

@Serializable
internal data class HardcoverSubjectBook(
  val description: String? = null,
  @SerialName("release_date") val releaseDate: String? = null,
  val rating: Double? = null,
  @SerialName("taggable_counts") val tagCounts: List<HardcoverTagCount>? = null,
)

/** `taggable_counts`: one tag on the book, with the share of its uses marked as a spoiler. */
@Serializable
internal data class HardcoverTagCount(
  @SerialName("spoiler_ratio") val spoilerRatio: Double? = null,
  val tag: HardcoverTag? = null,
)

@Serializable
internal data class HardcoverTag(
  val tag: String? = null,
  @SerialName("tag_category") val category: HardcoverTagCategory? = null,
)

@Serializable internal data class HardcoverTagCategory(val category: String? = null)
