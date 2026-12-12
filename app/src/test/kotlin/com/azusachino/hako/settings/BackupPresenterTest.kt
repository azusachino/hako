package com.azusachino.hako.settings

import android.content.Context
import android.content.Intent
import com.azusachino.hako.core.backup.BackupCodec
import com.azusachino.hako.core.backup.BackupRead
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.BackupLibrary
import com.azusachino.hako.data.BackupSettings
import com.azusachino.hako.data.BackupTestSettings
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.backupDocument
import com.azusachino.hako.data.backupItems
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.settings.backup.BACKUP_MIME_TYPE
import com.azusachino.hako.settings.backup.BackupPresenter
import com.azusachino.hako.settings.backup.BackupScreen
import com.azusachino.hako.settings.backup.itemCountText
import com.azusachino.hako.settings.backup.refusalMessage
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.io.File
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-53 and AC-54 from the screen's side: the create row asks the system to create a JSON document
 * with a dated name and writes a file that carries no credential, the snackbar names how many items
 * went in, the restore row asks for a file and names the count and the backup's date before
 * anything is replaced, and a newer file is refused with its message while the library stays as it
 * was.
 */
@RunWith(RobolectricTestRunner::class)
class BackupPresenterTest {
  @get:Rule val folder = TemporaryFolder()

  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var settings: BackupTestSettings
  private lateinit var tokens: TokenStore

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    settings = BackupTestSettings(folder.newFile("settings.preferences_pb"))
    tokens = TokenStore(File(context.filesDir, "tokens-${UUID.randomUUID()}"))
  }

  @After
  fun tearDown() {
    database.close()
    settings.close()
  }

  private fun library() = BackupLibrary(database, settings)

  private fun presenter() = BackupPresenter(FakeNavigator(BackupScreen), library())

  /** A library with the fixture's two items, its link, its owed write and its inbox entry. */
  private suspend fun seeded() {
    library().restore(backupDocument(settings = BackupSettings.toDocument(Settings())))
  }

  /** AC-53: the create picker receives a JSON document type and the dated name it suggests. */
  @Test
  fun theCreateIntentCarriesTheDocumentTypeAndTheFileName() = runTest {
    seeded()

    presenter().test {
      await { it.itemCount == 2 }.eventSink(BackupScreen.Event.CreateBackup)

      val request = await { it.request != null }.request as BackupScreen.BackupRequest.Create

      assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.action)
      assertEquals(BACKUP_MIME_TYPE, request.intent.type)
      assertEquals("application/json", request.intent.type)
      val name = request.intent.getStringExtra(Intent.EXTRA_TITLE).orEmpty()
      assertTrue(
        "The suggested name was `$name`, which is not hako-backup-<date>.json",
        Regex("hako-backup-\\d{4}-\\d{2}-\\d{2}\\.json").matches(name),
      )
      // AC-53: and the text handed to that file is the library, not an empty shell.
      val document = (BackupCodec.decode(request.document) as BackupRead.Accepted).document
      assertEquals(2, document.data.items.size)
      assertEquals(1, document.data.links.size)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-53: the document a create writes carries no token, client secret or account name. */
  @Test
  fun theWrittenDocumentCarriesNoCredential() = runTest {
    tokens.save(TrackerId.BANGUMI, "placeholder-access-token-value")
    seeded()

    presenter().test {
      await { it.itemCount == 2 }.eventSink(BackupScreen.Event.CreateBackup)

      val document =
        (await { it.request != null }.request as BackupScreen.BackupRequest.Create).document

      forbiddenWords.forEach { word ->
        assertFalse("The document contains `$word`", document.lowercase().contains(word))
      }
      assertFalse(document.contains("placeholder-access-token-value"))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-53: after the file is written the snackbar says how many items went into it. */
  @Test
  fun theSnackbarNamesTheItemCount() = runTest {
    seeded()

    presenter().test {
      await { it.itemCount == 2 }.eventSink(BackupScreen.Event.CreateBackup)
      await { it.request != null }.eventSink(BackupScreen.Event.CreateFinished(written = true))

      assertEquals("Backed up ${itemCountText(2)}.", await { it.notice != null }.notice)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-54: the restore picker asks for the same JSON document type the create row writes. */
  @Test
  fun theRestoreIntentCarriesTheDocumentType() = runTest {
    seeded()

    presenter().test {
      await { it.itemCount == 2 }.eventSink(BackupScreen.Event.RestoreBackup)

      val intent = (await { it.request != null }.request as BackupScreen.BackupRequest.Open).intent

      assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
      assertEquals("application/json", intent.type)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-53: a file the picker never delivered is told, rather than leaving the row silent. */
  @Test
  fun aFailedWriteIsTold() = runTest {
    seeded()

    presenter().test {
      await { it.itemCount == 2 }.eventSink(BackupScreen.Event.CreateBackup)
      await { it.request != null }.eventSink(BackupScreen.Event.CreateFinished(written = false))

      assertEquals(
        "The backup could not be written. Nothing changed.",
        await { it.notice != null }.notice,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-54: the confirm dialog names the file's item count and the backup's own date. */
  @Test
  fun theConfirmDialogNamesTheItemCountAndTheBackupDate() = runTest {
    seeded()
    val file = BackupCodec.encode(library().capture(NOW))

    presenter().test {
      await { it.itemCount == 2 }.eventSink(BackupScreen.Event.RestoreBackup)
      await { it.request != null }.eventSink(BackupScreen.Event.Picked(file))

      val confirmation = await { it.confirmation != null }.confirmation!!

      assertEquals(2, confirmation.itemCount)
      assertEquals(NOW, confirmation.backupDate)
      cancelAndIgnoreRemainingEvents()
    }
    // AC-54: nothing has been replaced yet — the dialog is a question, not the restore.
    assertEquals(2, library().itemCount())
  }

  /** AC-54: declining the dialog leaves the library as it was. */
  @Test
  fun decliningTheDialogChangesNothing() = runTest {
    seeded()
    val file = BackupCodec.encode(library().capture(NOW))
    val before = library().capture(NOW)

    presenter().test {
      await { it.itemCount == 2 }.eventSink(BackupScreen.Event.RestoreBackup)
      await { it.request != null }.eventSink(BackupScreen.Event.Picked(file))
      await { it.confirmation != null }.eventSink(BackupScreen.Event.CancelRestore)

      assertNull(await { it.confirmation == null }.confirmation)
      cancelAndIgnoreRemainingEvents()
    }

    assertEquals(before.data, library().capture(NOW).data)
  }

  /**
   * AC-52 and AC-54: a file whose version is newer than this build's is refused with its message,
   * no dialog opens, and the library the device had is untouched.
   */
  @Test
  fun aNewerFileIsRefusedAndLeavesTheLibraryUnchanged() = runTest {
    seeded()
    val before = library().capture(NOW)
    val newer =
      BackupCodec.encode(library().capture(NOW)).replaceFirst("\"version\": 2", "\"version\": 3")
    val refusal = BackupRead.Refused.NewerVersion(fileVersion = 3, supportedVersion = 2)

    presenter().test {
      await { it.itemCount == 2 }.eventSink(BackupScreen.Event.RestoreBackup)
      await { it.request != null }.eventSink(BackupScreen.Event.Picked(newer))

      val refused = await { it.notice != null }

      assertEquals(refusalMessage(refusal), refused.notice)
      assertNull(refused.confirmation)
      cancelAndIgnoreRemainingEvents()
    }

    assertEquals(before.data, library().capture(NOW).data)
  }

  /** AC-54: confirming replaces the library with the file's items. */
  @Test
  fun confirmingReplacesTheLibraryWithTheFiles() = runTest {
    seeded()
    val replacement =
      backupDocument(
        settings = BackupSettings.toDocument(Settings()),
        items =
          backupItems().mapIndexed { index, item ->
            item.copy(
              id = "restored-$index",
              title = "Restored Work",
              kind = Kind.MANGA,
              status = Status.PAUSED,
            )
          },
        links = emptyList(),
        outbox = emptyList(),
        inbox = emptyList(),
      )
    val file = BackupCodec.encode(replacement)

    presenter().test {
      await { it.itemCount == 2 }.eventSink(BackupScreen.Event.RestoreBackup)
      await { it.request != null }.eventSink(BackupScreen.Event.Picked(file))
      await { it.confirmation != null }.eventSink(BackupScreen.Event.ConfirmRestore)

      assertEquals("Restored ${itemCountText(2)}.", await { it.notice != null }.notice)
      cancelAndIgnoreRemainingEvents()
    }

    assertEquals(2, library().itemCount())
    assertTrue(library().capture(NOW).data.items.all { it.title == "Restored Work" })
  }

  /** AC-54: a file that is not a backup is refused rather than emptying the library. */
  @Test
  fun aFileOfAnotherShapeIsRefused() = runTest {
    seeded()
    val notABackup =
      BackupCodec.encode(library().capture(NOW)).replaceFirst("\"hako-backup\"", "\"elsewhere\"")

    presenter().test {
      await { it.itemCount == 2 }.eventSink(BackupScreen.Event.RestoreBackup)
      await { it.request != null }.eventSink(BackupScreen.Event.Picked(notABackup))

      assertEquals(
        refusalMessage(BackupRead.Refused.NotHako),
        await { it.notice != null }.notice,
      )
      cancelAndIgnoreRemainingEvents()
    }

    assertEquals(2, library().itemCount())
  }

  /** AC-54: a dismissed picker and an unreadable file both leave the library alone. */
  @Test
  fun aDismissedPickerAndAnUnreadableFileChangeNothing() = runTest {
    seeded()
    val before = library().capture(NOW)

    presenter().test {
      val idle = await { it.itemCount == 2 }
      idle.eventSink(BackupScreen.Event.RestoreBackup)
      await { it.request != null }.eventSink(BackupScreen.Event.PickerDismissed)
      assertNull(await { it.request == null }.notice)

      // Dismissing changed nothing, so the screen is still the one the first picker opened from.
      idle.eventSink(BackupScreen.Event.RestoreBackup)
      await { it.request != null }.eventSink(BackupScreen.Event.Picked(null))

      assertEquals(
        "That file could not be read. Nothing was restored.",
        await { it.notice != null }.notice,
      )
      cancelAndIgnoreRemainingEvents()
    }

    assertEquals(before.data, library().capture(NOW).data)
  }

  /** AC-46 and AC-54: the index's Backup row opens this screen, not the section placeholder. */
  @Test
  fun theBackupRowOpensTheBackupScreen() = runTest {
    val navigator = FakeNavigator(SettingsScreen)
    SettingsPresenter(navigator).test {
      awaitItem().eventSink(SettingsScreen.Event.Open(SettingsSection.BACKUP))

      assertEquals(BackupScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The names a credential or an identity would carry; the document's own text is checked for them.
   */
  private val forbiddenWords =
    listOf("token", "secret", "password", "credential", "authorization", "account", "viewer")

  private suspend fun CircuitReceiveTurbine<BackupScreen.State>.await(
    predicate: (BackupScreen.State) -> Boolean,
  ): BackupScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }
}
