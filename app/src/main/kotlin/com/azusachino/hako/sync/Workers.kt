package com.azusachino.hako.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.azusachino.hako.data.BackupLibrary
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.settings.backup.auto.AutoBackupFolders
import com.azusachino.hako.settings.backup.auto.AutoBackupResultStore
import com.azusachino.hako.settings.backup.auto.AutoBackupWorker

/**
 * Rule 2's outbox drain: run [SyncDriver.drain] with the stored tokens, then, when a write is still
 * owed, re-enqueue the drain at its next attempt (rule 10).
 */
class DrainWorker(
  appContext: Context,
  parameters: WorkerParameters,
  private val repository: HakoRepository,
) : CoroutineWorker(appContext, parameters) {
  override suspend fun doWork(): Result {
    val state = repository.drain()
    repository.rescheduleOwed(state)
    return Result.success()
  }
}

/**
 * AC-14: the pull. It merges a tracker's collection into the items (rules 6 to 9) and then drains
 * whatever that merge owes, so a fan-out does not wait for the next drain.
 */
class PullWorker(
  appContext: Context,
  parameters: WorkerParameters,
  private val repository: HakoRepository,
) : CoroutineWorker(appContext, parameters) {
  override suspend fun doWork(): Result {
    val state = repository.pull()
    repository.rescheduleOwed(state)
    return Result.success()
  }
}

/**
 * Hands the injected dependencies to WorkManager's constructors, which the platform calls
 * reflectively. Sources:
 * <https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work#implement-yours>
 * for the factory, and
 * <https://developer.android.com/topic/libraries/architecture/workmanager/advanced/custom-configuration>
 * for installing it through `Configuration.Provider`.
 *
 * AC-55: the automatic backup is one of them, so its worker is built from the same graph the
 * screens use — the library it captures, the settings that name its folder, the last result it
 * writes and the folder handling behind both.
 */
class HakoWorkerFactory(
  private val repository: HakoRepository,
  private val library: BackupLibrary,
  private val settings: SettingsStore,
  private val results: AutoBackupResultStore,
  private val folders: AutoBackupFolders,
) : WorkerFactory() {
  override fun createWorker(
    appContext: Context,
    workerClassName: String,
    workerParameters: WorkerParameters,
  ): ListenableWorker? =
    when (workerClassName) {
      DrainWorker::class.java.name -> DrainWorker(appContext, workerParameters, repository)
      PullWorker::class.java.name -> PullWorker(appContext, workerParameters, repository)
      AutoBackupWorker::class.java.name ->
        AutoBackupWorker(appContext, workerParameters, library, settings, results, folders)
      else -> null
    }
}
