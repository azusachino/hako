package com.azusachino.hako.data

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.TrackerId
import kotlin.time.Duration
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The owner's phone (AniList 429, attempts=54): one owed AniList write whose media is not on the
 * owner's list — `read` answers `Ok(null)`, rule 11's missing entry — burns the tracker's 30
 * requests/minute continuously, so the write itself is refused once a minute for an hour.
 *
 * The loop, at the lane's base commit: [com.azusachino.hako.core.sync.SyncDriver.drainLink] keeps
 * the owed write on a missing entry (`failure = null`, `dueAt = null`), and
 * [com.azusachino.hako.sync.SyncScheduler.nextRetryDelay] reads an owed write with no due time as
 * due *now*, so [com.azusachino.hako.data.HakoRepository.rescheduleOwed] re-enqueues the drain at
 * delay zero and the DrainWorker cycle reads the same missing entry again immediately — a hot loop
 * that spends the rate-limit budget on reads that can never resolve the write.
 *
 * The test walks the worker's own cycle — drain, reschedule at the reported delay, repeat — across
 * the one minute of wall clock the phone spent, and asserts the tracker is asked no more than its
 * 30-request budget. This test is a diagnoser's repro: it names the cause, it does not fix it.
 */
@RunWith(RobolectricTestRunner::class)
class MissingEntryDrainLoopTest {
  private lateinit var database: HakoDatabase
  private lateinit var anilist: FakeTracker

  @Before
  fun setUp() {
    database = newDatabase(RuntimeEnvironment.getApplication())
    // Media 177709 (SAKAMOTO DAYS) is on no AniList list: every read answers null, rule 11.
    anilist = FakeTracker(TrackerId.ANILIST, entry = null)
  }

  private fun repository(tokens: TokenStore): HakoRepository =
    newRepository(
      database,
      FakeScheduler(),
      trackers = mapOf(TrackerId.ANILIST to anilist),
      tokens = tokens,
    )

  private fun tokensWithAniList(): TokenStore =
    newTokenStore(RuntimeEnvironment.getApplication()).apply {
      save(TrackerId.ANILIST, "token-anilist")
    }

  private suspend fun HakoRepository.seedOneOwedWrite() {
    save(
      SyncState(
        items =
          listOf(
            Item(
              id = "sakamoto",
              kind = Kind.ANIME,
              status = Status.COMPLETED,
              progress = 11,
              total = 11,
              statusChangedAt = NOW,
              links =
                listOf(
                  Link(
                    tracker = TrackerId.ANILIST,
                    remoteId = "177709",
                    owed = OwedWrite(status = Status.COMPLETED, progress = 11),
                  ),
                ),
            ),
          ),
      ),
    )
  }

  /**
   * The first turn of the loop: the missing-entry drain is rescheduled with no delay at all —
   * `owedRetryDelay` answers `Duration.ZERO` at the base commit, which is what makes the worker
   * re-run immediately. Whatever the fix keeps, an unresolved write must wait a real backoff or
   * stop being owed; a zero delay re-enqueues the drain hot.
   */
  @Test
  fun aMissingEntryWriteIsRescheduledWithNoDelay() = runTest {
    val tokens = tokensWithAniList()
    val repository = repository(tokens)
    repository.seedOneOwedWrite()

    val drained = repository.drain()

    val delay = repository.owedRetryDelay(drained)
    assertTrue(
      "the drain after a missing-entry write is rescheduled at $delay, not null or a real backoff",
      delay == null || delay > Duration.ZERO,
    )
  }

  /**
   * The phone's hour: within one wall-clock minute the drain cycle asks AniList for the same
   * missing entry far past the 30 requests/minute the tracker allows, which is what keeps every
   * other AniList write — the owed SAKAMOTO DAYS write among them — refused with a real 429.
   */
  @Test
  fun aMissingEntryWriteKeepsTheDrainInsideTheTrackersRateLimit() = runTest {
    val tokens = tokensWithAniList()
    val repository = repository(tokens)
    repository.seedOneOwedWrite()

    // DrainWorker's cycle: drain, reschedule at the reported delay, drain again. The window is the
    // one minute of wall clock the tracker's budget covers; a delay past it is the worker waiting,
    // which is the backoff working. The cap only stops a hot loop from running the test forever.
    var state = repository.drain()
    var cursor = NOW
    var turns = 0
    val minute = NOW.plusSeconds(60)
    while (turns++ < 200) {
      val delay = repository.owedRetryDelay(state) ?: break
      val due = cursor.plusMillis(delay.inWholeMilliseconds)
      if (due.isAfter(minute)) break
      cursor = due
      state = repository.drain()
    }

    val reads = anilist.calls.count { it == "read" }
    assertTrue("the drain made $reads reads in one minute; the budget is 30", reads <= 30)
  }
}
