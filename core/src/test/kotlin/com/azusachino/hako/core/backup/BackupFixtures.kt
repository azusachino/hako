package com.azusachino.hako.core.backup

import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import java.time.Instant

/** The document's clock, fixed: no test reads the real clock, as in `core/sync/Fixtures.kt`. */
val BACKUP_AT: Instant = Instant.parse("2026-12-12T00:00:00Z")

val CONFIRMED_AT: Instant = Instant.parse("2026-12-11T21:30:00Z")

/**
 * One document holding every section a backup writes, so a round trip and the credential test both
 * cover the whole shape. Every value is a placeholder; nothing here is an account, a token or a
 * real title.
 */
fun fullBackup(): BackupDocument =
  BackupDocument(
    format = BACKUP_FORMAT,
    version = BACKUP_VERSION,
    createdAt = BACKUP_AT,
    data =
      BackupData(
        items =
          listOf(
            BackupItem(
              id = "item-1",
              title = "Placeholder Title",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 3,
              total = 12,
              statusChangedAt = BACKUP_AT,
              coverUrl = "https://example.invalid/item-cover.jpg",
              titles =
                BackupTitles(
                  original = "Placeholder Original",
                  localized = "Placeholder Localized",
                  romaji = null,
                  english = null,
                ),
              updatedAt = BACKUP_AT,
              isbn = "9780000000002",
            ),
          ),
        links =
          listOf(
            BackupLink(
              itemId = "item-1",
              tracker = TrackerId.BANGUMI,
              remoteId = "remote-1",
              offset = 0,
              missing = false,
              confirmed =
                BackupEntry(
                  remoteId = "remote-1",
                  status = Status.CURRENT,
                  progress = 3,
                  updatedAt = CONFIRMED_AT,
                  title = "Placeholder Title",
                  coverUrl = "https://example.invalid/cover.jpg",
                  titles =
                    BackupTitles(
                      original = "Placeholder",
                      localized = "Placeholder Localized",
                      romaji = null,
                      english = null,
                    ),
                  isbn = "9780000000002",
                  total = 12,
                ),
            ),
            BackupLink(
              itemId = "item-1",
              tracker = TrackerId.ANILIST,
              remoteId = "remote-2",
              offset = 1,
              missing = true,
              confirmed = null,
            ),
          ),
        outbox =
          listOf(
            BackupOwedWrite(
              itemId = "item-1",
              tracker = TrackerId.ANILIST,
              status = Status.CURRENT,
              progress = 4,
              exact = true,
              attempts = 2,
              dueAt = CONFIRMED_AT,
              failure = BackupFailure.Rejected("placeholder reason"),
            ),
            BackupOwedWrite(
              itemId = "item-1",
              tracker = TrackerId.BANGUMI,
              status = null,
              progress = null,
              exact = false,
              attempts = 1,
              dueAt = null,
              failure = BackupFailure.RateLimited(retryAfterMillis = 60_000),
            ),
          ),
        inbox =
          listOf(
            BackupInboxEntry(
              tracker = TrackerId.HARDCOVER,
              remoteId = "remote-3",
              title = "Placeholder Book",
              kind = Kind.BOOK,
              status = Status.PLANNING,
              progress = null,
              updatedAt = CONFIRMED_AT,
              ignored = false,
              coverUrl = "https://example.invalid/inbox-cover.jpg",
              titles = BackupTitles(original = "Placeholder Book"),
            ),
          ),
        activityLog =
          listOf(
            BackupActivityEvent(
              timestamp = CONFIRMED_AT,
              itemId = "item-1",
              itemTitles = BackupTitles(original = "Placeholder Original"),
              kind = Kind.ANIME,
              source = ActivitySource.LOCAL,
              previousStatus = Status.CURRENT,
              previousProgress = 2,
              newStatus = Status.CURRENT,
              newProgress = 3,
              delta = 1,
            ),
          ),
        settings =
          mapOf(
            "appearance.preset" to "placeholder-preset",
            "library.gridSize" to "comfortable",
            "sync.intervalHours" to "6",
          ),
      ),
  )

/**
 * A version 1 file's text, written out by hand rather than produced by an encoder, because version
 * 1 has no encoder in this build any more. Its items carry no `title`, which is the one difference
 * [BackupCodec.decode]'s migration repairs; every other section is a filled one, so the migration
 * test can show that nothing else is dropped.
 */
val versionOneFile: String =
  """
  {
    "format": "hako-backup",
    "version": 1,
    "createdAt": "2026-12-12T00:00:00Z",
    "data": {
      "items": [
        {
          "id": "item-1",
          "kind": "ANIME",
          "status": "CURRENT",
          "progress": 3,
          "total": 12,
          "statusChangedAt": "2026-12-12T00:00:00Z"
        }
      ],
      "links": [
        {
          "itemId": "item-1",
          "tracker": "BANGUMI",
          "remoteId": "remote-1",
          "offset": 0,
          "missing": false,
          "confirmed": {
            "remoteId": "remote-1",
            "status": "CURRENT",
            "progress": 3,
            "updatedAt": "2026-12-11T21:30:00Z",
            "title": "Placeholder Title",
            "coverUrl": null,
            "titles": {
              "original": "Placeholder",
              "localized": null,
              "romaji": null,
              "english": null
            }
          }
        }
      ],
      "outbox": [
        {
          "itemId": "item-1",
          "tracker": "BANGUMI",
          "status": "CURRENT",
          "progress": 4,
          "exact": false,
          "attempts": 1,
          "dueAt": null,
          "failure": { "type": "transient" }
        }
      ],
      "inbox": [
        {
          "tracker": "HARDCOVER",
          "remoteId": "remote-3",
          "title": "Placeholder Book",
          "kind": "BOOK",
          "status": "PLANNING",
          "progress": null,
          "updatedAt": "2026-12-11T21:30:00Z",
          "ignored": false
        }
      ],
      "settings": { "appearance.preset": "placeholder-preset" }
    }
  }
  """
    .trimIndent()

/**
 * A version 2 file's text, written out by hand like [versionOneFile]: it has [BackupItem.title] but
 * none of the v3 fields — no `coverUrl`, `titles` or `updatedAt` on the item, no `activityLog`
 * section — which is exactly what the same reader backfills with its defaults (AC-75).
 */
val versionTwoFile: String =
  """
  {
    "format": "hako-backup",
    "version": 2,
    "createdAt": "2026-12-12T00:00:00Z",
    "data": {
      "items": [
        {
          "id": "item-1",
          "title": "Placeholder Title",
          "kind": "ANIME",
          "status": "CURRENT",
          "progress": 3,
          "total": 12,
          "statusChangedAt": "2026-12-12T00:00:00Z"
        }
      ],
      "links": [],
      "outbox": [],
      "inbox": [],
      "settings": { "appearance.preset": "placeholder-preset" }
    }
  }
  """
    .trimIndent()
