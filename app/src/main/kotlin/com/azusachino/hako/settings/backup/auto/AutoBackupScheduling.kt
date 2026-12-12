package com.azusachino.hako.settings.backup.auto

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.azusachino.hako.settings.AutoBackup
import com.azusachino.hako.settings.Settings
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/**
 * AC-55: the automatic backup's schedule as WorkManager's one periodic request — `off` cancels it,
 * *daily* is 24 hours and *weekly* is 7 days, and each is a unique work name, so a second schedule
 * replaces the first rather than adding a run. There is no network constraint: the picked folder
 * may be on the device, on a card or on a provider, and only the provider can say when it is
 * reachable. Sources:
 * <https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work#schedule-periodic-work>
 * and <https://developer.android.com/reference/androidx/work/ExistingPeriodicWorkPolicy>.
 */
interface AutoBackupScheduling {
  /** AC-55: register the request at [Settings.autoBackup]'s period, or cancel it when `off`. */
  fun apply(settings: Settings)

  companion object {
    /** AC-55: the one unique work name this schedule owns. */
    const val AUTO_BACKUP_WORK: String = "hako-auto-backup"

    /** AC-55: 24 hours for daily, 7 days for weekly, and `null` for `off`, which cancels. */
    fun period(schedule: AutoBackup): Duration? =
      when (schedule) {
        AutoBackup.OFF -> null
        AutoBackup.DAILY -> 24.hours
        AutoBackup.WEEKLY -> 7.days
      }

    /**
     * AC-55: the request itself, built here so a test can read its period back without a running
     * WorkManager.
     */
    fun request(period: Duration): PeriodicWorkRequest =
      PeriodicWorkRequestBuilder<AutoBackupWorker>(
          period.inWholeMilliseconds,
          TimeUnit.MILLISECONDS,
        )
        .build()
  }
}

/**
 * The real schedule. `UPDATE` is the policy for a settings change: it rewrites the enqueued
 * request's period instead of `KEEP` ignoring the change or `CANCEL_AND_REENQUEUE` restarting the
 * clock, which would let the owner postpone a backup for ever by touching the setting.
 *
 * WorkManager is resolved on first use, as elsewhere in the graph: its on-demand initialization
 * needs the application's configuration, which needs the graph this is part of.
 */
class WorkManagerAutoBackupScheduling(private val workManager: Lazy<WorkManager>) :
  AutoBackupScheduling {
  override fun apply(settings: Settings) {
    val period = AutoBackupScheduling.period(settings.autoBackup)
    val manager = workManager.value
    if (period == null) {
      manager.cancelUniqueWork(AutoBackupScheduling.AUTO_BACKUP_WORK)
    } else {
      manager.enqueueUniquePeriodicWork(
        AutoBackupScheduling.AUTO_BACKUP_WORK,
        ExistingPeriodicWorkPolicy.UPDATE,
        AutoBackupScheduling.request(period),
      )
    }
  }
}
