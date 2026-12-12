package com.azusachino.hako.sync

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.WorkManager
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SyncInterval
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/**
 * AC-48 and spec rule 12: the Sync settings as WorkManager's one periodic pull request. The
 * interval in [Settings.syncInterval] is the request's repeat interval, `off` cancels the request,
 * and [Settings.wifiOnly] narrows the network constraint to an unmetered one.
 *
 * Sources:
 * <https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work#schedule-periodic-work>
 * for the request and
 * <https://developer.android.com/reference/androidx/work/ExistingPeriodicWorkPolicy> for the update
 * policy.
 */
interface PeriodicPullScheduling {
  /**
   * AC-48: register the periodic pull for [settings], replacing the enqueued one so a changed
   * interval or network reaches the request, or cancel it when the interval is `off`.
   */
  fun apply(settings: Settings)

  companion object {
    /** Rule 12: 1, 6, 12 or 24 hours, and `null` for `off`, which cancels the request instead. */
    fun period(interval: SyncInterval): Duration? =
      when (interval) {
        SyncInterval.OFF -> null
        SyncInterval.ONE_HOUR -> 1.hours
        SyncInterval.SIX_HOURS -> 6.hours
        SyncInterval.TWELVE_HOURS -> 12.hours
        SyncInterval.TWENTY_FOUR_HOURS -> 24.hours
      }

    /** Rule 12: *Wi-Fi only* narrows the required network to an unmetered one. */
    fun networkType(wifiOnly: Boolean): NetworkType =
      if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
  }
}

/**
 * The real scheduling: the unique periodic pull under the settings' own interval and network.
 * `UPDATE` is the policy for a settings change — it rewrites the enqueued request's period and
 * constraints instead of `KEEP` ignoring the change or `CANCEL_AND_REENQUEUE` restarting the clock.
 *
 * WorkManager is resolved on first use, like [WorkManagerSyncScheduler]: its on-demand
 * initialization needs the application's configuration, which needs the graph this is part of.
 */
class WorkManagerPeriodicPullScheduling(private val workManager: Lazy<WorkManager>) :
  PeriodicPullScheduling {
  override fun apply(settings: Settings) {
    val period = PeriodicPullScheduling.period(settings.syncInterval)
    val manager = workManager.value
    if (period == null) {
      manager.cancelUniqueWork(SyncScheduler.PERIODIC_PULL_WORK)
    } else {
      manager.enqueueUniquePeriodicWork(
        SyncScheduler.PERIODIC_PULL_WORK,
        ExistingPeriodicWorkPolicy.UPDATE,
        SyncScheduler.periodicPullRequest(period, settings.wifiOnly),
      )
    }
  }
}

/** The Sync screen's scheduling, on the same WorkManager the rest of the sync layer uses. */
@ContributesTo(AppScope::class)
@BindingContainer
object PeriodicPullProviders {
  @Provides
  fun providePeriodicPullScheduling(workManager: Lazy<WorkManager>): PeriodicPullScheduling =
    WorkManagerPeriodicPullScheduling(workManager)
}
