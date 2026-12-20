package com.azusachino.hako.data

import android.content.Context
import androidx.room3.withWriteTransaction
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The owner's 02:00 add (the report behind this slice): a title logged on the phone while a pull
 * was reading a 429-limited collection read vanished — no item row, no links, no owed writes —
 * while its activity row stayed. [HakoRepository.rule14] read its state snapshot before the reads
 * and [HakoDao.save] rewrote every table from it, so anything committed while the reads ran was
 * overwritten: a lost update. These tests hold one collection read suspended, change the library
 * behind it, and require every change to survive the pull — the add with its link and owed write,
 * and an edit's progress against the hydration that merges the same item. The second test holds the
 * pull's own final drain to the same rule: a write queued between rule14's save and the drain's
 * save — the last gap the pull owns — must survive the drain's merge too.
 */
@RunWith(RobolectricTestRunner::class)
class MidPullChangeTest {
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

  /**
   * A tracker whose collection read suspends until the test releases it — the tracker answering
   * slowly (the phone's once-a-minute 429s) that opens the lost-update window. Everything else
   * answers from the wrapped [FakeTracker].
   */
  private class GatedTracker(private val inner: FakeTracker) : Tracker by inner {
    /** Completed once a collection read has entered, so the test knows the pull is inside it. */
    val entered = CompletableDeferred<Unit>()

    /** The test completes this to let the suspended collection read answer. */
    val release = CompletableDeferred<Unit>()

    override suspend fun collection(
      token: String,
      kind: Kind,
    ): TrackerResult<List<RemoteEntry>> {
      entered.complete(Unit)
      release.await()
      return inner.collection(token, kind)
    }
  }

  /**
   * The pull's collection read is suspended; behind it the owner adds a title (with its link) and
   * logs progress on the item the suspended read is about to auto-link. When the read answers, the
   * pull must apply its result to the state as it stands at commit time: the add keeps its item,
   * link and owed write, and the edit keeps its progress — the hydration merges max(edit, remote).
   */
  @Test
  fun anItemAddedOrEditedWhileARule14CollectionReadIsSuspendedSurvivesThePull() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi =
      GatedTracker(
        FakeTracker(
          TrackerId.BANGUMI,
          // Reads answer nothing anywhere (rule 11 marks a drained link missing), so the assertions
          // below see exactly what the pull itself wrote and nothing a fake read added.
          collectionEntries =
            listOf(
              RemoteEntry(
                "b1",
                Status.CURRENT,
                progress = 5,
                updatedAt = NOW.plusSeconds(60),
                title = "Silent Target",
                total = 12,
              ),
            ),
        ),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.BANGUMI to bangumi), tokens)
    // The item the suspended read will auto-link (rule 14's guards 1, 2 and 4 hold for it),
    // seeded the door a restore uses, as Rule14PullTest does.
    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(
          listOf(
            ItemEntity(
              id = "silent",
              title = "Silent Target",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 2,
              total = 12,
              statusChangedAt = NOW,
              titles = Titles(original = "Silent Target"),
            ),
          ),
        )
    }

    val pull = launch { repository.pull(NOW.plusSeconds(120)) }
    // The pull is now inside rule14's collection read — the minutes the 429s opened on the phone.
    bangumi.entered.await()

    // The owner adds a title on the phone while the pull reads…
    repository.addItem(
      itemId = "fresh",
      title = "Fresh Add",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = null,
      // The link owes its initial write (the read answered nothing): the pull's own final drain
      // settles it — under main's missing-entry fix the absent entry is created by that write.
      links = listOf(Link(TrackerId.BANGUMI, "fresh-remote")),
    )
    // …and logs +4 on the very item the hydration is about to merge.
    repository.log("silent", progress = 6)

    bangumi.release.complete(Unit)
    pull.join()

    // The add survives with its link, and its initial write is not dropped: the final drain
    // created the absent entry with it (the tracker answers the create), so nothing stays owed
    // and the write is on its way — neither a lost write nor a stuck one.
    val fresh = repository.state().item("fresh")
    assertNotNull("the item added during the pull's collection reads survives it", fresh)
    val freshLink = fresh!!.link(TrackerId.BANGUMI)!!
    assertEquals("fresh-remote", freshLink.remoteId)
    assertEquals("the add's initial write was delivered, not dropped", null, freshLink.owed)
    assertEquals("fresh-remote", freshLink.confirmed!!.remoteId)
    // …and the mid-pull edit stands: the hydration merged max(edit 6, remote 5) and kept 6.
    val silent = repository.state().item("silent")!!
    assertEquals("the progress logged during the pull survives its merge", 6, silent.progress)
    // The pull's own work landed on the same item: b1 linked, born confirmed from its entry.
    assertEquals("b1", silent.link(TrackerId.BANGUMI)!!.confirmed!!.remoteId)
  }

  /**
   * The pull's last transaction merges the final drain's outcome onto the state it reads at commit
   * time, keeping a link's owed write only where the database's own still matches the one the drain
   * started from. Nothing was owed when rule14 committed — the hydration merged exactly its
   * confirmed entry — so this test queues a `+1` in the gap between rule14's save and the drain's
   * save: the log task is dispatched behind the pull's continuation and its transaction commits
   * while the pull is between its two transactions, before the drain's transaction reads the state.
   * The drain's merge must keep that queued write — the started-from comparison treats an unchanged
   * null as "take the drain's answer" and a changed one as "the database's own stands" — otherwise
   * the tracker is never sent the log (rule 2) and its queued drain finds nothing owed.
   */
  @Test
  fun aWriteQueuedBetweenTheRule14SaveAndTheFinalDrainSaveSurvivesThePull() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi =
      GatedTracker(
        FakeTracker(
          TrackerId.BANGUMI,
          collectionEntries =
            listOf(
              RemoteEntry(
                "b1",
                Status.CURRENT,
                progress = 5,
                updatedAt = NOW.plusSeconds(60),
                title = "Silent Target",
                total = 12,
              ),
            ),
        ),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.BANGUMI to bangumi), tokens)
    // The item the collection read will auto-link: hydration merges max(2, remote 5) = 5, born
    // confirmed at 5 — rule 9 owes nothing, so nothing is owed when rule14's save commits.
    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(
          listOf(
            ItemEntity(
              id = "silent",
              title = "Silent Target",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 2,
              total = 12,
              statusChangedAt = NOW,
              titles = Titles(original = "Silent Target"),
            ),
          ),
        )
    }

    val pull = launch { repository.pull(NOW.plusSeconds(120)) }
    bangumi.entered.await()
    // Let rule14's reads answer and its transaction commit; the pull now sits between its two
    // transactions. The log task queued after the pull's continuation reaches the free write
    // transaction first, so the +1 commits inside the gap, before the drain's transaction reads.
    bangumi.release.complete(Unit)
    launch { repository.log("silent", progress = 6) }
    pull.join()

    val silent = repository.state().item("silent")!!
    assertEquals("the progress logged between the pull's saves survives it", 6, silent.progress)
    val owed = silent.link(TrackerId.BANGUMI)!!.owed
    assertNotNull(
      "the write queued between the pull's rule14 save and its drain save survives",
      owed,
    )
    assertEquals("the surviving write is the log's own target", 6, owed!!.progress)
    assertEquals(Status.CURRENT, owed.status)
  }
}
