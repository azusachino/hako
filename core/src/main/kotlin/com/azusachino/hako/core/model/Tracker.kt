package com.azusachino.hako.core.model

/** A tracker call's outcome; a failure is a case the engine reacts to, never an exception. */
sealed interface TrackerResult<out T> {
  data class Ok<T>(val value: T) : TrackerResult<T>

  data class Failed(val failure: TrackerFailure) : TrackerResult<Nothing>
}

data class Viewer(val name: String)

data class Candidate(
  val remoteId: String,
  val title: String,
  val alternateTitle: String? = null,
  /** Episodes, chapters or pages, when the search result says; a book's pages come from [facts]. */
  val total: Int? = null,
  /** A book's ISBN, when the search result or [facts] knows it (AC-7). */
  val isbn: String? = null,
  /**
   * The cover image URL the search result carried: Bangumi `images.large`, AniList
   * `coverImage.large`, Hardcover `image` (its `cached_image` when that is what it sent).
   */
  val coverUrl: String? = null,
  /**
   * The result's names per language (AC-26). Display data only, like [title] and [coverUrl]: adding
   * it changes no search, write or merge.
   */
  val titles: Titles = Titles(),
  /**
   * What tells two results of one name apart: the form as the tracker names it (`TV`, `Light
   * novel`, 漫画) and the year it started. Display data only, `null` when the result says neither.
   */
  val format: String? = null,
  val year: Int? = null,
)

/**
 * What only a tracker's own detail endpoint carries, read after the owner picks a candidate: a
 * book's ISBN (AC-7's second side is searched by it) and its page count (AC-5's `total`). A tracker
 * with no such endpoint keeps [Tracker.facts]'s default and answers nothing new.
 */
data class CandidateFacts(val total: Int? = null, val isbn: String? = null)

/**
 * One tracker's operations. Implementations live in `:trackers` and map their wire types to the
 * local [Status] and to the tracker's own progress unit, so the engine never sees a wire format.
 */
interface Tracker {
  val id: TrackerId

  suspend fun viewer(token: String): TrackerResult<Viewer>

  suspend fun search(token: String, kind: Kind, query: String): TrackerResult<List<Candidate>>

  /**
   * The facts a search result does not carry. Only Bangumi and Hardcover have a detail endpoint
   * that adds any (a book's ISBN); the default keeps that out of every other client.
   */
  suspend fun facts(token: String, remoteId: String): TrackerResult<CandidateFacts> =
    TrackerResult.Ok(CandidateFacts())

  /**
   * A subject's related works (AC-27): its prequels, sequels, adaptations and spin-offs, each with
   * the tracker's own label for the relation. Bangumi is the one tracker with such an endpoint, so
   * the default answers an empty list and every other client stays out of it.
   */
  suspend fun related(token: String, remoteId: String): TrackerResult<List<Relation>> =
    TrackerResult.Ok(emptyList())

  /** `Ok(null)` when the tracker no longer has the entry (rule 11). */
  suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?>

  /**
   * Writes only the fields that are non-null; progress is in this tracker's unit. The kind is the
   * item's, because a tracker's own type cannot always tell the kinds apart (Bangumi's book type
   * covers both manga and book).
   */
  suspend fun write(
    token: String,
    remoteId: String,
    kind: Kind,
    status: Status?,
    progress: Int?,
  ): TrackerResult<Unit>

  suspend fun collection(token: String, kind: Kind): TrackerResult<List<RemoteEntry>>
}
