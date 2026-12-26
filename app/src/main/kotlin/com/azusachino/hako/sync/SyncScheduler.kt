package com.azusachino.hako.sync

import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * AC-48: the one-shot pull as *Sync now* shows it; [WAITING] is queued until there is a network.
 */
enum class PullNow {
  IDLE,
  WAITING,
  RUNNING,
}

/**
 * Every WorkManager entry point hako has: the owed-write drain, the periodic pull, and the one-shot
 * pull app start and pull-to-refresh use.
 *
 * Sources: <https://developer.android.com/develop/background-work/background-tasks/persistent>
 * (unique work, constraints, periodic work) and
 * <https://developer.android.com/reference/androidx/work/ExistingWorkPolicy>.
 */
interface SyncScheduler {
  /**
   * A drain after a log action. `APPEND_OR_REPLACE` is the reasoned choice: `KEEP` would drop this
   * drain when one is already running, and the log action that asked for it would wait for the next
   * pull; appending it behind the running drain re-reads the state, so nothing is lost and nothing
   * races.
   */
  fun enqueueDrain()

  /** Rule 10's backoff: retry the drain when the earliest owed write is due. */
  fun enqueueDrain(delay: Duration)

  /** AC-14: a pull now, for app start and pull-to-refresh. */
  fun enqueuePullNow()

  /** AC-48: what the one-shot pull is doing, whoever asked for it. */
  val pullNow: Flow<PullNow>
    get() = flowOf(PullNow.IDLE)

  /**
   * AC-14: register the periodic pull once, at the six-hourly default, when nothing is enqueued
   * yet; a chosen interval is the periodic request's own, applied through [PeriodicPullScheduling].
   */
  fun ensurePeriodicPull()

  companion object {
    const val DRAIN_WORK: String = "hako-drain"
    const val PULL_NOW_WORK: String = "hako-pull-now"
    const val PERIODIC_PULL_WORK: String = "hako-periodic-pull"

    /** AC-14's default period. */
    val PULL_PERIOD: Duration = 6.hours

    private fun networkConstraint(networkType: NetworkType = NetworkType.CONNECTED): Constraints =
      Constraints.Builder().setRequiredNetworkType(networkType).build()

    /**
     * AC-14 and AC-48 (rule 12): the periodic pull's one request, at [interval] and on the network
     * the Sync settings require, built here so a test can read its period and constraint back.
     */
    fun periodicPullRequest(
      interval: Duration = PULL_PERIOD,
      wifiOnly: Boolean = false,
    ): PeriodicWorkRequest =
      PeriodicWorkRequestBuilder<PullWorker>(interval.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        .setConstraints(
          networkConstraint(PeriodicPullScheduling.networkType(wifiOnly)),
        )
        .build()

    /**
     * The delay until the earliest owed write a timer may retry, or `null` when no owed write waits
     * on a timer. Rule 10: a transient or rate-limited failure retries at its `dueAt`. A write with
     * neither a failure nor a due time is never put on the timer: this answers *after* a drain run,
     * so such a write is one the run did not resolve, and reading it as due now re-enqueued the
     * drain at delay zero in a loop (MissingEntryDrainLoopTest) — a log action's own immediate
     * drain covers a fresh write's first attempt. An unauthorized write waits for sign-in, a
     * rejected one for a new log action and a transient failure past its backoff for the next pull,
     * so none of those is put on a timer either: scheduling them would re-enqueue the drain with no
     * delay and spin. The same holds for a disabled plugin's owed write (AC-72): the pull and the
     * drain skip it until the plugin is re-enabled, so it waits for that, not for a timer — callers
     * pass the enabled set they ran with.
     */
    fun nextRetryDelay(
      state: SyncState,
      now: Instant,
      enabled: Set<TrackerId>,
    ): Duration? {
      val owed =
        state.items
          .flatMap { it.links }
          .filterNot { it.tracker in state.signedOut }
          .filter { it.tracker in enabled }
          .mapNotNull { it.owed }
          .filter { it.isTimerRetryable() }
      if (owed.isEmpty()) return null
      // Only a write whose rule-10 backoff set a due time contributes; a retryable shape without
      // one answers `null`, never a delay of zero.
      val earliest = owed.mapNotNull { it.dueAt }.minOrNull() ?: return null
      return java.time.Duration.between(now, earliest)
        .toMillis()
        .milliseconds
        .coerceAtLeast(Duration.ZERO)
    }

    /** Rule 10: the owed writes a timer retries, as opposed to sign-in or a new log action. */
    private fun OwedWrite.isTimerRetryable(): Boolean =
      when (failure) {
        // Neither failed nor scheduled: a write a drain run did not resolve. It waits for the log
        // action's own immediate drain or the next pull — reading it as due *now* re-enqueued the
        // drain at delay zero, forever (MissingEntryDrainLoopTest).
        null -> false
        is TrackerFailure.Transient,
        is TrackerFailure.BadAnswer,
        is TrackerFailure.RateLimited -> dueAt != null
        TrackerFailure.Unauthorized,
        is TrackerFailure.Rejected -> false
      }
  }
}

/**
 * The real scheduler: unique work named for its job, with a network constraint on each request.
 *
 * WorkManager is resolved on first use, not at construction: WorkManager initializes on demand from
 * the application's configuration, whose worker factory needs the repository that holds this
 * scheduler, so an eager instance would recurse on launch.
 */
class WorkManagerSyncScheduler(workManager: Lazy<WorkManager>) : SyncScheduler {
  constructor(workManager: WorkManager) : this(lazyOf(workManager))

  private val workManager by workManager

  override val pullNow: Flow<PullNow>
    get() =
      workManager.getWorkInfosForUniqueWorkFlow(SyncScheduler.PULL_NOW_WORK).map { infos ->
        when {
          infos.any { it.state == WorkInfo.State.RUNNING } -> PullNow.RUNNING
          infos.any { !it.state.isFinished } -> PullNow.WAITING
          else -> PullNow.IDLE
        }
      }

  override fun enqueueDrain() = scheduleDrain(null)

  override fun enqueueDrain(delay: Duration) = scheduleDrain(delay)

  private fun scheduleDrain(delay: Duration?) {
    val request: OneTimeWorkRequest =
      OneTimeWorkRequestBuilder<DrainWorker>()
        .setConstraints(
          Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
        )
        .apply {
          if (delay != null) setInitialDelay(delay.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        }
        .build()
    workManager.enqueueUniqueWork(
      SyncScheduler.DRAIN_WORK,
      ExistingWorkPolicy.APPEND_OR_REPLACE,
      request,
    )
  }

  override fun enqueuePullNow() {
    workManager.enqueueUniqueWork(
      SyncScheduler.PULL_NOW_WORK,
      // KEEP, not REPLACE: a second pull request (app open after pull-to-refresh, the periodic
      // pull, a re-enqueue) must never cancel the pull that is running. REPLACE interrupted the
      // worker mid-read — `WM-Processor: WorkerWrapper interrupted for … PullWorker` on the
      // owner's phone (the pullstall report of 2026-12-20) — rolled its write back, and started
      // a new pull on the same long read: a loop that kept the write lock held and the screens
      // at zero. The running pull reads everything a new one would, so nothing is lost by
      // keeping it; a pull that already finished is started afresh either way.
      ExistingWorkPolicy.KEEP,
      OneTimeWorkRequestBuilder<PullWorker>()
        .setConstraints(
          Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
        )
        .build(),
    )
  }

  override fun ensurePeriodicPull() {
    workManager.enqueueUniquePeriodicWork(
      SyncScheduler.PERIODIC_PULL_WORK,
      ExistingPeriodicWorkPolicy.KEEP,
      SyncScheduler.periodicPullRequest(),
    )
  }
}
