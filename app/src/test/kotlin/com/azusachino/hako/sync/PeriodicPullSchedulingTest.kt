package com.azusachino.hako.sync

import android.content.Context
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SyncInterval
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-48's evidence, as `docs/verification.md` names it: the work-testing test asserts the chosen
 * repeat interval, the unmetered constraint when *Wi-Fi only* is on, and `off` cancelling the
 * request. Source:
 * <https://developer.android.com/develop/background-work/background-tasks/testing/persistent/integration-testing>.
 */
@RunWith(RobolectricTestRunner::class)
class PeriodicPullSchedulingTest {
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

  /** The scheduler under test, on the test WorkManager this class initialized. */
  private fun scheduling(): PeriodicPullScheduling =
    WorkManagerPeriodicPullScheduling(lazyOf(workManager))

  /** The one enqueued periodic pull, read back the way WorkManager reports it to the app. */
  private fun scheduled(): WorkInfo =
    workManager.getWorkInfosForUniqueWork(SyncScheduler.PERIODIC_PULL_WORK).get().single()

  private fun hours(count: Long): Long = TimeUnit.HOURS.toMillis(count)

  /** Rule 12: each interval the Sync screen offers is the request's own repeat interval. */
  @Test
  fun everyIntervalBecomesTheRepeatInterval() {
    for ((interval, count) in CHOICES) {
      scheduling().apply(Settings(syncInterval = interval))

      val info = scheduled()

      assertEquals("interval $interval", hours(count), info.periodicityInfo!!.repeatIntervalMillis)
      assertEquals("interval $interval", WorkInfo.State.ENQUEUED, info.state)
    }
  }

  /** AC-48: *Sync now*'s state is the one-shot pull's own: queued without a network, then over. */
  @Test
  fun thePullNowStateFollowsItsWork() = runBlocking {
    val scheduler = WorkManagerSyncScheduler(workManager)
    assertEquals(PullNow.IDLE, scheduler.pullNow.first())

    scheduler.enqueuePullNow()
    assertEquals(PullNow.WAITING, scheduler.pullNow.first())

    val work = workManager.getWorkInfosForUniqueWork(SyncScheduler.PULL_NOW_WORK).get().single()
    WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(work.id)
    // This class has no worker factory, so the worker ends at once, which is all this needs.
    assertEquals(PullNow.IDLE, scheduler.pullNow.first { it == PullNow.IDLE })
  }

  /** AC-48 and rule 12: the default interval is six hours, on a network. */
  @Test
  fun theDefaultIntervalIsSixHoursOnANetwork() {
    scheduling().apply(Settings())

    val info = scheduled()

    assertEquals(hours(6), info.periodicityInfo!!.repeatIntervalMillis)
    assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
  }

  /** AC-48 and rule 12: *Wi-Fi only* narrows the constraint to an unmetered network. */
  @Test
  fun wifiOnlyRequiresAnUnmeteredNetwork() {
    scheduling().apply(Settings(syncInterval = SyncInterval.TWELVE_HOURS, wifiOnly = true))

    val info = scheduled()

    assertEquals(NetworkType.UNMETERED, info.constraints.requiredNetworkType)
    assertEquals(hours(12), info.periodicityInfo!!.repeatIntervalMillis)
  }

  /** Rule 12: turning *Wi-Fi only* back off widens the existing request to any network. */
  @Test
  fun turningWifiOnlyOffWidensTheConstraintBack() {
    val scheduling = scheduling()
    scheduling.apply(Settings(syncInterval = SyncInterval.ONE_HOUR, wifiOnly = true))

    scheduling.apply(Settings(syncInterval = SyncInterval.ONE_HOUR, wifiOnly = false))

    assertEquals(NetworkType.CONNECTED, scheduled().constraints.requiredNetworkType)
  }

  /** AC-48 and rule 12: `off` cancels the request rather than leaving a six-hourly one behind. */
  @Test
  fun offCancelsTheRequest() {
    val scheduling = scheduling()
    scheduling.apply(Settings(syncInterval = SyncInterval.SIX_HOURS))
    assertEquals(WorkInfo.State.ENQUEUED, scheduled().state)

    scheduling.apply(Settings(syncInterval = SyncInterval.OFF))

    assertEquals(WorkInfo.State.CANCELLED, scheduled().state)
  }

  /** Rule 12: `off` has no period at all, which is what makes its branch a cancellation. */
  @Test
  fun offHasNoPeriodAndTheOthersDo() {
    assertNull(PeriodicPullScheduling.period(SyncInterval.OFF))
    assertEquals(
      listOf(1L, 6L, 12L, 24L),
      SyncInterval.entries
        .filter { it != SyncInterval.OFF }
        .map { PeriodicPullScheduling.period(it)!!.inWholeHours },
    )
  }

  private companion object {
    /** AC-48's four intervals that schedule work, with their length in hours. */
    val CHOICES: List<Pair<SyncInterval, Long>> =
      listOf(
        SyncInterval.ONE_HOUR to 1L,
        SyncInterval.SIX_HOURS to 6L,
        SyncInterval.TWELVE_HOURS to 12L,
        SyncInterval.TWENTY_FOUR_HOURS to 24L,
      )
  }
}
