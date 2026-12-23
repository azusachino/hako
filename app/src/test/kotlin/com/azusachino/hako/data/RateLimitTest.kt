package com.azusachino.hako.data

import android.content.Context
import androidx.room3.withWriteTransaction
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import org.junit.After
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
 * AC-80 (repository half): a 429 stops that tracker for the whole pull or drain run — including
 * Rule 14 and the final drain — while other trackers finish, blocks later pulls and drains until
 * `Retry-After` elapses, keeps unattempted writes' `attempts`, and lets the existing drain
 * rescheduling pick them up.
 */
@RunWith(RobolectricTestRunner::class)
class RateLimitTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var scheduler: FakeScheduler

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    scheduler = FakeScheduler()
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun repository(
    trackers: Map<TrackerId, Tracker>,
    tokens: TokenStore,
    clock: () -> Instant,
  ): HakoRepository =
    HakoRepository(
      database = database,
      driver = com.azusachino.hako.core.sync.SyncDriver(trackers),
      tokenStore = tokens,
      scheduler = scheduler,
      plugins = com.azusachino.hako.plugin.TrackerPluginRegistry(FakeSettingsStore()),
      trackers = trackers,
      clock = clock,
    )

  @Test
  fun a429OnTheFirstTrackerStopsItForTheWholePullWhileTheSecondFinishes() = runTest {
    val tokens =
      newTokenStore(context).apply {
        save(TrackerId.BANGUMI, "token-bangumi")
        save(TrackerId.ANILIST, "token-anilist")
      }
    val bangumi =
      FakeTracker(TrackerId.BANGUMI).apply {
        collectionFailures[Kind.ANIME] = TrackerFailure.RateLimited(60.seconds)
      }
    val anilist =
      FakeTracker(
        TrackerId.ANILIST,
        collectionByKind =
          mapOf(
            Kind.ANIME to
              listOf(
                RemoteEntry("a1", Status.CURRENT, progress = 7, updatedAt = NOW.plusSeconds(10)),
              ),
            Kind.MANGA to emptyList(),
          ),
      )
    var now = NOW
    val repo =
      repository(mapOf(TrackerId.BANGUMI to bangumi, TrackerId.ANILIST to anilist), tokens) {
        now
      }

    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(listOf(ItemEntity("item-1", "Work", Kind.ANIME, Status.CURRENT, 1, 12, NOW)))
      database
        .hakoDao()
        .insertLinks(
          listOf(
            LinkEntity(
              itemId = "item-1",
              tracker = TrackerId.BANGUMI,
              remoteId = "b1",
              offset = 0,
              missing = false,
              confirmed = RemoteEntry("b1", Status.CURRENT, progress = 1, updatedAt = NOW),
            ),
            LinkEntity(
              itemId = "item-1",
              tracker = TrackerId.ANILIST,
              remoteId = "a1",
              offset = 0,
              missing = false,
              confirmed = RemoteEntry("a1", Status.CURRENT, progress = 1, updatedAt = NOW),
            ),
          ),
        )
      database
        .hakoDao()
        .insertOwedWrites(
          listOf(
            OwedWriteEntity(
              itemId = "item-1",
              tracker = TrackerId.BANGUMI,
              status = Status.CURRENT,
              progress = 3,
              exact = false,
              attempts = 0,
              dueAt = null,
              failure = null,
            ),
          ),
        )
    }

    val state = repo.pull(now)

    assertEquals(listOf("collection"), bangumi.calls)
    assertEquals(listOf(Kind.ANIME), bangumi.collectionKinds)
    assertEquals(listOf(Kind.ANIME, Kind.MANGA), anilist.collectionKinds)
    assertEquals(7, state.item("item-1")!!.progress)
    val bangumiLink = state.item("item-1")!!.link(TrackerId.BANGUMI)!!
    assertFalse(bangumiLink.missing)
    assertEquals(0, bangumiLink.owed!!.attempts)
    assertEquals(NOW.plusSeconds(60), bangumiLink.owed!!.dueAt)
    assertEquals(60.seconds, repo.owedRetryDelay(state))
  }

  @Test
  fun aLaterPullOrDrainInsideRetryAfterSendsNothingAndOneAfterItResumes() = runTest {
    val tokens = newTokenStore(context).apply { save(TrackerId.BANGUMI, "token-bangumi") }
    val bangumi =
      FakeTracker(
          TrackerId.BANGUMI,
          collectionByKind =
            mapOf(
              Kind.ANIME to
                listOf(
                  RemoteEntry("b1", Status.CURRENT, progress = 5, updatedAt = NOW.plusSeconds(10)),
                ),
              Kind.MANGA to emptyList(),
              Kind.BOOK to emptyList(),
            ),
        )
        .apply { collectionFailures[Kind.ANIME] = TrackerFailure.RateLimited(60.seconds) }
    var now = NOW
    val repo = repository(mapOf(TrackerId.BANGUMI to bangumi), tokens) { now }

    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(listOf(ItemEntity("item-1", "Work", Kind.ANIME, Status.CURRENT, 1, 12, NOW)))
      database
        .hakoDao()
        .insertLinks(
          listOf(
            LinkEntity(
              itemId = "item-1",
              tracker = TrackerId.BANGUMI,
              remoteId = "b1",
              offset = 0,
              missing = false,
              confirmed = RemoteEntry("b1", Status.CURRENT, progress = 1, updatedAt = NOW),
            ),
          ),
        )
    }

    repo.pull(now)
    bangumi.collectionFailures.clear()
    bangumi.calls.clear()

    // Inside Retry-After: neither a pull nor a drain asks Bangumi anything.
    now = NOW.plusSeconds(30)
    repo.pull(now)
    assertTrue("pull inside Retry-After must send nothing", bangumi.calls.isEmpty())

    now = NOW.plusSeconds(59)
    repo.drain(now)
    assertTrue("drain inside Retry-After must send nothing", bangumi.calls.isEmpty())

    // At Retry-After: Bangumi is asked again and merges.
    now = NOW.plusSeconds(60)
    val resumed = repo.pull(now)
    assertFalse(bangumi.calls.isEmpty())
    assertEquals(5, resumed.item("item-1")!!.progress)
  }

  @Test
  fun a429DuringDrainBlocksLaterPullUntilRetryAfterAndReschedulesUnattemptedWrites() = runTest {
    val tokens = newTokenStore(context).apply { save(TrackerId.BANGUMI, "token-bangumi") }
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        entry = RemoteEntry("b1", Status.CURRENT, progress = 1, updatedAt = NOW),
        writeResult = TrackerResult.Failed(TrackerFailure.RateLimited(90.seconds)),
      )
    var now = NOW
    val repo = repository(mapOf(TrackerId.BANGUMI to bangumi), tokens) { now }

    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(
          listOf(
            ItemEntity("item-1", "Work 1", Kind.ANIME, Status.CURRENT, 4, 12, NOW),
            ItemEntity("item-2", "Work 2", Kind.ANIME, Status.CURRENT, 5, 12, NOW),
          ),
        )
      database
        .hakoDao()
        .insertLinks(
          listOf(
            LinkEntity("item-1", TrackerId.BANGUMI, "b1", 0, false, null),
            LinkEntity("item-2", TrackerId.BANGUMI, "b2", 0, false, null),
          ),
        )
      database
        .hakoDao()
        .insertOwedWrites(
          listOf(
            OwedWriteEntity("item-1", TrackerId.BANGUMI, Status.CURRENT, 4, false, 0, null, null),
            OwedWriteEntity("item-2", TrackerId.BANGUMI, Status.CURRENT, 5, false, 1, null, null),
          ),
        )
    }

    val drained = repo.drain(now)
    repo.rescheduleOwed(drained)

    assertEquals(listOf("read", "write"), bangumi.calls)
    assertEquals(1, drained.item("item-1")!!.link(TrackerId.BANGUMI)!!.owed!!.attempts)
    val unattempted = drained.item("item-2")!!.link(TrackerId.BANGUMI)!!.owed!!
    assertEquals("unattempted write keeps its attempts", 1, unattempted.attempts)
    assertEquals(NOW.plusSeconds(90), unattempted.dueAt)
    assertEquals(listOf(90.seconds), scheduler.drains)

    // Pull inside Retry-After sends nothing.
    bangumi.calls.clear()
    bangumi.writeResult = TrackerResult.Ok(Unit)
    now = NOW.plusSeconds(30)
    repo.pull(now)
    assertTrue("pull inside Retry-After must send nothing", bangumi.calls.isEmpty())

    // Drain at Retry-After finishes both writes.
    now = NOW.plusSeconds(90)
    val settled = repo.drain(now)
    assertNull(settled.item("item-1")!!.link(TrackerId.BANGUMI)!!.owed)
    assertNull(settled.item("item-2")!!.link(TrackerId.BANGUMI)!!.owed)
  }

  @Test
  fun a429ReceivedThreeMinutesIntoAPullCountsRetryAfterFromArrival() = runTest {
    val tokens = newTokenStore(context).apply { save(TrackerId.BANGUMI, "token-bangumi") }
    var now = NOW
    val inner =
      FakeTracker(
        TrackerId.BANGUMI,
        collectionByKind =
          mapOf(
            Kind.ANIME to
              listOf(
                RemoteEntry("b1", Status.CURRENT, progress = 5, updatedAt = NOW.plusSeconds(10)),
              ),
            Kind.MANGA to emptyList(),
            Kind.BOOK to emptyList(),
          ),
      )
    var failOnce = true
    val bangumi =
      object : Tracker by inner {
        override suspend fun collection(
          token: String,
          kind: Kind,
        ): TrackerResult<List<RemoteEntry>> {
          if (failOnce && kind == Kind.ANIME) {
            failOnce = false
            now = NOW.plusSeconds(180)
            inner.calls += "collection"
            return TrackerResult.Failed(TrackerFailure.RateLimited(60.seconds))
          }
          return inner.collection(token, kind)
        }
      }
    val repo = repository(mapOf(TrackerId.BANGUMI to bangumi), tokens) { now }

    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(listOf(ItemEntity("item-1", "Work", Kind.ANIME, Status.CURRENT, 1, 12, NOW)))
      database
        .hakoDao()
        .insertLinks(
          listOf(
            LinkEntity(
              itemId = "item-1",
              tracker = TrackerId.BANGUMI,
              remoteId = "b1",
              offset = 0,
              missing = false,
              confirmed = RemoteEntry("b1", Status.CURRENT, progress = 1, updatedAt = NOW),
            ),
          ),
        )
    }

    repo.pull()
    inner.calls.clear()

    // 3m30s from start (only 30s after the 429 arrived): still blocked.
    now = NOW.plusSeconds(210)
    repo.pull()
    assertTrue("pull 30s after 429 arrival must send nothing", inner.calls.isEmpty())

    // 4m from start (60s after the 429 arrived): allowed again.
    now = NOW.plusSeconds(240)
    val resumed = repo.pull()
    assertFalse(inner.calls.isEmpty())
    assertEquals(5, resumed.item("item-1")!!.progress)
  }

  @Test
  fun a429ReceivedThreeMinutesIntoADrainCountsRetryAfterAndDueAtFromArrival() = runTest {
    val tokens = newTokenStore(context).apply { save(TrackerId.BANGUMI, "token-bangumi") }
    var now = NOW
    val inner =
      FakeTracker(
        TrackerId.BANGUMI,
        entry = RemoteEntry("b1", Status.CURRENT, progress = 1, updatedAt = NOW),
      )
    var failOnce = true
    val bangumi =
      object : Tracker by inner {
        override suspend fun write(
          token: String,
          remoteId: String,
          kind: Kind,
          status: Status?,
          progress: Int?,
        ): TrackerResult<Unit> {
          if (failOnce) {
            failOnce = false
            now = NOW.plusSeconds(180)
            inner.calls += "write"
            return TrackerResult.Failed(TrackerFailure.RateLimited(60.seconds))
          }
          return inner.write(token, remoteId, kind, status, progress)
        }
      }
    val repo = repository(mapOf(TrackerId.BANGUMI to bangumi), tokens) { now }

    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(
          listOf(
            ItemEntity("item-1", "Work 1", Kind.ANIME, Status.CURRENT, 4, 12, NOW),
            ItemEntity("item-2", "Work 2", Kind.ANIME, Status.CURRENT, 5, 12, NOW),
          ),
        )
      database
        .hakoDao()
        .insertLinks(
          listOf(
            LinkEntity("item-1", TrackerId.BANGUMI, "b1", 0, false, null),
            LinkEntity("item-2", TrackerId.BANGUMI, "b2", 0, false, null),
          ),
        )
      database
        .hakoDao()
        .insertOwedWrites(
          listOf(
            OwedWriteEntity("item-1", TrackerId.BANGUMI, Status.CURRENT, 4, false, 0, null, null),
            OwedWriteEntity("item-2", TrackerId.BANGUMI, Status.CURRENT, 5, false, 0, null, null),
          ),
        )
    }

    val drained = repo.drain()
    val expectedDueAt = NOW.plusSeconds(240)
    assertEquals(expectedDueAt, drained.item("item-1")!!.link(TrackerId.BANGUMI)!!.owed!!.dueAt)
    val unattempted = drained.item("item-2")!!.link(TrackerId.BANGUMI)!!.owed!!
    assertEquals(0, unattempted.attempts)
    assertEquals(expectedDueAt, unattempted.dueAt)

    inner.calls.clear()
    now = NOW.plusSeconds(210)
    repo.drain()
    assertTrue("drain 30s after 429 arrival must send nothing", inner.calls.isEmpty())

    now = NOW.plusSeconds(240)
    val settled = repo.drain()
    assertNull(settled.item("item-1")!!.link(TrackerId.BANGUMI)!!.owed)
    assertNull(settled.item("item-2")!!.link(TrackerId.BANGUMI)!!.owed)
  }

  @Test
  fun aTrackerStoppedBy429StaysStoppedForTheWholePullEvenIfAnotherTrackerOutlastsRetryAfter() =
    runTest {
      val tokens =
        newTokenStore(context).apply {
          save(TrackerId.BANGUMI, "token-bangumi")
          save(TrackerId.ANILIST, "token-anilist")
        }
      var now = NOW
      val bangumi =
        FakeTracker(TrackerId.BANGUMI).apply {
          collectionFailures[Kind.ANIME] = TrackerFailure.RateLimited(60.seconds)
        }
      val anilistInner =
        FakeTracker(
          TrackerId.ANILIST,
          collectionByKind =
            mapOf(
              Kind.ANIME to
                listOf(
                  RemoteEntry("a1", Status.CURRENT, progress = 7, updatedAt = NOW.plusSeconds(10)),
                ),
              Kind.MANGA to emptyList(),
            ),
        )
      val anilist =
        object : Tracker by anilistInner {
          override suspend fun collection(
            token: String,
            kind: Kind,
          ): TrackerResult<List<RemoteEntry>> {
            if (kind == Kind.ANIME) now = NOW.plusSeconds(120)
            return anilistInner.collection(token, kind)
          }
        }
      val repo =
        repository(mapOf(TrackerId.BANGUMI to bangumi, TrackerId.ANILIST to anilist), tokens) {
          now
        }

      database.withWriteTransaction {
        database
          .hakoDao()
          .insertItems(listOf(ItemEntity("item-1", "Work", Kind.ANIME, Status.CURRENT, 1, 12, NOW)))
        database
          .hakoDao()
          .insertLinks(
            listOf(
              LinkEntity(
                itemId = "item-1",
                tracker = TrackerId.BANGUMI,
                remoteId = "b1",
                offset = 0,
                missing = false,
                confirmed = RemoteEntry("b1", Status.CURRENT, progress = 1, updatedAt = NOW),
              ),
              LinkEntity(
                itemId = "item-1",
                tracker = TrackerId.ANILIST,
                remoteId = "a1",
                offset = 0,
                missing = false,
                confirmed = RemoteEntry("a1", Status.CURRENT, progress = 1, updatedAt = NOW),
              ),
            ),
          )
      }

      val state = repo.pull()

      assertEquals(listOf("collection"), bangumi.calls)
      assertEquals(7, state.item("item-1")!!.progress)
    }
}
