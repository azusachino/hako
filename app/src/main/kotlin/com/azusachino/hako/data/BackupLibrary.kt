package com.azusachino.hako.data

import androidx.room3.withWriteTransaction
import com.azusachino.hako.core.backup.BackupActivityEvent
import com.azusachino.hako.core.backup.BackupData
import com.azusachino.hako.core.backup.BackupDocument
import com.azusachino.hako.core.backup.BackupEntry
import com.azusachino.hako.core.backup.BackupFailure
import com.azusachino.hako.core.backup.BackupInboxEntry
import com.azusachino.hako.core.backup.BackupItem
import com.azusachino.hako.core.backup.BackupLink
import com.azusachino.hako.core.backup.BackupOwedWrite
import com.azusachino.hako.core.backup.BackupTitles
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.settings.SettingsStore
import dev.zacsweers.metro.Inject
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.first

/**
 * AC-53 and AC-54: the library's half of a backup file — everything a [BackupDocument] carries in
 * its `data`, read from Room on the way out and written back on the way in.
 *
 * The two directions are deliberately asymmetric:
 *
 * - [capture] reads the five sections AC-52 names. `sign_in_state` is not one of them and is not
 *   read: rule 10's flag is a tracker's answer about a token the file never holds, and a restored
 *   device signs in again.
 * - [restore] replaces the local library inside **one** Room write transaction, so a failure — a
 *   link whose item the file lost, a row the schema refuses — rolls the whole thing back and the
 *   library the device had is still there. Nothing partial is ever visible to a reader.
 *
 * The settings are the one part outside that transaction, because they live in DataStore rather
 * than Room (`docs/decisions/0004-settings-appearance-and-backup.md`), so they are written after
 * the library has committed: the library is the part a half-written restore would corrupt, and it
 * is the part the transaction covers.
 */
@Inject
class BackupLibrary(
  private val database: HakoDatabase,
  private val settings: SettingsStore,
) {
  /** AC-53 and AC-54: the count the Backup screen shows and the confirm dialog states. */
  suspend fun itemCount(): Int = database.hakoDao().items().size

  /**
   * AC-53: the document one *Create backup* writes. [now] is the file's `createdAt` and is the same
   * instant the caller names the file after, so a file's name and its document agree.
   */
  suspend fun capture(now: Instant = Instant.now()): BackupDocument {
    val dao = database.hakoDao()
    return BackupDocument(
      createdAt = now,
      data =
        BackupData(
          items =
            dao.items().map { item ->
              BackupItem(
                id = item.id,
                title = item.title,
                kind = item.kind,
                status = item.status,
                progress = item.progress,
                total = item.total,
                statusChangedAt = item.statusChangedAt,
                // AC-75: the v6 app-owned fields travel with the rest of the item.
                coverUrl = item.coverUrl,
                titles =
                  BackupTitles(
                    original = item.titles?.original,
                    localized = item.titles?.localized,
                    romaji = item.titles?.romaji,
                    english = item.titles?.english,
                  ),
                updatedAt = item.updatedAt,
                isbn = item.isbn,
              )
            },
          links =
            dao.links().map { link ->
              BackupLink(
                itemId = link.itemId,
                tracker = link.tracker,
                remoteId = link.remoteId,
                offset = link.offset,
                missing = link.missing,
                confirmed = link.confirmed?.toDocument(),
              )
            },
          outbox =
            dao.owedWrites().map { owed ->
              BackupOwedWrite(
                itemId = owed.itemId,
                tracker = owed.tracker,
                status = owed.status,
                progress = owed.progress,
                exact = owed.exact,
                attempts = owed.attempts,
                dueAt = owed.dueAt,
                failure = owed.failure?.toDocument(),
              )
            },
          // AC-22: the whole inbox, ignored entries included, so a restored device does not offer
          // an entry its owner already answered.
          inbox =
            dao.inbox().map { entry ->
              BackupInboxEntry(
                tracker = entry.tracker,
                remoteId = entry.remoteId,
                title = entry.title,
                kind = entry.kind,
                status = entry.status,
                progress = entry.progress,
                updatedAt = entry.updatedAt,
                ignored = entry.ignored,
                // AC-75: the v6 cover and names travel so triage shows them on a restored device.
                coverUrl = entry.coverUrl,
                titles =
                  BackupTitles(
                    original = entry.titles?.original,
                    localized = entry.titles?.localized,
                    romaji = entry.titles?.romaji,
                    english = entry.titles?.english,
                  ),
              )
            },
          // AC-75: Rule 13's rows are part of the library a backup carries.
          activityLog = dao.activityLog().map { it.toDocument() },
          settings = BackupSettings.toDocument(settings.settings.first()),
        ),
    )
  }

  /**
   * AC-54: the library becomes the file's, in one transaction. A caller has already decided the
   * file is readable ([com.azusachino.hako.core.backup.BackupCodec.decode]), so this is the only
   * step that writes; it throws rather than half-writing, and the caller keeps its old library.
   */
  suspend fun restore(document: BackupDocument) {
    val data = document.data
    database.withWriteTransaction {
      val dao = database.hakoDao()
      // The file replaces the library, so every table it carries is emptied first. Items go before
      // links and owed writes on the way in because both are foreign keys into `items`.
      dao.clearOwedWrites()
      dao.clearLinks()
      dao.clearItems()
      dao.clearInbox()
      dao.clearActivityLog()
      dao.insertItems(
        data.items.map { item ->
          ItemEntity(
            id = item.id,
            title = item.title,
            kind = item.kind,
            status = item.status,
            progress = item.progress,
            total = item.total,
            statusChangedAt = item.statusChangedAt,
            coverUrl = item.coverUrl,
            titles =
              Titles(
                original = item.titles.original,
                localized = item.titles.localized,
                romaji = item.titles.romaji,
                english = item.titles.english,
              ),
            updatedAt = item.updatedAt,
            isbn = item.isbn,
          )
        },
      )
      dao.insertLinks(
        data.links.map { link ->
          LinkEntity(
            itemId = link.itemId,
            tracker = link.tracker,
            remoteId = link.remoteId,
            offset = link.offset,
            missing = link.missing,
            confirmed = link.confirmed?.toModel(),
          )
        },
      )
      dao.insertOwedWrites(
        data.outbox.map { owed ->
          OwedWriteEntity(
            itemId = owed.itemId,
            tracker = owed.tracker,
            status = owed.status,
            progress = owed.progress,
            exact = owed.exact,
            attempts = owed.attempts,
            dueAt = owed.dueAt,
            failure = owed.failure?.toModel(),
          )
        },
      )
      dao.insertInbox(
        data.inbox.map { entry ->
          InboxEntity(
            tracker = entry.tracker,
            remoteId = entry.remoteId,
            title = entry.title,
            kind = entry.kind,
            status = entry.status,
            progress = entry.progress,
            updatedAt = entry.updatedAt,
            ignored = entry.ignored,
            coverUrl = entry.coverUrl,
            titles =
              Titles(
                original = entry.titles.original,
                localized = entry.titles.localized,
                romaji = entry.titles.romaji,
                english = entry.titles.english,
              ),
          )
        },
      )
      // AC-75: Rule 13's rows restore whole; a v1 or v2 file arrives with the section empty.
      dao.insertActivityLog(data.activityLog.map { it.toEntity() })
    }
    // AC-53 and AC-54: the settings the file carries, through the store's own mapping, so only the
    // keys this build knows reach it (BackupSettings.fromDocument drops the rest).
    settings.update { BackupSettings.fromDocument(data.settings) }
  }
}

/** One confirmed entry as the document holds it. */
private fun RemoteEntry.toDocument(): BackupEntry =
  BackupEntry(
    remoteId = remoteId,
    status = status,
    progress = progress,
    updatedAt = updatedAt,
    title = title,
    coverUrl = coverUrl,
    titles =
      BackupTitles(
        original = titles.original,
        localized = titles.localized,
        romaji = titles.romaji,
        english = titles.english,
      ),
    isbn = isbn,
    total = total,
  )

/** ... and back, as the engine and the Library read it. */
private fun BackupEntry.toModel(): RemoteEntry =
  RemoteEntry(
    remoteId = remoteId,
    status = status,
    progress = progress,
    updatedAt = updatedAt,
    title = title,
    coverUrl = coverUrl,
    titles =
      Titles(
        original = titles.original,
        localized = titles.localized,
        romaji = titles.romaji,
        english = titles.english,
      ),
    isbn = isbn,
    total = total,
  )

/** Rule 10's failure as the document holds it: the retry delay in milliseconds, not a duration. */
private fun TrackerFailure.toDocument(): BackupFailure =
  when (this) {
    // The document format has no case for it, and a restored write is retried the same way.
    TrackerFailure.Transient,
    is TrackerFailure.BadAnswer -> BackupFailure.Transient
    TrackerFailure.Unauthorized -> BackupFailure.Unauthorized
    is TrackerFailure.RateLimited -> BackupFailure.RateLimited(retryAfter.inWholeMilliseconds)
    is TrackerFailure.Rejected -> BackupFailure.Rejected(reason)
  }

private fun BackupFailure.toModel(): TrackerFailure =
  when (this) {
    BackupFailure.Transient -> TrackerFailure.Transient
    BackupFailure.Unauthorized -> TrackerFailure.Unauthorized
    is BackupFailure.RateLimited -> TrackerFailure.RateLimited(retryAfterMillis.milliseconds)
    is BackupFailure.Rejected -> TrackerFailure.Rejected(reason)
  }

/** Rule 13's row as the document holds it: the same snapshots, nothing recomputed. */
private fun ActivityEventEntity.toDocument(): BackupActivityEvent =
  BackupActivityEvent(
    timestamp = timestamp,
    itemId = itemId,
    itemTitles =
      BackupTitles(
        original = itemTitles.original,
        localized = itemTitles.localized,
        romaji = itemTitles.romaji,
        english = itemTitles.english,
      ),
    itemTitle = itemTitle,
    kind = kind,
    source = source,
    previousStatus = previousStatus,
    previousProgress = previousProgress,
    newStatus = newStatus,
    newProgress = newProgress,
    delta = delta,
  )

/** ... and back, as Rule 13's append-only table holds it. */
private fun BackupActivityEvent.toEntity(): ActivityEventEntity =
  ActivityEventEntity(
    timestamp = timestamp,
    itemId = itemId,
    itemTitles =
      Titles(
        original = itemTitles.original,
        localized = itemTitles.localized,
        romaji = itemTitles.romaji,
        english = itemTitles.english,
      ),
    itemTitle = itemTitle,
    kind = kind,
    source = source,
    previousStatus = previousStatus,
    previousProgress = previousProgress,
    newStatus = newStatus,
    newProgress = newProgress,
    delta = delta,
  )
