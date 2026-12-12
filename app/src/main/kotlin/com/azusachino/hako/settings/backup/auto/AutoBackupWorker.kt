package com.azusachino.hako.settings.backup.auto

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.azusachino.hako.core.backup.BackupCodec
import com.azusachino.hako.data.BackupLibrary
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.settings.backup.backupFileName
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.flow.first

/**
 * AC-55: one automatic backup. It writes the same document *Create backup* writes (AC-53, through
 * the same [BackupLibrary.capture] and the same [BackupCodec]), into the folder the owner picked,
 * under the same dated name, and then keeps only the newest N files there.
 *
 * Three things can go wrong, and each is a failure with a reason stored for the Backup row rather
 * than a crash or a silent no-op:
 *
 * - no folder has been picked yet;
 * - the folder's persisted permission was lost — the platform throws [SecurityException];
 * - the folder refused the file — [IOException].
 *
 * The reason is short and carries no path, because the row is on a screen and a folder's name is
 * the owner's business. The result is recorded before the worker answers, so a row opened later
 * shows the run even though no process is left to ask.
 */
class AutoBackupWorker(
  appContext: Context,
  parameters: WorkerParameters,
  private val library: BackupLibrary,
  private val settings: SettingsStore,
  private val results: AutoBackupResultStore,
  private val folders: AutoBackupFolders,
  private val now: () -> Instant = Instant::now,
) : CoroutineWorker(appContext, parameters) {
  override suspend fun doWork(): Result {
    val stored = settings.settings.first()
    val folder = stored.autoBackupFolder ?: return failed(NO_FOLDER)
    return try {
      val document = library.capture(now())
      val tree = folders.folder(folder)
      tree.write(backupFileName(document.createdAt), BackupCodec.encode(document))
      val written = tree.files()
      val delete = namesBeyondNewest(written.map { it.name }, stored.autoBackupKeep.keep).toSet()
      written.filter { it.name in delete }.forEach(tree::delete)
      results.recordSuccess(document.createdAt)
      Result.success()
    } catch (e: SecurityException) {
      // AC-55: the persisted grant is gone — the folder was removed, or the owner revoked it.
      failed(PERMISSION_LOST)
    } catch (e: IOException) {
      failed(FOLDER_REFUSED)
    }
  }

  /** AC-55: the run's outcome is stored, then answered, so the row can state what happened. */
  private suspend fun failed(reason: String): Result {
    results.recordFailure(reason)
    return Result.failure()
  }

  companion object {
    /** AC-55: the row says so, and the owner picks a folder before a run can write anything. */
    const val NO_FOLDER: String = "No backup folder is chosen."

    /** AC-55: the folder's persisted permission is no longer held, so nothing was written. */
    const val PERMISSION_LOST: String =
      "The backup folder's permission was lost. Choose the folder again."

    /** AC-55: the platform refused a new file in the folder, so this run wrote nothing. */
    const val FOLDER_REFUSED: String = "The backup folder could not be written."
  }
}
