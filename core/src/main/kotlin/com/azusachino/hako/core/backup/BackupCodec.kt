package com.azusachino.hako.core.backup

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * AC-52's version rule, as one place to read a file and one place to write it.
 *
 * - A file whose `format` is not [BACKUP_FORMAT] is refused as [BackupRead.Refused.NotHako].
 * - A file whose `version` is newer than [BACKUP_VERSION] is refused as
 *   [BackupRead.Refused.NewerVersion] *before* its `data` is read, so a newer file's unknown shape
 *   can never be half-understood: the version is the rule, and the library is left untouched.
 * - An older file is migrated forward on read ([migrateV1]), and what comes back is always at
 *   [BACKUP_VERSION], so re-encoding it writes the current format.
 * - Anything else — text that is not JSON, a version below the first one, a missing field — is
 *   refused as [BackupRead.Refused.Malformed] rather than thrown, because a restore is a user
 *   action on a file the app did not necessarily write.
 *
 * Nothing here touches Android, so the whole rule is a JVM test.
 */
object BackupCodec {
  /**
   * [encodeDefaults] writes `format`, `version` and the five `data` keys even when a default would
   * let them be omitted: a file a later version reads must state its version. [prettyPrint] keeps
   * the file readable and diffable. Unknown keys are an error: the version rule is what protects a
   * document's shape, so a stray field means the file was edited or is not this version.
   */
  private val json: Json = Json {
    prettyPrint = true
    encodeDefaults = true
  }

  /**
   * The envelope is the one lenient read: a newer file may carry a top-level field this build has
   * never seen, and its `version` — not its unknown shape — is what has to refuse it. Everything
   * this build claims to read goes back through [json] above.
   */
  private val envelopeJson: Json = Json { ignoreUnknownKeys = true }

  /**
   * The document as the file's text. [BackupData.settings] is sorted by preference name first, so
   * two backups of the same state are the same bytes and a folder of them diffs by what changed.
   */
  fun encode(document: BackupDocument): String =
    json.encodeToString(
      document.copy(data = document.data.copy(settings = document.data.settings.toSortedMap())),
    )

  /** Rule 15's record as the database keeps it, in the document's own encoding. */
  fun encodeMerge(merge: BackupMerge): String = json.encodeToString(merge)

  fun decodeMerge(text: String): BackupMerge = json.decodeFromString(text)

  /** Reads one file's text (AC-52, AC-54's refusal and migration). */
  fun decode(text: String): BackupRead {
    val envelope =
      try {
        envelopeJson.decodeFromString<Envelope>(text)
      } catch (e: SerializationException) {
        return BackupRead.Refused.Malformed(e.message ?: "Not a JSON document")
      }
    if (envelope.format != BACKUP_FORMAT) return BackupRead.Refused.NotHako
    if (envelope.version > BACKUP_VERSION) {
      return BackupRead.Refused.NewerVersion(envelope.version, BACKUP_VERSION)
    }
    if (envelope.version < FIRST_VERSION) {
      return BackupRead.Refused.Malformed(
        "Version ${envelope.version} is not a hako backup version",
      )
    }
    val data =
      try {
        when (envelope.version) {
          FIRST_VERSION -> migrateV1(json.decodeFromJsonElement<BackupDataV1>(envelope.data))
          // Versions 2 and 3 are the current shape minus what came later, so the same reader reads
          // them: the missing fields arrive at their defaults (AC-75, rule 15).
          in FIRST_VERSION + 1..BACKUP_VERSION ->
            json.decodeFromJsonElement<BackupData>(envelope.data)
          else -> return BackupRead.Refused.Malformed("No reader for version ${envelope.version}")
        }
      } catch (e: SerializationException) {
        return BackupRead.Refused.Malformed(e.message ?: "The document's data could not be read")
      }
    return BackupRead.Accepted(
      BackupDocument(
        format = BACKUP_FORMAT,
        version = BACKUP_VERSION,
        createdAt = envelope.createdAt,
        data = data,
      ),
    )
  }

  /**
   * Version 1 to the current version: it adds [BackupItem.title] and the v6 fields (AC-75), so
   * every item arrives without a title, with no cover or titles, and with `updatedAt` backfilled
   * from `statusChangedAt` — the same backfill `MIGRATION_5_6` does in Room. Nothing else moves,
   * and no item, link, owed write, inbox entry or preference is dropped; the activity section stays
   * empty, because a version 1 file predates it (rule 13).
   */
  private fun migrateV1(data: BackupDataV1): BackupData =
    BackupData(
      items =
        data.items.map { item ->
          BackupItem(
            id = item.id,
            title = null,
            kind = item.kind,
            status = item.status,
            progress = item.progress,
            total = item.total,
            statusChangedAt = item.statusChangedAt,
            coverUrl = null,
            titles = BackupTitles(),
            updatedAt = item.statusChangedAt,
          )
        },
      links = data.links,
      outbox = data.outbox,
      inbox = data.inbox,
      activityLog = emptyList(),
      settings = data.settings,
    )

  /** The oldest version this build reads; AC-52's older side starts here. */
  private const val FIRST_VERSION = 1

  /**
   * The four top-level fields AC-52 names, with `data` left unread until the version decides how to
   * read it. [format] and [version] are `val`s with no default so a document missing either is
   * malformed rather than silently at the current version.
   */
  @Serializable
  private data class Envelope(
    val format: String,
    val version: Int,
    @Serializable(with = InstantIso8601Serializer::class) val createdAt: Instant,
    val data: JsonElement,
  )

  /**
   * Version 1's `data`: the same five sections, with items that carry no title. Kept separate from
   * [BackupData] on purpose — [BackupItem.title] has no default, so a version 1 file cannot be read
   * as the current shape and the migration above is what makes it readable.
   */
  @Serializable
  private data class BackupDataV1(
    val items: List<BackupItemV1>,
    val links: List<BackupLink>,
    val outbox: List<BackupOwedWrite>,
    val inbox: List<BackupInboxEntry>,
    val settings: Map<String, String>,
  )

  @Serializable
  private data class BackupItemV1(
    val id: String,
    val kind: Kind,
    val status: Status,
    val progress: Int,
    val total: Int?,
    @Serializable(with = InstantIso8601Serializer::class) val statusChangedAt: Instant,
  )
}

/** AC-52's answer: the document, or why the file was refused. */
sealed interface BackupRead {
  data class Accepted(val document: BackupDocument) : BackupRead

  /**
   * Why a file cannot be restored. A caller turns the case into its own message; the case, not a
   * string, is what a test asserts, and nothing in [BackupRead] writes to the library.
   */
  sealed interface Refused : BackupRead {
    /** The file is not a hako backup at all. */
    data object NotHako : Refused

    /** AC-52: [fileVersion] is newer than [supportedVersion], so the file is left unread. */
    data class NewerVersion(val fileVersion: Int, val supportedVersion: Int) : Refused

    /** Not JSON, a missing field, an impossible version or a malformed value. */
    data class Malformed(val detail: String) : Refused
  }
}
