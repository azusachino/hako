package com.azusachino.hako.core.backup

import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.ReleaseDate
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * AC-52's backup file, as a document shape the JVM can test: the format lives in `:core` so it
 * needs no Android (ADR 0004, "The backup file is versioned JSON, and it carries no credential").
 *
 * The document is deliberately its own model rather than the engine's `SyncState`:
 *
 * - It is flat, one array per table — `items`, `links`, `outbox`, `inbox`, `activityLog` — because
 *   that is the shape a restore writes back, and because a document whose arrays nest is a schema
 *   change every time the engine's model nests.
 * - It has **no field for a token, a client secret, a refresh token or an account name**. Those
 *   stay in the token store (AC-4); a backup is meant to be copied to a laptop, a cloud folder or
 *   another phone, which is exactly where a credential must not go. The boundary is the model's
 *   shape, not a filter over it.
 * - Every name here is the document's, so a future version can move the engine's model without
 *   moving the file. What a reader may rely on across versions is `format`, `version` and the five
 *   keys of [BackupData].
 */

/** AC-52: the document names itself, so a restore refuses a file that is not hako's. */
const val BACKUP_FORMAT: String = "hako-backup"

/**
 * The version this build writes and the newest it reads. A file newer than this is refused and the
 * library is left untouched; an older one is migrated forward on read ([BackupCodec.decode]).
 *
 * Version 2 adds [BackupItem.title], the app's own display name for an item (AC-9). Version 3
 * (AC-75) adds [BackupData.activityLog] — Rule 13's append-only rows, restored empty from a v1 or
 * v2 file — the v6 item and inbox fields ([BackupItem.coverUrl], [BackupItem.titles],
 * [BackupItem.updatedAt], [BackupInboxEntry.coverUrl], [BackupInboxEntry.titles]), and the ISBN
 * fields Rule 14's guard 4 reads ([BackupItem.isbn], [BackupEntry.isbn], [BackupEntry.total]),
 * optional with null defaults so a v1 or v2 file reads unchanged. Version 1 could not carry a
 * title: it was the engine's state, and `SyncState` has no title — the app reads the stored one
 * back before rewriting a row, which is why `HakoDao.save` does the same. Restoring a version 1
 * file therefore restores every item with no title rather than dropping the item.
 *
 * Version 4 adds rule 15's [BackupData.merges] and [BackupData.different], both empty in an older
 * file.
 */
const val BACKUP_VERSION: Int = 4

/**
 * One backup file (AC-52): `format`, `version`, `createdAt` and `data`, where [data] holds the
 * library, its links, the owed writes, the inbox and the settings.
 *
 * [version] defaults to [BACKUP_VERSION] because a caller writing a file writes the current format;
 * [BackupCodec.decode] always answers a document at [BACKUP_VERSION], so a migrated file re-encodes
 * as the current one.
 */
@Serializable
data class BackupDocument(
  val format: String = BACKUP_FORMAT,
  val version: Int = BACKUP_VERSION,
  /** UTC, ISO 8601, as AC-52 states; [InstantIso8601Serializer] is the only writer. */
  @Serializable(with = InstantIso8601Serializer::class) val createdAt: Instant,
  val data: BackupData,
)

/**
 * AC-52's `data`, as AC-75 extends it: the six sections a restore writes back. `signInState`
 * (rule 10) is not one of them — a sign-out is a tracker's answer about a token the file never
 * carries. A restored device signs in again and its owed writes drain on the next pull.
 */
@Serializable
data class BackupData(
  val items: List<BackupItem>,
  val links: List<BackupLink>,
  val outbox: List<BackupOwedWrite>,
  val inbox: List<BackupInboxEntry>,
  /** Rule 13's append-only rows (AC-75); a v1 or v2 file arrives with this section empty. */
  val activityLog: List<BackupActivityEvent> = emptyList(),
  /**
   * The settings' preferences, preference name to its value as text. The keys and the encoding
   * belong to the settings store; the document keeps them opaque so a preference added in a later
   * slice travels in an older file's format without a format change.
   */
  val settings: Map<String, String>,
  /** Rule 15's merges, so a restored device can still split one. */
  val merges: List<BackupMerge> = emptyList(),
  /** Rule 15's pairs the owner called different works. */
  val different: List<BackupDifferent> = emptyList(),
)

/**
 * One merge as it can be taken back: both items as they were, their links, and when the activity
 * rows that moved were written.
 */
@Serializable
data class BackupMerge(
  @Serializable(with = InstantIso8601Serializer::class) val mergedAt: Instant,
  val kept: BackupItem,
  val dropped: BackupItem,
  val links: List<BackupLink>,
  val movedActivity:
    List<
      @Serializable(with = InstantIso8601Serializer::class)
      Instant,
    > =
    emptyList(),
)

@Serializable
data class BackupDifferent(
  val tracker: TrackerId,
  val remoteId: String,
  val otherTracker: TrackerId,
  val otherRemoteId: String,
)

/**
 * One library item. [title] and the v6 fields (AC-75) are app data: the engine's state carries
 * none.
 */
@Serializable
data class BackupItem(
  val id: String,
  val title: String?,
  val kind: Kind,
  val status: Status,
  val progress: Int,
  val total: Int?,
  @Serializable(with = InstantIso8601Serializer::class) val statusChangedAt: Instant,
  /** App-owned cover (AC-58); a v1 or v2 file arrives without one. */
  val coverUrl: String? = null,
  /** App-owned names per language (AC-58); a v1 or v2 file arrives without one. */
  val titles: BackupTitles = BackupTitles(),
  /** App-owned last edit (AC-58); an older file backfills it from [statusChangedAt]. */
  @Serializable(with = InstantIso8601Serializer::class) val updatedAt: Instant = statusChangedAt,
  /** The ISBN the add flow learned (Rule 14's guard 4); an older file arrives without one. */
  val isbn: String? = null,
)

/** One item's link to one tracker, with the entry that tracker last confirmed (rule 9). */
@Serializable
data class BackupLink(
  val itemId: String,
  val tracker: TrackerId,
  val remoteId: String,
  val offset: Int,
  val missing: Boolean,
  val confirmed: BackupEntry?,
)

/** An entry as a tracker confirmed it, in the tracker's own progress unit. */
@Serializable
data class BackupEntry(
  val remoteId: String,
  val status: Status,
  val progress: Int?,
  @Serializable(with = InstantIso8601Serializer::class) val updatedAt: Instant,
  val title: String?,
  val coverUrl: String?,
  val titles: BackupTitles,
  /** A book's ISBN-10/13, when the tracker's entry carries one (Rule 14's guard 4). */
  val isbn: String? = null,
  /** Episodes, chapters or pages, when the tracker's entry says (Rule 14's guard 4). */
  val total: Int? = null,
  /** AC-95's partial release date; a backup written before it arrived reads as absent. */
  val releaseDate: ReleaseDate? = null,
)

/** AC-26's names per language, copied rather than shared so the document stays its own model. */
@Serializable
data class BackupTitles(
  val original: String? = null,
  val localized: String? = null,
  val romaji: String? = null,
  val english: String? = null,
)

/** Rule 2's outbox: at most one owed write per (item, tracker), with rule 10's bookkeeping. */
@Serializable
data class BackupOwedWrite(
  val itemId: String,
  val tracker: TrackerId,
  val status: Status?,
  val progress: Int?,
  val exact: Boolean,
  val attempts: Int,
  @Serializable(with = InstantIso8601Serializer::class) val dueAt: Instant?,
  val failure: BackupFailure?,
)

/**
 * Rule 10's failure reason, as the document holds it. The retry delay is milliseconds rather than
 * the model's `kotlin.time.Duration`, because a file a later version reads must not depend on a
 * Kotlin type's encoding.
 */
@Serializable
sealed interface BackupFailure {
  @Serializable @SerialName("transient") data object Transient : BackupFailure

  @Serializable @SerialName("unauthorized") data object Unauthorized : BackupFailure

  @Serializable
  @SerialName("rate_limited")
  data class RateLimited(val retryAfterMillis: Long) : BackupFailure

  @Serializable @SerialName("rejected") data class Rejected(val reason: String) : BackupFailure
}

/** AC-22's inbox: a pulled entry that matches no link, and whether the owner already ignored it. */
@Serializable
data class BackupInboxEntry(
  val tracker: TrackerId,
  val remoteId: String,
  val title: String,
  val kind: Kind,
  val status: Status,
  val progress: Int?,
  @Serializable(with = InstantIso8601Serializer::class) val updatedAt: Instant,
  val ignored: Boolean,
  /** The v6 cover (AC-69, AC-75); a v1 or v2 file arrives without one. */
  val coverUrl: String? = null,
  /** The v6 names per language (AC-69, AC-75); a v1 or v2 file arrives without one. */
  val titles: BackupTitles = BackupTitles(),
)

/**
 * Rule 13's row as the document holds it (AC-75). The source is [ActivitySource]'s three cases, and
 * the snapshots are the row's own: they describe the item as it was when the row was written, which
 * is what the Recent log and Stats keep showing after a rename or a removal.
 */
@Serializable
data class BackupActivityEvent(
  @Serializable(with = InstantIso8601Serializer::class) val timestamp: Instant,
  val itemId: String,
  val itemTitles: BackupTitles,
  /** Rule 13's stored-title snapshot; a file written before it arrived reads as `null`. */
  val itemTitle: String? = null,
  val kind: Kind,
  val source: ActivitySource,
  val previousStatus: Status,
  val previousProgress: Int,
  val newStatus: Status,
  val newProgress: Int,
  val delta: Int,
)

/**
 * The document's one encoding for an instant: UTC, ISO 8601 (`2026-12-12T00:00:00Z`), as AC-52
 * states for `createdAt` and for the same reason everywhere else — a file a person may read and a
 * later version may parse should not carry epoch milliseconds. A malformed value refuses the file.
 */
object InstantIso8601Serializer : KSerializer<Instant> {
  override val descriptor: SerialDescriptor =
    PrimitiveSerialDescriptor("com.azusachino.hako.core.backup.Instant", PrimitiveKind.STRING)

  override fun serialize(encoder: Encoder, value: Instant) {
    encoder.encodeString(DateTimeFormatter.ISO_INSTANT.format(value))
  }

  override fun deserialize(decoder: Decoder): Instant {
    val text = decoder.decodeString()
    // The value is not quoted back: a refusal is logged, and a file's contents are not.
    return try {
      Instant.parse(text)
    } catch (e: DateTimeParseException) {
      throw SerializationException("Not an ISO 8601 instant", e)
    }
  }
}
