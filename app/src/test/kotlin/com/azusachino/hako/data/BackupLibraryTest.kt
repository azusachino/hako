package com.azusachino.hako.data

import android.content.Context
import androidx.room3.withWriteTransaction
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.settings.AutoBackup
import com.azusachino.hako.settings.AutoBackupKeep
import com.azusachino.hako.settings.GridSize
import com.azusachino.hako.settings.LibraryTab
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SortOrder
import com.azusachino.hako.settings.SyncInterval
import com.azusachino.hako.settings.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-53 and AC-54 from the library's side: a document carries the whole library — its items with
 * their titles, their links with the entries the trackers confirmed, the owed writes, the inbox and
 * the settings — and a restore writes all of it back, so a document the schema rejects leaves the
 * library the device had exactly as it was.
 */
@RunWith(RobolectricTestRunner::class)
class BackupLibraryTest {
  @get:Rule val folder = TemporaryFolder()

  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var settings: BackupTestSettings

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    settings = BackupTestSettings(folder.newFile("settings.preferences_pb"))
  }

  @After
  fun tearDown() {
    database.close()
    settings.close()
  }

  private fun library(database: HakoDatabase = this.database) = BackupLibrary(database, settings)

  /** AC-53 and AC-54: a document restores every section, and the library captures it back. */
  @Test
  fun restoringADocumentWritesEverySectionAndCapturesTheSameOneBack() = runTest {
    val document = backupDocument(settings = BackupSettings.toDocument(Settings()))

    library().restore(document)

    val captured = library().capture(NOW)
    assertEquals(document.data.items, captured.data.items)
    assertEquals(document.data.links, captured.data.links)
    assertEquals(document.data.outbox, captured.data.outbox)
    assertEquals(document.data.inbox, captured.data.inbox)
    assertEquals(document.data.settings, captured.data.settings)
    assertEquals(NOW, captured.createdAt)
    assertEquals(2, library().itemCount())
  }

  /** AC-53 and AC-54: the same document restored on another device reads back identically. */
  @Test
  fun aCapturedDocumentRestoresIntoAFreshDevice() = runTest {
    library().restore(backupDocument(settings = BackupSettings.toDocument(Settings())))
    settings.update { it.copy(themeMode = ThemeMode.DARK, autoBackupKeep = AutoBackupKeep.TEN) }
    val captured = library().capture(NOW)

    val otherDatabase = newDatabase(context)
    val otherSettings = BackupTestSettings(folder.newFile("other.preferences_pb"))
    try {
      BackupLibrary(otherDatabase, otherSettings).restore(captured)

      val restored = BackupLibrary(otherDatabase, otherSettings).capture(NOW)
      assertEquals(captured.data, restored.data)
      assertEquals(ThemeMode.DARK, otherSettings.settings.first().themeMode)
    } finally {
      otherSettings.close()
      otherDatabase.close()
    }
  }

  /**
   * AC-54: a document the schema rejects — here a link whose item the file does not carry — throws,
   * and the library, its titles and the settings are the ones the device already had.
   */
  @Test
  fun aFailedRestoreLeavesTheLibraryIntact() = runTest {
    seed(database)
    val before = library().capture(NOW)
    val broken =
      backupDocument(links = listOf(backupLinks().first().copy(itemId = "an-item-the-file-lost")))

    val thrown = runCatching { library().restore(broken) }.exceptionOrNull()

    assertNotNull("A link with no item must fail the restore", thrown)
    assertEquals(before.data, library().capture(NOW).data)
    assertEquals(Settings(), settings.settings.first())
  }

  /** AC-53: every preference the store writes travels in the document, and nothing else does. */
  @Test
  fun everyPreferenceTheStoreWritesTravelsInTheDocument() = runTest {
    val everyKeyChanged =
      Settings(
        themePreset = "midori",
        themeMode = ThemeMode.DARK,
        pureBlack = true,
        gridSize = GridSize.LARGE,
        libraryTab = LibraryTab.DROPPED,
        sortOrder = SortOrder.PROGRESS,
        progressBadges = false,
        syncInterval = SyncInterval.OFF,
        wifiOnly = true,
        syncOnOpen = false,
        importOfferAnswered = setOf(TrackerId.BANGUMI, TrackerId.ANILIST),
        autoBackup = AutoBackup.WEEKLY,
        autoBackupKeep = AutoBackupKeep.TEN,
        autoBackupFolder = "content://example.test/backups",
      )
    settings.update { everyKeyChanged }

    val document = library().capture(NOW)

    // The preference names the real store wrote are exactly the ones the document carries.
    assertEquals(settings.storedNames(), document.data.settings.keys)
    assertEquals(everyKeyChanged, BackupSettings.fromDocument(document.data.settings))
  }

  /**
   * AC-53 and AC-54: a key this build's model does not know is dropped on the way into a document
   * and dropped again on the way out, so a file written by a later version cannot put a preference
   * this one does not read into the store.
   */
  @Test
  fun aKeyTheModelDoesNotKnowIsDroppedOnBothSides() = runTest {
    val known = BackupSettings.toDocument(Settings(themeMode = ThemeMode.DARK))
    val fromANewerFile = known + ("legacy.removed" to "a value this build cannot read")

    assertEquals(known, BackupSettings.onlyKnown(fromANewerFile))

    library().restore(backupDocument(settings = fromANewerFile))

    assertFalse("legacy.removed" in settings.storedNames())
    assertEquals(ThemeMode.DARK, settings.settings.first().themeMode)
    assertFalse("legacy.removed" in library().capture(NOW).data.settings)
  }

  /** AC-53: a picked folder travels; an unpicked one is absent rather than written empty. */
  @Test
  fun aPickedFolderTravelsAndAnUnpickedOneIsAbsent() = runTest {
    val withoutFolder = library().capture(NOW).data.settings.keys

    settings.update { it.copy(autoBackupFolder = "content://example.test/backups") }
    val withFolder = library().capture(NOW).data.settings

    assertEquals(1, withFolder.keys.size - withoutFolder.size)
    assertTrue(withFolder.values.contains("content://example.test/backups"))
    assertTrue(withoutFolder.all { it in withFolder.keys })
  }

  /**
   * AC-54: an empty document is a legitimate restore — it empties the library rather than failing.
   */
  @Test
  fun anEmptyDocumentEmptiesTheLibrary() = runTest {
    library().restore(backupDocument(settings = BackupSettings.toDocument(Settings())))

    library()
      .restore(
        backupDocument(
          items = emptyList(),
          links = emptyList(),
          outbox = emptyList(),
          inbox = emptyList(),
        ),
      )

    assertEquals(0, library().itemCount())
    assertEquals(0, library().capture(NOW).data.inbox.size)
  }

  /** The library as a device would already have it, written through the DAO rather than a file. */
  private suspend fun seed(database: HakoDatabase) {
    database.withWriteTransaction {
      val dao = database.hakoDao()
      dao.insertItems(
        listOf(
          ItemEntity(
            id = "seed-anime",
            title = "Seeded Work",
            kind = Kind.ANIME,
            status = Status.CURRENT,
            progress = 4,
            total = 12,
            statusChangedAt = NOW,
          ),
          ItemEntity(
            id = "seed-book",
            title = "Seeded Book",
            kind = Kind.BOOK,
            status = Status.PLANNING,
            progress = 0,
            total = null,
            statusChangedAt = NOW,
          ),
        ),
      )
      dao.insertLinks(
        listOf(
          LinkEntity(
            itemId = "seed-anime",
            tracker = TrackerId.BANGUMI,
            remoteId = "55",
            offset = 0,
            missing = false,
            confirmed = null,
          ),
        ),
      )
    }
  }
}
