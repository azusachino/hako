package com.azusachino.hako.settings

import android.content.Context
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.azusachino.hako.core.backup.BackupCodec
import com.azusachino.hako.core.backup.BackupRead
import com.azusachino.hako.data.BackupLibrary
import com.azusachino.hako.data.BackupTestSettings
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.settings.backup.AutoBackupRowState
import com.azusachino.hako.settings.backup.auto.AutoBackupScheduling
import com.azusachino.hako.settings.backup.auto.AutoBackupWorker
import com.azusachino.hako.settings.backup.auto.WorkManagerAutoBackupScheduling
import com.azusachino.hako.settings.backup.auto.isAutoBackupName
import com.azusachino.hako.settings.backup.auto.namesBeyondNewest
import com.azusachino.hako.settings.backup.autoBackupRowText
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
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
 * AC-55's evidence, as `docs/verification.md` names it: the work-testing test covers the schedule
 * choices, the retention count and a failed run's reason on the row.
 *
 * - Off, daily and weekly are one unique periodic request: a cancellation or 24 hours or 7 days.
 * - A run writes the same document *Create backup* writes, then keeps only the newest N automatic
 *   backups in the folder and leaves every other file there alone.
 * - A lost persisted permission is a failure with a reason, stored where the row reads it, and the
 *   row states that reason rather than a crash or a silence.
 *
 * Sources:
 * <https://developer.android.com/develop/background-work/background-tasks/testing/persistent/integration-testing>
 * for the test WorkManager and
 * <https://developer.android.com/topic/libraries/architecture/workmanager/how-to/testing-worker-impl>
 * for building the worker without a scheduler.
 */
@RunWith(RobolectricTestRunner::class)
class AutoBackupWorkerTest {
  @get:Rule val folder = TemporaryFolder()

  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var settings: BackupTestSettings
  private lateinit var results: FakeAutoBackupResults

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    settings = BackupTestSettings(folder.newFile("settings.preferences_pb"))
    results = FakeAutoBackupResults()
    WorkManagerTestInitHelper.initializeTestWorkManager(
      context,
      Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
    )
  }

  @After
  fun tearDown() {
    database.close()
    settings.close()
  }

  private fun scheduling(): AutoBackupScheduling =
    WorkManagerAutoBackupScheduling(lazyOf(WorkManager.getInstance(context)))

  /** The one enqueued automatic backup, read back the way WorkManager reports it to the app. */
  private fun scheduled(): WorkInfo =
    WorkManager.getInstance(context)
      .getWorkInfosForUniqueWork(AutoBackupScheduling.AUTO_BACKUP_WORK)
      .get()
      .single()

  /** AC-55: a store that already holds the folder and schedule a run reads. */
  private suspend fun stored(
    folder: String? = "content://tree/hako",
    keep: AutoBackupKeep = AutoBackupKeep.THREE,
  ) {
    settings.update {
      it.copy(autoBackup = AutoBackup.DAILY, autoBackupKeep = keep, autoBackupFolder = folder)
    }
  }

  /** The worker under test, over this test's library and settings and the stand-in folder. */
  private fun worker(folders: FakeAutoBackupFolders): AutoBackupWorker =
    TestListenableWorkerBuilder<AutoBackupWorker>(context)
      .setWorkerFactory(
        object : WorkerFactory() {
          override fun createWorker(
            appContext: Context,
            workerClassName: String,
            workerParameters: WorkerParameters,
          ): ListenableWorker? =
            if (workerClassName == AutoBackupWorker::class.java.name) {
              AutoBackupWorker(
                appContext = appContext,
                parameters = workerParameters,
                library = BackupLibrary(database, settings),
                settings = settings,
                results = results,
                folders = folders,
                now = { NOW },
              )
            } else {
              null
            }
        },
      )
      .build()

  /** AC-55: each schedule choice is its own request — a cancellation, 24 hours, or 7 days. */
  @Test
  fun everyScheduleChoiceIsItsOwnPeriodOrACancellation() {
    val scheduling = scheduling()

    scheduling.apply(Settings(autoBackup = AutoBackup.DAILY))
    assertEquals(
      TimeUnit.DAYS.toMillis(1),
      scheduled().periodicityInfo!!.repeatIntervalMillis,
    )

    scheduling.apply(Settings(autoBackup = AutoBackup.WEEKLY))
    assertEquals(
      TimeUnit.DAYS.toMillis(7),
      scheduled().periodicityInfo!!.repeatIntervalMillis,
    )

    scheduling.apply(Settings(autoBackup = AutoBackup.OFF))
    assertEquals(WorkInfo.State.CANCELLED, scheduled().state)
  }

  /** AC-55: `off` has no period, and the two that do are a day and a week. */
  @Test
  fun offHasNoPeriodAndTheTwoOthersDo() {
    assertNull(AutoBackupScheduling.period(AutoBackup.OFF))
    assertEquals(24L, AutoBackupScheduling.period(AutoBackup.DAILY)!!.inWholeHours)
    assertEquals(7L, AutoBackupScheduling.period(AutoBackup.WEEKLY)!!.inWholeDays)
  }

  /** AC-55: the retention bound is a count of the newest automatic backups, and nothing else. */
  @Test
  fun theRetentionBoundKeepsTheNewestBackupsAndNeverAnotherFile() {
    val names =
      listOf(
        "notes.txt",
        "hako-backup-2026-12-01.json",
        "hako-backup-2026-12-04.json",
        "hako-backup-2026-12-02.json",
        "hako-backup-2026-12-03.json",
      )

    assertEquals(listOf("hako-backup-2026-12-01.json"), namesBeyondNewest(names, keep = 3))
    assertFalse("notes.txt" in namesBeyondNewest(names, keep = 1))
    assertTrue(
      "A file that is not a backup was named for deletion",
      namesBeyondNewest(listOf("notes.txt"), keep = 1).isEmpty(),
    )
  }

  /**
   * AC-55: a run writes the backup document the manual path writes, keeps only the newest three
   * files of that shape, and leaves a file that is not a backup exactly where it was.
   */
  @Test
  fun aRunWritesTheDocumentAndKeepsOnlyTheNewestFiles() = runTest {
    stored(keep = AutoBackupKeep.THREE)
    val tree =
      FakeAutoBackupFolders(
        FakeAutoBackupFolder(
          "notes.txt",
          "hako-backup-2026-12-01.json",
          "hako-backup-2026-12-02.json",
          "hako-backup-2026-12-03.json",
          "hako-backup-2026-12-04.json",
        ),
      )

    val result = worker(tree).doWork()

    assertEquals(ListenableWorker.Result.success(), result)
    val written = tree.folder.written.keys.single()
    assertTrue("The run wrote `$written`, which is not a backup name", isAutoBackupName(written))
    val document =
      (BackupCodec.decode(tree.folder.written.getValue(written)) as BackupRead.Accepted).document
    assertEquals(NOW, document.createdAt)
    assertEquals(
      listOf(written, "hako-backup-2026-12-04.json", "hako-backup-2026-12-03.json").sorted(),
      tree.folder.names.filter(::isAutoBackupName).sorted(),
    )
    assertTrue("notes.txt was deleted", "notes.txt" in tree.folder.names)
    assertEquals(NOW, results.result.first().succeededAt)
    assertNull(results.result.first().failure)
  }

  /** AC-55: the count is the choice, so keeping one leaves one backup behind. */
  @Test
  fun theChosenCountIsWhatTheFolderKeeps() = runTest {
    stored(keep = AutoBackupKeep.ONE)
    val tree =
      FakeAutoBackupFolders(FakeAutoBackupFolder("hako-backup-2026-12-01.json", "keep-me.txt"))

    worker(tree).doWork()

    assertEquals(1, tree.folder.names.count(::isAutoBackupName))
    assertTrue("keep-me.txt was deleted", "keep-me.txt" in tree.folder.names)
  }

  /**
   * AC-55: a folder whose persisted permission is gone is a failure with a reason — stored where
   * the Backup row reads it, and stated on the row — rather than a crash.
   */
  @Test
  fun aLostPermissionIsAFailureWithItsReasonOnTheRow() = runTest {
    stored()
    val tree =
      FakeAutoBackupFolders().apply { folder.writeFailure = SecurityException("grant lost") }

    val result = worker(tree).doWork()

    assertEquals(ListenableWorker.Result.failure(), result)
    val stored = results.result.first()
    assertEquals(AutoBackupWorker.PERMISSION_LOST, stored.failure)
    val row =
      AutoBackupRowState(
        schedule = AutoBackup.DAILY,
        folder = "content://tree/hako",
        result = stored,
      )
    assertTrue(
      "The row read `${autoBackupRowText(row)}`",
      autoBackupRowText(row).contains(AutoBackupWorker.PERMISSION_LOST),
    )
  }

  /** AC-55: no folder picked yet is also a failure with its reason, not a silent success. */
  @Test
  fun noFolderPickedIsAFailureWithItsReason() = runTest {
    stored(folder = null)
    val tree = FakeAutoBackupFolders()

    val result = worker(tree).doWork()

    assertEquals(ListenableWorker.Result.failure(), result)
    assertEquals(AutoBackupWorker.NO_FOLDER, results.result.first().failure)
    assertTrue(tree.folder.written.isEmpty())
  }
}
