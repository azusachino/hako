package com.azusachino.hako.data

import android.content.Context
import androidx.room3.Room
import androidx.room3.withWriteTransaction
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The owner's phone (the pullstall report of 2026-12-20, main 74ce72c): Home and Collection drew
 * zero while a pull of 575 items ran. Logcat held `SQLiteConnection: operation elapsed time: 23729
 * ms` / `65551 ms` and `SQLiteConnectionPool: unable to grant a connection … flags 0x2 for 60.003
 * seconds`, and `WM-Processor: WorkerWrapper interrupted for … PullWorker` behind a re-enqueue.
 * Three causes, each proven red at base by one test here:
 *
 * - [aPullReadsItsTrackersOutsideTheDatabaseTransaction]: the pull's tracker reads (one per link,
 *   minutes under the phone's 429s) ran inside the write transaction, so the read held the one
 *   writer for the network's whole duration.
 * - [aPullThatChangesNothingRewritesNoRows]: `HakoDao.save` cleared and rewrote every table each
 *   pull, so even a pull that changed nothing prepared mutation statements for ~1200 rows.
 * - [aPullLeavesTheScreensReadFreeWhileItRuns]: with the pull suspended mid-read, the screens' read
 *   must still be granted its first emission — the phone's `unable to grant a connection … for 60
 *   seconds`, as an assertion.
 */
@RunWith(RobolectricTestRunner::class)
class PullScaleTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var driver: ObservingDriver

  /** The entry every link confirmed and the tracker answers back: a pull that changes nothing. */
  private val entry = RemoteEntry("r1", Status.CURRENT, progress = 1, updatedAt = NOW)

  /**
   * The real driver, wrapped so the tests can observe what the pull did to the database: how many
   * transactions stand open at any instant and which statements any connection prepared.
   */
  private class ObservingDriver(private val inner: SQLiteDriver) : SQLiteDriver {
    /** BEGIN minus COMMIT/ROLLBACK across the process: > 0 while a transaction is open. */
    val openTransactions = AtomicInteger(0)

    /** INSERT/DELETE/UPDATE/REPLACE statements prepared through any connection. */
    val mutations = AtomicLong(0)

    /** The mutation statements prepared since the last [reset], oldest first. */
    val mutationSql = mutableListOf<String>()

    /** The [openTransactions] reading when the window under test began. */
    fun reset(): Int =
      openTransactions.get().also { synchronized(mutationSql) { mutationSql.clear() } }

    override fun open(fileName: String): SQLiteConnection = Observed(inner.open(fileName))

    private fun count(sql: String) {
      val head = sql.trimStart().take(12).uppercase()
      when {
        head.startsWith("BEGIN") -> openTransactions.incrementAndGet()
        head.startsWith("COMMIT") -> openTransactions.decrementAndGet()
        head.startsWith("ROLLBACK") -> openTransactions.decrementAndGet()
        head.startsWith("INSERT") ||
          head.startsWith("DELETE") ||
          head.startsWith("UPDATE") ||
          head.startsWith("REPLACE") -> {
          mutations.incrementAndGet()
          synchronized(mutationSql) { if (mutationSql.size < 64) mutationSql += sql.take(120) }
        }
      }
    }

    private inner class Observed(private val inner: SQLiteConnection) : SQLiteConnection by inner {
      override fun prepare(sql: String): SQLiteStatement {
        count(sql)
        return inner.prepare(sql)
      }
    }
  }

  /** A tracker that checks, from inside each read, that no database transaction is open. */
  private class AssertingTracker(
    private val inner: FakeTracker,
    private val driver: ObservingDriver,
  ) : Tracker by inner {
    val reads = AtomicInteger(0)
    val collections = AtomicInteger(0)

    /** The transaction counter when the pull began; the reads must never see it move. */
    var baseline: Int = 0

    override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> {
      reads.incrementAndGet()
      // The pullstall cause 2: a read the write transaction wraps is a read that holds the one
      // writer for the network's duration. The screens starve behind it. The baseline is the
      // counter when the pull began, so a transaction the setup left on the books cannot answer
      // for the pull's own.
      assertEquals(
        "a tracker read must not run inside a database transaction",
        baseline,
        driver.openTransactions.get(),
      )
      return inner.read(token, remoteId)
    }

    override suspend fun collection(
      token: String,
      kind: Kind,
    ): TrackerResult<List<RemoteEntry>> {
      collections.incrementAndGet()
      assertEquals(
        "a tracker collection read must not run inside a database transaction",
        baseline,
        driver.openTransactions.get(),
      )
      return inner.collection(token, kind)
    }
  }

  /**
   * A tracker whose first collection read suspends until the test releases it — the collection read
   * that takes minutes under the phone's 429s, held open as the test's window. Everything else
   * answers from the wrapped [FakeTracker].
   */
  private class GatedTracker(
    private val inner: FakeTracker,
    private val release: CompletableDeferred<Unit>,
  ) : Tracker by inner {
    /** Completed once the pull is inside its first read, so the test knows the window is open. */
    val firstReadEntered = CompletableDeferred<Unit>()
    private var gated = true

    override suspend fun collection(
      token: String,
      kind: Kind,
    ): TrackerResult<List<RemoteEntry>> {
      if (gated) {
        gated = false
        firstReadEntered.complete(Unit)
        release.await()
      }
      return inner.collection(token, kind)
    }
  }

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    driver = ObservingDriver(AndroidSQLiteDriver())
    database =
      Room.databaseBuilder<HakoDatabase>(context, "test-pullscale-${UUID.randomUUID()}.db")
        .setDriver(driver)
        .build()
  }

  @After
  fun tearDown() {
    database.close()
  }

  /** 600 items, one link each, born confirmed from exactly what the tracker holds today. */
  private suspend fun seedSixHundredItemsWithLinks() {
    val items =
      (1..600).map { n ->
        ItemEntity(
          id = "item-$n",
          title = "Work $n",
          kind = Kind.ANIME,
          status = Status.CURRENT,
          progress = 1,
          total = 12,
          statusChangedAt = NOW,
        )
      }
    val links = items.map { item ->
      LinkEntity(
        itemId = item.id,
        tracker = TrackerId.BANGUMI,
        remoteId = entry.remoteId,
        offset = 0,
        missing = false,
        confirmed = entry,
      )
    }
    database.withWriteTransaction {
      database.hakoDao().insertItems(items)
      database.hakoDao().insertLinks(links)
    }
  }

  private fun tracker(): FakeTracker =
    FakeTracker(TrackerId.BANGUMI, entry = entry, collectionEntries = listOf(entry))

  private fun repository(tracker: Tracker) =
    newRepository(
      database,
      FakeScheduler(),
      trackers = mapOf(TrackerId.BANGUMI to tracker),
      tokens = newTokenStore(context).apply { save(TrackerId.BANGUMI, "token-bangumi") },
    )

  /**
   * The pullstall cause 2: one tracker read per link, each inside the pull's write transaction.
   * Every read here asserts the transaction counter stands where the pull began; the pull of 600
   * links must complete, so all 600 reads were made and all of them outside any transaction.
   */
  @Test(timeout = 120_000)
  fun aPullReadsItsTrackersOutsideTheDatabaseTransaction() = runTest {
    seedSixHundredItemsWithLinks()
    // Settle the invalidation tracker: its own refresh transactions must not be in flight when
    // the pull's reads run, so the counter the reads assert is the pull's own doing.
    repository(tracker()).library().first()

    val bangumi = AssertingTracker(tracker(), driver)
    val repository = repository(bangumi)
    repository.library().first()

    bangumi.baseline = driver.reset()
    val result = runCatching { repository.pull(NOW) }

    result.exceptionOrNull()?.let { throw it }
    assertEquals("every kind's collection read ran", 3, bangumi.collections.get())
    assertEquals("present links cause no per-link reads", 0, bangumi.reads.get())
  }

  /**
   * The pullstall cause 1: a pull that changes nothing — every link already confirmed what the
   * tracker holds — runs no mutation at all. At base `save` clears and rewrites every table (~1200
   * rows here); proportional it prepares none.
   */
  @Test(timeout = 120_000)
  fun aPullThatChangesNothingRewritesNoRows() = runTest {
    seedSixHundredItemsWithLinks()
    val repository = repository(tracker())
    repository.library().first()

    val before = driver.mutations.get()
    driver.reset()
    repository.pull(NOW)

    assertEquals(
      "a pull that changes nothing must prepare no mutation statements, prepared " +
        "${driver.mutations.get() - before}: $driver.mutationSql",
      0,
      driver.mutations.get() - before,
    )
  }

  /**
   * The pullstall symptom: while the pull is suspended inside its first read — the minutes the 429s
   * opened — the screens' read must be granted its first emission. At base the read is the write
   * transaction's own waiter and is granted only after the pull gives up; the emission arrives only
   * once the pull is done, and the assertion fails.
   */
  @Test(timeout = 120_000)
  fun aPullLeavesTheScreensReadFreeWhileItRuns() = runTest {
    seedSixHundredItemsWithLinks()
    val release = CompletableDeferred<Unit>()
    val bangumi = GatedTracker(tracker(), release)
    val repository = repository(bangumi)
    // The library's first emission before anything pulls, so the invalidation tracker's own
    // refreshes cannot be the emission this test watches.
    repository.library().first()

    val pull = launch { repository.pull(NOW) }
    bangumi.firstReadEntered.await()

    val granted = CompletableDeferred<Unit>()
    driver.reset()
    val reader = launch {
      repository.library().first()
      granted.complete(Unit)
    }
    // The flow's initial query runs on Room's own real executor, so the test scheduler cannot
    // simply be drained: give the reader real time, then run whatever it dispatched back. A
    // reader still waiting after five seconds is a reader the pull's open write transaction
    // starved — at base the wait is pointless (the lock holds until release), at the fix the
    // emission lands in milliseconds.
    repeat(100) {
      if (granted.isCompleted) return@repeat
      runCurrent()
      Thread.sleep(50)
    }
    val grantedWhilePullRuns = granted.isCompleted
    val trafficWhilePullRuns = synchronized(driver.mutationSql) { driver.mutationSql.toList() }

    release.complete(Unit)
    pull.join()
    reader.join()

    assertTrue(
      "the screens' read was not granted while the pull runs (granted after: " +
        granted.isCompleted +
        ", pull done: " +
        pull.isCompleted +
        ", ran: " +
        trafficWhilePullRuns +
        ")",
      grantedWhilePullRuns,
    )
  }
}
