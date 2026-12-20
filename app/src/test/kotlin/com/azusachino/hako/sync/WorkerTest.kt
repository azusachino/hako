package com.azusachino.hako.sync

import android.content.Context
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.data.newTokenStore
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * WorkManager's side of the sync: the drain is enqueued by a log action, retried at rule 10's
 * backoff, and not enqueued at all when nothing is owed; the pull is periodic, six-hourly and only
 * with a network (AC-14). Sources:
 * <https://developer.android.com/develop/background-work/background-tasks/testing/persistent/integration-testing>
 * and
 * <https://developer.android.com/topic/libraries/architecture/workmanager/how-to/testing-worker-impl>.
 */
@RunWith(RobolectricTestRunner::class)
class WorkerTest {
  private lateinit var context: Context
  private lateinit var workManager: WorkManager
  private lateinit var database: HakoDatabase
  private lateinit var tokens: com.azusachino.hako.data.TokenStore

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    WorkManagerTestInitHelper.initializeTestWorkManager(
      context,
      Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
    )
    workManager = WorkManager.getInstance(context)
    database = newDatabase(context)
    tokens = newTokenStore(context)
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun item(owed: OwedWrite?): Item =
    Item(
      id = "a1",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      progress = 4,
      total = 12,
      statusChangedAt = NOW,
      links =
        listOf(
          Link(
            tracker = TrackerId.BANGUMI,
            remoteId = "remote-bangumi",
            offset = 0,
            owed = owed,
          ),
        ),
    )

  private fun workInfos(name: String): List<WorkInfo> =
    workManager.getWorkInfosForUniqueWork(name).get()

  /** AC-10 and rule 2: a log action owes a write, and the drain that will send it is enqueued. */
  @Test
  fun aLogActionEnqueuesADrainThatNeedsANetwork() = runTest {
    val repository = newRepository(database, WorkManagerSyncScheduler(workManager))
    repository.save(SyncState(items = listOf(item(owed = null))))

    repository.log("a1", progress = 5)

    val infos = workInfos(SyncScheduler.DRAIN_WORK)
    assertEquals(1, infos.size)
    assertEquals(NetworkType.CONNECTED, infos.single().constraints.requiredNetworkType)
  }

  /** Rule 10: a transient failure re-enqueues the drain at the next attempt, thirty seconds on. */
  @Test
  fun aTransientFailureRequenuesTheDrainAtItsBackoff() = runTest {
    val scheduler = FakeScheduler()
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        entry = RemoteEntry("remote-bangumi", Status.PLANNING, progress = 0, updatedAt = NOW),
        writeResult = TrackerResult.Failed(TrackerFailure.Transient),
      )
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.BANGUMI to bangumi),
        tokens = tokens,
      )
    repository.save(
      SyncState(items = listOf(item(owed = OwedWrite(status = Status.CURRENT, progress = 4)))),
    )

    val result =
      TestListenableWorkerBuilder<DrainWorker>(context)
        .setWorkerFactory(factory(repository))
        .build()
        .doWork()

    assertEquals(ListenableWorker.Result.success(), result)
    assertEquals(listOf<Duration>(30.seconds), scheduler.drains)
  }

  /**
   * Rule 10: a 401 signs the tracker out and keeps its owed write until sign-in, so the drain
   * schedules no retry of its own; the next pull or sign-in starts the work again.
   */
  @Test
  fun anUnauthorisedDrainSchedulesNoRetry() = runTest {
    val scheduler = FakeScheduler()
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        entry = RemoteEntry("remote-bangumi", Status.PLANNING, progress = 0, updatedAt = NOW),
        writeResult = TrackerResult.Failed(TrackerFailure.Unauthorized),
      )
    val repository = drainingRepository(scheduler, bangumi)

    drain(repository)

    val owed = repository.state().item("a1")!!.link(TrackerId.BANGUMI)!!.owed
    assertEquals(TrackerFailure.Unauthorized, owed?.failure)
    assertTrue(scheduler.drains.isEmpty())
  }

  /**
   * Rule 10: while a tracker is signed out its owed writes wait for sign-in. A log action made in
   * the meantime still owes them with no failure recorded, and that owes no timer either.
   */
  @Test
  fun anOwedWriteOnASignedOutTrackerSchedulesNoRetry() = runTest {
    val scheduler = FakeScheduler()
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        entry = RemoteEntry("remote-bangumi", Status.PLANNING, progress = 0, updatedAt = NOW),
      )
    val repository = drainingRepository(scheduler, bangumi, signedOut = setOf(TrackerId.BANGUMI))

    drain(repository)

    assertTrue(bangumi.calls.isEmpty())
    assertTrue(scheduler.drains.isEmpty())
  }

  /** Rule 10: a rejected 4xx fails the write visibly and is never retried, so nothing is queued. */
  @Test
  fun aRejectedDrainSchedulesNoRetry() = runTest {
    val scheduler = FakeScheduler()
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        entry = RemoteEntry("remote-bangumi", Status.PLANNING, progress = 0, updatedAt = NOW),
        writeResult = TrackerResult.Failed(TrackerFailure.Rejected("episode out of range")),
      )
    val repository = drainingRepository(scheduler, bangumi)

    drain(repository)

    val owed = repository.state().item("a1")!!.link(TrackerId.BANGUMI)!!.owed
    assertEquals(TrackerFailure.Rejected("episode out of range"), owed?.failure)
    assertTrue(scheduler.drains.isEmpty())
  }

  /** Rule 10: a 429 waits for `Retry-After`, so the drain is queued exactly that far out. */
  @Test
  fun aRateLimitedDrainWaitsForRetryAfter() = runTest {
    val scheduler = FakeScheduler()
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        entry = RemoteEntry("remote-bangumi", Status.PLANNING, progress = 0, updatedAt = NOW),
        writeResult = TrackerResult.Failed(TrackerFailure.RateLimited(120.seconds)),
      )
    drain(drainingRepository(scheduler, bangumi))

    assertEquals(listOf<Duration>(120.seconds), scheduler.drains)
  }

  /** A repository that owes one write and answers writes with [bangumi]'s result. */
  private suspend fun drainingRepository(
    scheduler: FakeScheduler,
    bangumi: FakeTracker,
    signedOut: Set<TrackerId> = emptySet(),
  ): HakoRepository {
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.BANGUMI to bangumi),
        tokens = tokens,
      )
    repository.save(
      SyncState(
        items = listOf(item(owed = OwedWrite(status = Status.CURRENT, progress = 4))),
        signedOut = signedOut,
      ),
    )
    return repository
  }

  private suspend fun drain(repository: HakoRepository) {
    TestListenableWorkerBuilder<DrainWorker>(context)
      .setWorkerFactory(factory(repository))
      .build()
      .doWork()
  }

  /** Rule 10's end: nothing is owed, so nothing is scheduled. */
  @Test
  fun nothingOwedRequenuesNothing() = runTest {
    val scheduler = FakeScheduler()
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi = FakeTracker(TrackerId.BANGUMI)
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.BANGUMI to bangumi),
        tokens = tokens,
      )
    repository.save(SyncState(items = listOf(item(owed = null))))

    TestListenableWorkerBuilder<DrainWorker>(context)
      .setWorkerFactory(factory(repository))
      .build()
      .doWork()

    assertTrue(bangumi.calls.isEmpty())
    assertTrue(scheduler.drains.isEmpty())
  }

  /** AC-14: the periodic pull is unique, six-hourly, and only runs with a network. */
  @Test
  fun periodicPullIsSixHourlyAndNeedsANetwork() {
    WorkManagerSyncScheduler(workManager).ensurePeriodicPull()

    val info = workInfos(SyncScheduler.PERIODIC_PULL_WORK).single()

    assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
    assertEquals(
      TimeUnit.HOURS.toMillis(6),
      info.periodicityInfo!!.repeatIntervalMillis,
    )
    assertEquals(WorkInfo.State.ENQUEUED, info.state)
  }

  /** AC-14: app start and pull-to-refresh both enqueue one pull now. */
  @Test
  fun aOneShotPullIsAvailableForStartAndRefresh() {
    WorkManagerSyncScheduler(workManager).enqueuePullNow()

    val infos = workInfos(SyncScheduler.PULL_NOW_WORK)
    assertEquals(1, infos.size)
    assertEquals(NetworkType.CONNECTED, infos.single().constraints.requiredNetworkType)
  }

  /** The pull runs the driver's pull and then its drain, through the injected repository. */
  @Test
  fun thePullWorkerPullsAndDrains() = runTest {
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        entry = RemoteEntry("remote-bangumi", Status.CURRENT, progress = 7, updatedAt = NOW),
      )
    val repository =
      newRepository(
        database,
        FakeScheduler(),
        trackers = mapOf(TrackerId.BANGUMI to bangumi),
        tokens = tokens,
      )
    repository.save(SyncState(items = listOf(item(owed = null))))

    TestListenableWorkerBuilder<PullWorker>(context)
      .setWorkerFactory(factory(repository))
      .build()
      .doWork()

    assertEquals(7, repository.state().item("a1")!!.progress)
    assertFalse(bangumi.calls.isEmpty())
  }

  /**
   * The pullstall report of 2026-12-20: a re-enqueue (`ExistingWorkPolicy.REPLACE`) interrupted the
   * running pull — `WM-Processor: WorkerWrapper interrupted for … PullWorker` — rolled its write
   * transaction back, and started a new pull on the same long read: a loop that kept the write lock
   * held and the screens at zero. A pull request that arrives while a pull stands (pending or
   * running — `ExistingWorkPolicy`'s own contract makes no difference between them) must be kept,
   * not replaced: the standing pull reads everything a new one would. The standing request here
   * cannot run — its constraint is never met — so the policy's observable difference is read off
   * the request chain alone, deterministically.
   */
  @Test
  fun aPullRequestWhileAPullStandsIsKeptNotReplaced() {
    workManager.enqueueUniqueWork(
      SyncScheduler.PULL_NOW_WORK,
      ExistingWorkPolicy.KEEP,
      OneTimeWorkRequestBuilder<PullWorker>()
        .setConstraints(
          Constraints.Builder().setRequiredNetworkType(NetworkType.METERED).build(),
        )
        .build(),
    )
    val standing = workInfos(SyncScheduler.PULL_NOW_WORK).single()

    // The re-enqueue the report's loop rode on:
    WorkManagerSyncScheduler(workManager).enqueuePullNow()

    val after = workInfos(SyncScheduler.PULL_NOW_WORK)
    assertEquals(
      "the standing pull must not be replaced by a re-enqueue",
      1,
      after.size,
    )
    assertEquals(
      "the standing pull is the same request, left alone",
      standing.id,
      after.single().id,
    )
    assertEquals(WorkInfo.State.ENQUEUED, after.single().state)
  }

  private fun factory(repository: HakoRepository): WorkerFactory =
    object : WorkerFactory() {
      override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
      ): ListenableWorker =
        when (workerClassName) {
          DrainWorker::class.java.name -> DrainWorker(appContext, workerParameters, repository)
          PullWorker::class.java.name -> PullWorker(appContext, workerParameters, repository)
          else -> error("Unexpected worker $workerClassName")
        }
    }
}
