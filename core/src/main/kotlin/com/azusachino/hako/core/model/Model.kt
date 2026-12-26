package com.azusachino.hako.core.model

import java.time.Instant
import kotlin.time.Duration

/** The three media kinds, and the trackers each one reaches (intent's table). */
enum class Kind {
  ANIME,
  MANGA,
  BOOK;

  val trackers: Set<TrackerId>
    get() =
      when (this) {
        ANIME,
        MANGA -> setOf(TrackerId.BANGUMI, TrackerId.ANILIST)
        BOOK -> setOf(TrackerId.BANGUMI, TrackerId.HARDCOVER)
      }

  fun allows(tracker: TrackerId): Boolean = tracker in trackers
}

enum class Status {
  PLANNING,
  CURRENT,
  COMPLETED,
  PAUSED,
  DROPPED,
}

enum class TrackerId {
  BANGUMI,
  ANILIST,
  HARDCOVER,
}

/**
 * One entry as a tracker confirmed it, in the tracker's own progress unit.
 *
 * [title] is the name the tracker's own response carried for the entry, when it carried one. It is
 * display data — the inbox's row, the title of an item made from an inbox entry — and **no sync or
 * mapping step reads it**: the engine merges status, progress and time only (rules 6 to 9), so a
 * title that disagrees between trackers changes nothing here.
 *
 * [coverUrl] and [titles] are display data on the same terms (AC-26): the cover a tracker showed
 * and the entry's names per language, each optional because not every response carries them.
 */
data class RemoteEntry(
  val remoteId: String,
  val status: Status,
  val progress: Int?,
  val updatedAt: Instant,
  val title: String? = null,
  /**
   * The cover image URL the tracker returned: Bangumi `images.large`, AniList `coverImage.large`,
   * Hardcover `image` (its `cached_image` when that is what it sent).
   */
  val coverUrl: String? = null,
  /** The entry's names per language (AC-26), blank until a client fills them. */
  val titles: Titles = Titles(),
  /** A book's ISBN-10/13, when the tracker's entry carries one (Rule 14's guard 4). */
  val isbn: String? = null,
  /** Episodes, chapters or pages, when the tracker's entry says (Rule 14's guard 4). */
  val total: Int? = null,
  /**
   * AC-95: the work's release date, display data on the same terms as [coverUrl] — no sync, match
   * or merge rule reads it. It can be partial (year, year-month or full date), is never padded with
   * an invented month or day, and an unreadable or empty one is absent.
   */
  val releaseDate: ReleaseDate? = null,
)

/** Why a tracker call failed; the engine reacts to the case, not to a message. */
sealed interface TrackerFailure {
  /** No answer at all: offline, a timeout or a dropped connection. */
  data object Transient : TrackerFailure

  /**
   * The tracker answered with HTTP [status] and nothing usable: a 5xx, or a body the client cannot
   * read. Retried exactly like [Transient]; kept apart so the owner is told which one happened.
   */
  data class BadAnswer(val status: Int) : TrackerFailure

  data class RateLimited(val retryAfter: Duration) : TrackerFailure

  data object Unauthorized : TrackerFailure

  data class Rejected(val reason: String) : TrackerFailure
}

/** The pending write for one link: target state, plus rule 10's retry bookkeeping. */
data class OwedWrite(
  val status: Status? = null,
  val progress: Int? = null,
  /** Rule 4's *correct progress*: write this progress even when it is lower. */
  val exact: Boolean = false,
  val attempts: Int = 0,
  /** When the write may be retried; `null` means now. */
  val dueAt: Instant? = null,
  val failure: TrackerFailure? = null,
)

/** An item's confirmed counterpart on one tracker. */
data class Link(
  val tracker: TrackerId,
  val remoteId: String,
  val offset: Int = 0,
  val confirmed: RemoteEntry? = null,
  val owed: OwedWrite? = null,
  /** Rule 11: the entry is gone from the tracker's collection; nothing is deleted locally. */
  val missing: Boolean = false,
)

/**
 * One title the owner tracks in the local collection (AC-58). `coverUrl`, `titles` and `updatedAt`
 * are **app-owned**: the engine never reads them, and `HakoDao.save` preserves them across sync
 * writes. [updatedAt] changes on every status or progress edit (including a pull merge that
 * advances either), which is what AC-65's *Last updated* sort reads; it defaults to
 * [statusChangedAt] so a state built before an edit arrives already carries a usable value.
 */
data class Item(
  val id: String,
  val kind: Kind,
  val status: Status = Status.PLANNING,
  val progress: Int = 0,
  val total: Int? = null,
  val statusChangedAt: Instant,
  val links: List<Link> = emptyList(),
  val coverUrl: String? = null,
  val titles: Titles = Titles(),
  /** A book's ISBN-10/13, app-owned, when the owner's add flow learned one (Rule 14's guard 4). */
  val isbn: String? = null,
  val updatedAt: Instant = statusChangedAt,
) {
  fun link(tracker: TrackerId): Link? = links.firstOrNull { it.tracker == tracker }
}

/** Everything the engine reads and returns; there is no other mutable state. */
data class SyncState(
  val items: List<Item> = emptyList(),
  val signedOut: Set<TrackerId> = emptySet(),
) {
  fun item(id: String): Item? = items.firstOrNull { it.id == id }

  fun withItem(item: Item): SyncState =
    copy(items = items.map { if (it.id == item.id) item else it })

  fun withLink(itemId: String, link: Link): SyncState =
    withItem(
      item(itemId)?.let { item ->
        item.copy(links = item.links.map { if (it.tracker == link.tracker) link else it })
      } ?: return this,
    )
}
