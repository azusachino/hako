package com.azusachino.hako.settings.backup.auto

import android.app.Application
import androidx.work.WorkManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/**
 * AC-55: the automatic backup's three pieces of state — the folder handling, the last run's result
 * and the schedule — so the worker, the Backup screen and the graph reach the same instances.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object AutoBackupProviders {
  /** AC-55: the persisted permission and the folder behind it, on the application's resolver. */
  @Provides
  fun provideAutoBackupFolders(application: Application): AutoBackupFolders =
    AndroidAutoBackupFolders(application)

  /** AC-55: one result file read by the row and written by the worker. */
  @SingleIn(AppScope::class)
  @Provides
  fun provideAutoBackupResults(application: Application): AutoBackupResultStore =
    PreferencesAutoBackupResultStore(application.autoBackupDataStore)

  /** AC-55: the schedule, on the same WorkManager the pull and the drain use. */
  @Provides
  fun provideAutoBackupScheduling(workManager: Lazy<WorkManager>): AutoBackupScheduling =
    WorkManagerAutoBackupScheduling(workManager)
}
