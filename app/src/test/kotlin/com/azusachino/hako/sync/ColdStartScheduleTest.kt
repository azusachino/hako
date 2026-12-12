package com.azusachino.hako.sync

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.azusachino.hako.applyStoredSyncSchedule
import com.azusachino.hako.settings.PreferencesSettingsStore
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.settings.SyncInterval
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-48's cold start: the schedule a launch applies is the one in the settings file, through the
 * same [PeriodicPullScheduling] the Sync screen writes through. Before this, a launch enqueued the
 * six-hourly default, so an `off` the owner chose came back on the next start.
 *
 * The store is a real Preferences DataStore over this test's temporary folder, so "survives a
 * restart" is a file the next launch reads rather than a value a fake remembered.
 */
@RunWith(RobolectricTestRunner::class)
class ColdStartScheduleTest {
  @get:Rule val folder = TemporaryFolder()

  private lateinit var context: Context
  private lateinit var workManager: WorkManager

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    WorkManagerTestInitHelper.initializeTestWorkManager(
      context,
      Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
    )
    workManager = WorkManager.getInstance(context)
  }

  /** The scheduling a launch applies, on the test WorkManager this class initialized. */
  private fun scheduling(): PeriodicPullScheduling =
    WorkManagerPeriodicPullScheduling(lazyOf(workManager))

  /** The one periodic pull, read back the way WorkManager reports it to the app. */
  private fun scheduled(): WorkInfo =
    workManager.getWorkInfosForUniqueWork(SyncScheduler.PERIODIC_PULL_WORK).get().single()

  /**
   * One store per call over its own file: DataStore refuses a second instance for the same file in
   * a process, so the scope is cancelled and joined before the store is dropped.
   */
  private fun <T> withStore(block: suspend (SettingsStore) -> T): T = runBlocking {
    val scope = CoroutineScope(Dispatchers.IO + Job())
    try {
      block(
        PreferencesSettingsStore(
          PreferenceDataStoreFactory.create(scope = scope) {
            File(folder.root, "settings.preferences_pb")
          },
        ),
      )
    } finally {
      scope.coroutineContext[Job]!!.let { job ->
        job.cancel()
        job.join()
      }
    }
  }

  /** AC-48: `off` was chosen and stored, and the next launch leaves no periodic pull behind. */
  @Test
  fun offStoredBeforeARestartLeavesNoPeriodicPull() = withStore { store ->
    store.update { it.copy(syncInterval = SyncInterval.OFF) }
    // What the previous launch left enqueued at the old default.
    scheduling().apply(Settings(syncInterval = SyncInterval.SIX_HOURS))
    assertEquals(WorkInfo.State.ENQUEUED, scheduled().state)

    applyStoredSyncSchedule(store, scheduling())

    assertEquals(WorkInfo.State.CANCELLED, scheduled().state)
  }

  /** AC-48: the interval and *Wi-Fi only* in the file are the request a cold start leaves. */
  @Test
  fun aStoredIntervalIsTheRequestAColdStartLeaves() = withStore { store ->
    store.update { it.copy(syncInterval = SyncInterval.TWELVE_HOURS, wifiOnly = true) }

    val stored = applyStoredSyncSchedule(store, scheduling())

    val info = scheduled()
    assertEquals(TimeUnit.HOURS.toMillis(12), info.periodicityInfo!!.repeatIntervalMillis)
    assertEquals(NetworkType.UNMETERED, info.constraints.requiredNetworkType)
    // AC-45: the same read is the appearance the launch draws with.
    assertEquals(SyncInterval.TWELVE_HOURS, stored.syncInterval)
  }
}
