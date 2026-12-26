package com.azusachino.hako.core.backup

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-52: the document's shape, its round trip and its version rule. */
class BackupCodecTest {
  @Test
  fun aFullDocumentSurvivesARoundTrip() {
    val written = fullBackup()

    val read = BackupCodec.decode(BackupCodec.encode(written))

    assertTrue(read.toString(), read is BackupRead.Accepted)
    assertEquals(written, (read as BackupRead.Accepted).document)
  }

  @Test
  fun theTopLevelFieldsAreTheFourAc52Names() {
    val root = Json.parseToJsonElement(BackupCodec.encode(fullBackup())).jsonObject

    assertEquals(setOf("format", "version", "createdAt", "data"), root.keys)
    assertEquals("hako-backup", root.getValue("format").jsonPrimitive.content)
    assertEquals(BACKUP_VERSION, root.getValue("version").jsonPrimitive.int)
    assertEquals(BACKUP_AT, Instant.parse(root.getValue("createdAt").jsonPrimitive.content))
    assertEquals(
      setOf(
        "items",
        "links",
        "outbox",
        "inbox",
        "activityLog",
        "settings",
        "merges",
        "different",
      ),
      root.getValue("data").jsonObject.keys,
    )
  }

  @Test
  fun createdAtIsWrittenInUtcIso8601() {
    val createdAt =
      Json.parseToJsonElement(BackupCodec.encode(fullBackup()))
        .jsonObject
        .getValue("createdAt")
        .jsonPrimitive
        .content

    assertTrue(createdAt, createdAt.endsWith("Z"))
    assertEquals(BACKUP_AT, Instant.parse(createdAt))
  }

  @Test
  fun aNewerVersionIsRefusedBeforeItsDataIsRead() {
    // The data is an empty object, which no version reads: the refusal must come from the version,
    // not from failing to parse a newer file's shape.
    val newer =
      """
      {
        "format": "hako-backup",
        "version": ${BACKUP_VERSION + 1},
        "createdAt": "2026-12-12T00:00:00Z",
        "data": {}
      }
      """
        .trimIndent()

    val read = BackupCodec.decode(newer)

    assertEquals(
      BackupRead.Refused.NewerVersion(BACKUP_VERSION + 1, BACKUP_VERSION),
      read,
    )
  }

  @Test
  fun aNewerVersionOfAValidDocumentsDataIsAlsoRefused() {
    val text =
      BackupCodec.encode(fullBackup())
        .replace("\"version\": $BACKUP_VERSION", "\"version\": ${BACKUP_VERSION + 5}")

    assertEquals(
      BackupRead.Refused.NewerVersion(BACKUP_VERSION + 5, BACKUP_VERSION),
      BackupCodec.decode(text),
    )
  }

  @Test
  fun aNewerVersionStillCarryingAFieldThisBuildNeverSawIsRefusedAsNewer() {
    val newer =
      """
      {
        "format": "hako-backup",
        "version": ${BACKUP_VERSION + 1},
        "createdAt": "2026-12-12T00:00:00Z",
        "aFieldFromALaterVersion": true,
        "data": {}
      }
      """
        .trimIndent()

    assertEquals(
      BackupRead.Refused.NewerVersion(BACKUP_VERSION + 1, BACKUP_VERSION),
      BackupCodec.decode(newer),
    )
  }

  @Test
  fun aFieldThisBuildNeverSawAtTheCurrentVersionIsMalformed() {
    val stray =
      BackupCodec.encode(fullBackup())
        .replace("\"data\": {", "\"data\": {\n    \"aStrayField\": true,")

    assertTrue(BackupCodec.decode(stray) is BackupRead.Refused.Malformed)
  }

  @Test
  fun anOlderVersionIsMigratedForwardAndReEncodesAsTheCurrentOne() {
    val read = BackupCodec.decode(versionOneFile)

    assertTrue(read.toString(), read is BackupRead.Accepted)
    val document = (read as BackupRead.Accepted).document
    assertEquals(BACKUP_VERSION, document.version)
    assertEquals(BACKUP_AT, document.createdAt)
    assertEquals(listOf("item-1"), document.data.items.map { it.id })
    assertEquals(null, document.data.items.single().title)
    assertEquals(BACKUP_AT, document.data.items.single().statusChangedAt)
    // The v6 fields (AC-75): no cover or titles, and updatedAt backfilled from statusChangedAt.
    assertEquals(null, document.data.items.single().coverUrl)
    assertEquals(BackupTitles(), document.data.items.single().titles)
    assertEquals(BACKUP_AT, document.data.items.single().updatedAt)
    assertEquals(null, document.data.items.single().isbn)
    assertTrue(document.data.activityLog.isEmpty())

    val reEncoded = Json.parseToJsonElement(BackupCodec.encode(document)).jsonObject
    assertEquals(BACKUP_VERSION, reEncoded.getValue("version").jsonPrimitive.int)
    assertTrue(
      BackupCodec.encode(document),
      BackupCodec.encode(document).contains("\"title\": null"),
    )
  }

  @Test
  fun aVersionTwoFileMigratesForwardWithAnEmptyActivityLog() {
    val read = BackupCodec.decode(versionTwoFile)

    assertTrue(read.toString(), read is BackupRead.Accepted)
    val document = (read as BackupRead.Accepted).document
    assertEquals(BACKUP_VERSION, document.version)
    // The title v2 knew arrives; the v6 fields and the activity section backfill empty.
    assertEquals("Placeholder Title", document.data.items.single().title)
    assertEquals(null, document.data.items.single().coverUrl)
    assertEquals(BackupTitles(), document.data.items.single().titles)
    assertEquals(null, document.data.items.single().isbn)
    assertEquals(
      document.data.items.single().statusChangedAt,
      document.data.items.single().updatedAt,
    )
    assertTrue(document.data.activityLog.isEmpty())
  }

  @Test
  fun migratingAnOlderVersionDropsNoSection() {
    val document = (BackupCodec.decode(versionOneFile) as BackupRead.Accepted).document

    // Every section a version 1 file filled arrives at the current version unchanged.
    assertEquals(1, document.data.links.size)
    assertEquals("remote-1", document.data.links.single().remoteId)
    assertEquals(Status.CURRENT, document.data.links.single().confirmed?.status)
    assertEquals(null, document.data.links.single().confirmed?.isbn)
    assertEquals(null, document.data.links.single().confirmed?.total)
    assertEquals(1, document.data.outbox.size)
    assertEquals(BackupFailure.Transient, document.data.outbox.single().failure)
    assertEquals(1, document.data.inbox.size)
    assertEquals(Kind.BOOK, document.data.inbox.single().kind)
    assertEquals(mapOf("appearance.preset" to "placeholder-preset"), document.data.settings)
  }

  @Test
  fun aFileThatIsNotHakosIsRefused() {
    val foreign =
      """
      {"format": "other-backup", "version": 1, "createdAt": "2026-12-12T00:00:00Z", "data": {}}
      """
        .trimIndent()

    assertEquals(BackupRead.Refused.NotHako, BackupCodec.decode(foreign))
  }

  @Test
  fun textThatIsNotADocumentIsRefusedRatherThanThrown() {
    assertTrue(BackupCodec.decode("not a backup") is BackupRead.Refused.Malformed)
  }

  @Test
  fun aVersionBelowTheFirstOneIsRefused() {
    val zero =
      """
      {"format": "hako-backup", "version": 0, "createdAt": "2026-12-12T00:00:00Z", "data": {}}
      """
        .trimIndent()

    assertTrue(BackupCodec.decode(zero) is BackupRead.Refused.Malformed)
  }

  @Test
  fun aMissingVersionIsRefused() {
    val unversioned =
      """
      {"format": "hako-backup", "createdAt": "2026-12-12T00:00:00Z", "data": {}}
      """
        .trimIndent()

    assertTrue(BackupCodec.decode(unversioned) is BackupRead.Refused.Malformed)
  }

  @Test
  fun anInstantThatIsNotIso8601RefusesTheFile() {
    val malformed =
      """
      {"format": "hako-backup", "version": 2, "createdAt": "12/12/2026", "data": {}}
      """
        .trimIndent()

    assertTrue(BackupCodec.decode(malformed) is BackupRead.Refused.Malformed)
  }

  @Test
  fun anInstantWithMillisecondsRoundTripsExactly() {
    val precise = CONFIRMED_AT.plusMillis(123)
    val document =
      fullBackup().let { backup ->
        backup.copy(
          data =
            backup.data.copy(
              outbox = backup.data.outbox.map { it.copy(dueAt = precise) },
            ),
        )
      }

    val read = BackupCodec.decode(BackupCodec.encode(document)) as BackupRead.Accepted

    assertEquals(precise, read.document.data.outbox.first().dueAt)
    assertTrue(BackupCodec.encode(document), BackupCodec.encode(document).contains(".123Z"))
  }

  @Test
  fun settingsAreWrittenInPreferenceNameOrder() {
    val text = BackupCodec.encode(fullBackup())

    val appearance = text.indexOf("\"appearance.preset\"")
    val library = text.indexOf("\"library.gridSize\"")
    val sync = text.indexOf("\"sync.intervalHours\"")
    assertTrue(text, appearance in 0 until library && library < sync)
  }

  @Test
  fun anOwedWritesFailureKeepsItsCaseAndItsDetail() {
    val document =
      (BackupCodec.decode(BackupCodec.encode(fullBackup())) as BackupRead.Accepted).document

    assertEquals(
      listOf(BackupFailure.Rejected("placeholder reason"), BackupFailure.RateLimited(60_000)),
      document.data.outbox.map { it.failure },
    )
  }
}
