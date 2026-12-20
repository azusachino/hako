package com.azusachino.hako.data

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The owner's phone (AniList 429, attempts=54): one owed AniList write whose media is not on the
 * owner's list — `read` answers `Ok(null)` — used to burn the tracker's 30 requests/minute
 * continuously, so the write itself was refused once a minute for an hour.
 *
 * The loop, at the lane's base commit: [com.azusachino.hako.core.sync.SyncDriver.drainLink] kept
 * the owed write on a missing entry (`failure = null`, `dueAt = null`), and
 * [com.azusachino.hako.sync.SyncScheduler.nextRetryDelay] read an owed write with no due time as
 * due *now*, so [com.azusachino.hako.data.HakoRepository.rescheduleOwed] re-enqueued the drain at
 * delay zero and the DrainWorker cycle read the same missing entry again immediately — a hot loop
 * that spent the rate-limit budget on reads that could never resolve the write.
 *
 * The fix (rule 2): the drain *writes* the missing entry — AniList's SaveMediaListEntry and
 * Bangumi's collection POST create what their read could not find — so the write resolves instead
 * of looping, and a create the tracker refuses follows rule 10's schedule. The scheduler guard: an
 * owed write with neither a failure nor a due time is never read as due now, so no drain ever
 * re-enqueues itself at delay zero. The tests walk the worker's own cycle — drain, reschedule at
 * the reported delay, repeat — and hold the tracker inside its 30-request budget.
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
   * The first turn of the loop, after the fix: the missing-entry write is *resolved* — the drain
   * writes the entry the read could not find (rule 2), the write confirms what it sent, and the
   * owed write clears, so nothing is rescheduled at all. At the base commit the drain kept the
   * write with no failure and no due time, and `owedRetryDelay` answered `Duration.ZERO`, which is
   * what re-enqueued the worker hot. The old expectation here (a zero delay allowed for an
   * unresolved write) encoded that wrong behavior; this asserts its opposite.
   */
  @Test
  fun aMissingEntryWriteIsResolvedByItsDrainNotRescheduledAtZero() = runTest {
    val tokens = tokensWithAniList()
    val repository = repository(tokens)
    repository.seedOneOwedWrite()

    val drained = repository.drain()

    assertEquals(listOf("write"), anilist.calls.filter { it == "write" })
    assertEquals(Triple(TrackerId.ANILIST, Status.COMPLETED, 11), anilist.writes.single())
    val link = drained.item("sakamoto")!!.link(TrackerId.ANILIST)!!
    assertNull(link.owed)
    assertFalse(link.missing)
    assertEquals(Status.COMPLETED, link.confirmed!!.status)
    assertEquals(11, link.confirmed!!.progress)
    assertNull(repository.owedRetryDelay(drained))
  }

  /**
   * The phone's hour: at the base commit the drain cycle asked AniList for the same missing entry
   * far past the 30 requests/minute the tracker allows within one wall-clock minute, which kept
   * every other AniList write — the owed SAKAMOTO DAYS write among them — refused with a real 429.
   * After the fix the drain resolves the write on its first turn, so the cycle stops there; the
   * budget assertion holds the loop shape in place should a drain ever fail to resolve again.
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

  /**
   * The guard on the unresolved path: a create the tracker refuses — here the 429 with its
   * `Retry-After` — waits rule 10's real schedule instead of answering a delay of zero, which is
   * what re-enqueued the drain hot at the base commit.
   */
  @Test
  fun aCreateTheTrackerRefusesWaitsItsRealBackoffNotZero() = runTest {
    val tokens = tokensWithAniList()
    anilist.writeResult = TrackerResult.Failed(TrackerFailure.RateLimited(60.seconds))
    val repository = repository(tokens)
    repository.seedOneOwedWrite()

    val drained = repository.drain()

    assertEquals(60.seconds, repository.owedRetryDelay(drained))
  }
}
