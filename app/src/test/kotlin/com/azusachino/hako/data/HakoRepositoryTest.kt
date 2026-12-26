package com.azusachino.hako.data

import android.content.Context
import androidx.room3.withWriteTransaction
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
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
 * The persistence contract: everything the engine can hold survives a save and a load, including
 * rule 2's exact owed write, rule 10's failure and backoff, rule 9's confirmation and rule 11's
 * missing flag.
 */
@RunWith(RobolectricTestRunner::class)
class HakoRepositoryTest {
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

  private fun everyFieldSet(): SyncState {
    val anilistRemote =
      RemoteEntry("remote-anilist", Status.PLANNING, progress = null, updatedAt = NOW)
    return SyncState(
      items =
        listOf(
          Item(
            id = "a1",
            kind = Kind.ANIME,
            status = Status.CURRENT,
            progress = 5,
            total = 12,
            statusChangedAt = NOW,
            links =
              listOf(
                Link(
                  tracker = TrackerId.BANGUMI,
                  remoteId = "remote-bangumi",
                  offset = 2,
                  confirmed =
                    RemoteEntry("remote-bangumi", Status.CURRENT, progress = 4, updatedAt = NOW),
                  owed =
                    OwedWrite(
                      status = Status.COMPLETED,
                      progress = 5,
                      exact = true,
                      attempts = 3,
                      dueAt = NOW.plusSeconds(50),
                      failure = TrackerFailure.Rejected("400 bad request"),
                    ),
                  missing = false,
                ),
                Link(
                  tracker = TrackerId.ANILIST,
                  remoteId = "remote-anilist",
                  offset = 0,
                  confirmed = anilistRemote,
                  owed = null,
                  missing = true,
                ),
              ),
          ),
          Item(
            id = "b1",
            kind = Kind.BOOK,
            status = Status.PAUSED,
            progress = 0,
            total = null,
            statusChangedAt = NOW.plusSeconds(3600),
            links =
              listOf(
                Link(
                  tracker = TrackerId.HARDCOVER,
                  remoteId = "remote-hardcover",
                  offset = 0,
                  confirmed = null,
                  owed =
                    OwedWrite(
                      status = Status.PAUSED,
                      progress = 40,
                      exact = false,
                      attempts = 2,
                      dueAt = NOW.plusSeconds(600),
                      failure = TrackerFailure.RateLimited(90.seconds),
                    ),
                  missing = false,
                ),
              ),
          ),
          Item(
            id = "c1",
            kind = Kind.MANGA,
            status = Status.DROPPED,
            progress = 3,
            total = 30,
            statusChangedAt = NOW,
            links =
              listOf(
                Link(
                  tracker = TrackerId.ANILIST,
                  remoteId = "remote-anilist-2",
                  offset = 0,
                  confirmed = null,
                  owed =
                    OwedWrite(
                      status = Status.DROPPED,
                      progress = 3,
                      exact = false,
                      attempts = 4,
                      dueAt = null,
                      failure = TrackerFailure.Transient,
                    ),
                  missing = false,
                ),
              ),
          ),
        ),
      signedOut = setOf(TrackerId.BANGUMI),
    )
  }

  @Test
  fun syncStateRoundTripsEveryField() = runTest {
    val repository = newRepository(database, scheduler)
    val before = everyFieldSet()

    val after = repository.save(before)

    assertEquals(before, after)
    assertEquals(before, repository.state())
  }

  /** AC-12 and AC-14: the list the UI reads is the stored items, links and owed writes. */
  @Test
  fun itemsAreExposedAsAFlow() = runTest {
    val repository = newRepository(database, scheduler)
    val before = everyFieldSet()

    repository.save(before)

    assertEquals(before.items, repository.items().first())
  }

  /** AC-5 to AC-8: a new item and its confirmed links survive as one stored state. */
  @Test
  fun anAddedItemAndItsLinksArePersisted() = runTest {
    val repository = newRepository(database, scheduler)
    val confirmed = RemoteEntry("remote-bangumi", Status.CURRENT, progress = 4, updatedAt = NOW)

    val added =
      repository.addItem(
        itemId = "a1",
        title = "Test Title",
        kind = Kind.ANIME,
        status = Status.CURRENT,
        total = 12,
        links =
          listOf(
            Link(tracker = TrackerId.BANGUMI, remoteId = "remote-bangumi", confirmed = confirmed),
            Link(tracker = TrackerId.ANILIST, remoteId = "remote-anilist"),
          ),
        now = NOW,
      )

    assertEquals(2, added.links.size)
    val stored = repository.state().item("a1")!!
    assertEquals(Kind.ANIME, stored.kind)
    assertEquals(Status.CURRENT, stored.status)
    assertEquals(12, stored.total)
    assertEquals(
      setOf(TrackerId.BANGUMI, TrackerId.ANILIST),
      stored.links.map { it.tracker }.toSet(),
    )
    assertEquals(TrackerId.BANGUMI, stored.links.first().tracker)
    assertEquals(confirmed, stored.link(TrackerId.BANGUMI)!!.confirmed)
    // Rule 2 (AC-61): the confirmed entry (CURRENT, 4) differs from the add's target (CURRENT, 0),
    // so the add owes the initial write; the ANILIST link nothing is known for owes one outright.
    assertEquals(
      OwedWrite(status = Status.CURRENT, progress = 0),
      stored.link(TrackerId.BANGUMI)!!.owed,
    )
    assertEquals(
      OwedWrite(status = Status.CURRENT, progress = 0),
      stored.link(TrackerId.ANILIST)!!.owed,
    )
    assertEquals(before(), repository.items().first().single())
  }

  /**
   * AC-58 and Rule 14's guard 4: the cover, names and ISBN an add learned are app-owned data on the
   * item, read back through `library()` on a 0-link item, and initial-only — a repeat add that
   * learns none keeps the stored ones, exactly as it keeps the progress (AC-61).
   */
  @Test
  fun anAddedItemsCoverTitlesAndIsbnAreStoredAndARepeatAddWithoutThemKeepsThem() = runTest {
    val repository = newRepository(database, scheduler)

    repository.addItem(
      itemId = "b1",
      title = "Test Book",
      kind = Kind.BOOK,
      status = Status.PLANNING,
      total = null,
      links = emptyList(),
      isbn = "978-4-04-100000-0",
      coverUrl = "https://example.test/b1.jpg",
      titles = Titles(original = "テストブック", localized = "Test Book"),
      now = NOW,
    )

    val stored = repository.library().first().item("b1")!!
    assertTrue(stored.links.isEmpty())
    assertEquals("https://example.test/b1.jpg", stored.coverUrl)
    assertEquals(Titles(original = "テストブック", localized = "Test Book"), stored.titles)
    assertEquals("978-4-04-100000-0", stored.isbn)

    repository.addItem(
      itemId = "b1",
      title = "Test Book",
      kind = Kind.BOOK,
      status = Status.CURRENT,
      total = null,
      links = emptyList(),
      now = NOW.plusSeconds(60),
    )

    val kept = repository.library().first().item("b1")!!
    assertEquals("https://example.test/b1.jpg", kept.coverUrl)
    assertEquals(Titles(original = "テストブック", localized = "Test Book"), kept.titles)
    assertEquals("978-4-04-100000-0", kept.isbn)
  }

  /**
   * AC-10 and rule 2: +1 replaces the owed write of *every* link, and the drain that will send them
   * is queued behind it — while the item itself already carries the new progress (rule 1).
   */
  @Test
  fun incrementOwesTheNewProgressToEveryLinkAndQueuesADrain() = runTest {
    val repository = newRepository(database, scheduler)
    repository.addItem(
      itemId = "a1",
      title = "Test Title",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      // Born confirmed at the add's target (rule 2), so the increment's writes are the only ones.
      links =
        listOf(
          Link(
            TrackerId.BANGUMI,
            "remote-bangumi",
            confirmed =
              RemoteEntry("remote-bangumi", Status.CURRENT, progress = 0, updatedAt = NOW),
          ),
          Link(
            TrackerId.ANILIST,
            "remote-anilist",
            confirmed =
              RemoteEntry("remote-anilist", Status.CURRENT, progress = 0, updatedAt = NOW),
          ),
        ),
      now = NOW,
    )

    repository.increment("a1")

    val item = repository.state().item("a1")!!
    assertEquals(1, item.progress)
    assertEquals(2, item.links.size)
    for (link in item.links) {
      assertEquals(Status.CURRENT, link.owed?.status)
      assertEquals(1, link.owed?.progress)
      assertFalse(link.owed!!.exact)
    }
    assertEquals(listOf(Duration.ZERO), scheduler.drains)
  }

  /** AC-10: a status change owes the new status and the item's progress to every link. */
  @Test
  fun aStatusChangeOwesTheNewStatusToEveryLink() = runTest {
    val repository = newRepository(database, scheduler)
    repository.addItem(
      itemId = "a1",
      title = "Test Title",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      // Born confirmed at the add's target (rule 2), so the status change's writes are the only
      // ones.
      links =
        listOf(
          Link(
            TrackerId.BANGUMI,
            "remote-bangumi",
            confirmed =
              RemoteEntry("remote-bangumi", Status.CURRENT, progress = 0, updatedAt = NOW),
          ),
          Link(
            TrackerId.ANILIST,
            "remote-anilist",
            confirmed =
              RemoteEntry("remote-anilist", Status.CURRENT, progress = 0, updatedAt = NOW),
          ),
        ),
      now = NOW,
    )

    repository.log("a1", status = Status.PAUSED)

    val item = repository.state().item("a1")!!
    assertEquals(Status.PAUSED, item.status)
    for (link in item.links) {
      assertEquals(Status.PAUSED, link.owed?.status)
      assertEquals(0, link.owed?.progress)
    }
    assertEquals(1, scheduler.drains.size)
  }

  /**
   * AC-10 and rule 4: *correct progress* owes the exact value — here lower than what is stored — to
   * every link, and its `exact` flag is what lets the drain write it down.
   */
  @Test
  fun correctProgressOwesTheExactValueToEveryLink() = runTest {
    val repository = newRepository(database, scheduler)
    repository.addItem(
      itemId = "a1",
      title = "Test Title",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links =
        listOf(
          Link(TrackerId.BANGUMI, "remote-bangumi"),
          Link(TrackerId.ANILIST, "remote-anilist"),
        ),
      now = NOW,
    )
    repository.increment("a1")
    repository.increment("a1")

    repository.log("a1", progress = 1, exact = true)

    val item = repository.state().item("a1")!!
    assertEquals(1, item.progress)
    assertEquals(Status.CURRENT, item.status)
    for (link in item.links) {
      assertEquals(1, link.owed?.progress)
      assertTrue(link.owed!!.exact)
    }
  }

  /** AC-11 and rule 5: +1 that reaches the known total completes the item. */
  @Test
  fun incrementToTheKnownTotalCompletesTheItem() = runTest {
    val repository = newRepository(database, scheduler)
    repository.addItem(
      itemId = "a1",
      title = "Test Title",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(TrackerId.BANGUMI, "remote-bangumi")),
      now = NOW,
    )
    repository.log("a1", progress = 11, exact = false)

    repository.increment("a1")

    val item = repository.state().item("a1")!!
    assertEquals(12, item.progress)
    assertEquals(Status.COMPLETED, item.status)
    assertEquals(Status.COMPLETED, item.link(TrackerId.BANGUMI)!!.owed?.status)
    assertTrue(repository.library().first().inProgress().isEmpty())
  }

  /**
   * AC-9: the title is the app's own row data, so it has to survive every engine write — a log, a
   * drain or a pull each rewrite the item row from a state that carries no title.
   */
  @Test
  fun aTitleSurvivesTheEngineWritesThatRewriteTheItem() = runTest {
    val repository = newRepository(database, scheduler)
    repository.addItem(
      itemId = "a1",
      title = "Test Title",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(TrackerId.BANGUMI, "remote-bangumi")),
      now = NOW,
    )

    repository.increment("a1")

    assertEquals("Test Title", repository.library().first().title("a1"))
  }

  /** AC-12: the read model pairs each link with its state, including rule 10's signed-out flag. */
  @Test
  fun theLibraryPairsEveryLinkWithItsSyncState() = runTest {
    val repository = newRepository(database, scheduler)
    repository.addItem(
      itemId = "a1",
      title = "Test Title",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links =
        listOf(
          Link(TrackerId.BANGUMI, "remote-bangumi"),
          Link(TrackerId.ANILIST, "remote-anilist", missing = true),
        ),
      now = NOW,
    )
    repository.save(repository.state().copy(signedOut = setOf(TrackerId.BANGUMI)))

    val trackers = repository.library().first().trackers(repository.state().item("a1")!!)

    assertEquals(listOf(TrackerId.BANGUMI, TrackerId.ANILIST), trackers.map { it.tracker })
    assertEquals(LinkSync.SignedOut, trackers.first().state)
    assertEquals(LinkSync.Missing, trackers.last().state)
  }

  private fun before(): Item =
    Item(
      id = "a1",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      progress = 0,
      total = 12,
      statusChangedAt = NOW,
      links =
        listOf(
          Link(
            tracker = TrackerId.BANGUMI,
            remoteId = "remote-bangumi",
            confirmed =
              RemoteEntry("remote-bangumi", Status.CURRENT, progress = 4, updatedAt = NOW),
            owed = OwedWrite(status = Status.CURRENT, progress = 0),
          ),
          Link(
            tracker = TrackerId.ANILIST,
            remoteId = "remote-anilist",
            owed = OwedWrite(status = Status.CURRENT, progress = 0),
          ),
        ),
    )

  /**
   * Rule 10 and the signed-out requirement: a 401 marks the tracker signed out in storage and keeps
   * the owed write, so nothing is lost while the owner signs in again.
   */
  @Test
  fun unauthorizedMarksTheTrackerSignedOutAndKeepsItsOwedWrites() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        entry = RemoteEntry("remote-bangumi", Status.PLANNING, progress = 0, updatedAt = NOW),
        writeResult = TrackerResult.Failed(TrackerFailure.Unauthorized),
      )
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.BANGUMI to bangumi),
        tokens = tokens,
      )
    repository.save(
      SyncState(
        items =
          listOf(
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
                    owed = OwedWrite(status = Status.CURRENT, progress = 4),
                  ),
                ),
            ),
          ),
      ),
    )

    val drained = repository.drain()
    val stored = repository.state()

    assertEquals(drained, stored)
    assertTrue(stored.signedOut.contains(TrackerId.BANGUMI))
    val link = stored.item("a1")!!.link(TrackerId.BANGUMI)!!
    assertEquals(4, link.owed!!.progress)
    assertEquals(TrackerFailure.Unauthorized, link.owed!!.failure)
    assertNull(link.owed!!.dueAt)
  }

  /**
   * AC-74: a sync write of an item does not clear its cover, titles or `updatedAt` — the app-owned
   * columns [HakoDao.save] reads back before it rewrites the row — and `updatedAt` follows the
   * change instead: kept while status and progress stand, the engine's stamp when a log action
   * moves either, never below what was stored.
   */
  @Test
  fun aSyncWritePreservesTheAppOwnedColumnsAndBumpsUpdatedAtOnlyOnChange() = runTest {
    val repository = newRepository(database, scheduler)
    val edited = NOW.plusSeconds(600)
    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(
          listOf(
            ItemEntity(
              id = "owned",
              title = "Stored Title",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 4,
              total = 12,
              statusChangedAt = NOW,
              coverUrl = "https://example.test/cover.jpg",
              titles = Titles(original = "Original", localized = "Localized"),
              isbn = "9784000000000",
              updatedAt = edited,
            ),
          ),
        )
    }

    // A sync write that changes neither status nor progress: nothing app-owned moves.
    repository.save(
      SyncState(
        items =
          listOf(
            Item(
              id = "owned",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 4,
              total = 12,
              statusChangedAt = NOW,
              links =
                listOf(
                  Link(
                    tracker = TrackerId.ANILIST,
                    remoteId = "21",
                    owed = OwedWrite(status = Status.CURRENT, progress = 5),
                  ),
                ),
            ),
          ),
      ),
    )

    val untouched = database.hakoDao().items().single()
    assertEquals("Stored Title", untouched.title)
    assertEquals("https://example.test/cover.jpg", untouched.coverUrl)
    assertEquals(Titles(original = "Original", localized = "Localized"), untouched.titles)
    assertEquals("9784000000000", untouched.isbn)
    assertEquals(edited, untouched.updatedAt)
    assertEquals(1, database.hakoDao().links().size)

    // A log action that advances the progress takes the engine's stamped `updatedAt` with it —
    // and never below what was stored — while everything app-owned still stands.
    repository.increment("owned")

    val advanced = database.hakoDao().items().single()
    assertEquals(5, advanced.progress)
    assertEquals("the bump never regresses below the stored value", edited, advanced.updatedAt)
    assertEquals("Stored Title", advanced.title)
    assertEquals("https://example.test/cover.jpg", advanced.coverUrl)
    assertEquals("9784000000000", advanced.isbn)
  }

  /**
   * AC-58: a pull that advances progress stamps `updatedAt` with the pull's own instant — an entry
   * older than the item's last edit still moves `updatedAt` forward, because the change lands at
   * the pull. The clock-less `SyncDriver.pull` overload stamped the merge with the newest *entry*
   * time instead, so this change kept the `updatedAt` the item already had.
   */
  @Test
  fun aPullThatAdvancesProgressStampsUpdatedAtWithThePullsInstant() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "token-anilist")
    // The tracker holds progress 7, stamped an hour *before* the owner's last local edit.
    val anilist =
      FakeTracker(
        TrackerId.ANILIST,
        entry = RemoteEntry("1", Status.CURRENT, progress = 7, updatedAt = NOW.minusSeconds(3600)),
      )
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.ANILIST to anilist),
        tokens = tokens,
      )
    repository.addItem(
      itemId = "pulled",
      title = "Pulled",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(tracker = TrackerId.ANILIST, remoteId = "1")),
    )
    // The owner's last edit: progress 3 at `now`, newer than the entry above.
    repository.log("pulled", progress = 3)

    // The pull runs two hours after that edit; rule 6 adopts the remote 7.
    repository.pull(NOW.plusSeconds(7200))

    val item = database.hakoDao().items().single()
    assertEquals(7, item.progress)
    assertEquals(
      "the change lands at the pull, whatever the entry's own age",
      NOW.plusSeconds(7200),
      item.updatedAt,
    )
  }

  /**
   * Rule 10 and AC-37: a write waiting out an hour's backoff goes out with the next pull, so *Sync
   * now* sends what is owed instead of leaving it for its timer.
   */
  @Test
  fun aPullSendsAWriteThatStillWaitsOutItsBackoff() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "token-anilist")
    val held = RemoteEntry("1", Status.CURRENT, progress = 3, updatedAt = NOW)
    val anilist = FakeTracker(TrackerId.ANILIST, entry = held)
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.ANILIST to anilist),
        tokens = tokens,
      )
    val waiting =
      OwedWrite(
        status = Status.CURRENT,
        progress = 4,
        attempts = 4,
        dueAt = NOW.plusSeconds(3600),
        failure = TrackerFailure.Transient,
      )
    repository.save(
      SyncState(
        items =
          listOf(
            Item(
              id = "waiting",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 4,
              total = 12,
              statusChangedAt = NOW,
              links = listOf(Link(TrackerId.ANILIST, "1", confirmed = held, owed = waiting)),
            ),
          ),
      ),
    )
    // The timer's own drain leaves it alone, which is what made the manual sync look stuck.
    repository.drain(NOW)
    assertTrue(anilist.writes.isEmpty())

    val after = repository.pull(NOW)

    assertEquals(listOf(4), anilist.writes.map { it.third })
    assertNull(after.item("waiting")!!.link(TrackerId.ANILIST)!!.owed)
  }

  /**
   * AC-61: an add is one step — the item, rule 2's initial write for a link whose remote differs,
   * and the drain enqueued behind it — and appends its one `LOCAL` activity row (rule 13).
   */
  @Test
  fun anAddOwesTheInitialWriteWhenTheRemoteDiffersAndEnqueuesTheDrain() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "token-anilist")
    // The tracker still has the entry at PLANNING 0, while the owner adds it as CURRENT.
    val anilist =
      FakeTracker(
        TrackerId.ANILIST,
        entry = RemoteEntry("21", Status.PLANNING, progress = 0, updatedAt = NOW),
      )
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.ANILIST to anilist),
        tokens = tokens,
      )

    val item =
      repository.addItem(
        itemId = "added",
        title = "Added Work",
        kind = Kind.ANIME,
        status = Status.CURRENT,
        total = 12,
        links = listOf(Link(tracker = TrackerId.ANILIST, remoteId = "21")),
      )

    val link = item.link(TrackerId.ANILIST)!!
    assertEquals("the initial write the differing remote owes", Status.CURRENT, link.owed!!.status)
    assertEquals(0, link.owed!!.progress)
    assertEquals(1, scheduler.drains.size)
    assertEquals(1, database.hakoDao().activityLog().size)
  }

  /** AC-61: a repeat add on an already-tracked item updates in place and appends no new row. */
  @Test
  fun aRepeatAddOnAnAlreadyTrackedItemUpdatesInPlace() = runTest {
    val repository = newRepository(database, scheduler)
    val links = listOf(Link(tracker = TrackerId.ANILIST, remoteId = "21"))
    repository.addItem("dup", "Same Work", Kind.ANIME, Status.CURRENT, 12, links)
    val rowsAfterFirstAdd = database.hakoDao().activityLog().size
    assertEquals(1, rowsAfterFirstAdd)

    val again = repository.addItem("dup", "Same Work", Kind.ANIME, Status.CURRENT, 12, links)

    assertEquals("dup", again.id)
    assertEquals(1, repository.state().items.size)
    assertEquals("Same Work", database.hakoDao().items().single().title)
    assertEquals(
      "one add, one row; the repeat appends nothing",
      1,
      database.hakoDao().activityLog().size,
    )
  }

  /**
   * AC-61's idempotence: a repeat add that omits the initial progress — Add to Collection on an
   * already-tracked work — leaves an already-progressed item's progress alone and appends no row;
   * Mark Finished on the same item still sets `progress = total ?: 0` in place.
   */
  @Test
  fun aRepeatAddWithoutAnExplicitProgressKeepsTheProgressAndMarkFinishedStillSetsIt() = runTest {
    val repository = newRepository(database, scheduler)
    val links = listOf(Link(tracker = TrackerId.ANILIST, remoteId = "21"))
    repository.addItem("dup", "Same Work", Kind.ANIME, Status.CURRENT, 12, links)
    repository.log("dup", progress = 5)
    val rowsAfterProgress = database.hakoDao().activityLog().size

    val again = repository.addItem("dup", "Same Work", Kind.ANIME, Status.CURRENT, 12, links)

    assertEquals("dup", again.id)
    assertEquals("the repeat leaves the progress alone", 5, again.progress)
    assertEquals(
      "a repeat that changes nothing appends no row",
      rowsAfterProgress,
      database.hakoDao().activityLog().size,
    )

    val finished =
      repository.addItem(
        itemId = "dup",
        title = "Same Work",
        kind = Kind.ANIME,
        status = Status.COMPLETED,
        total = 12,
        links = links,
        progress = 12,
      )
    assertEquals("Mark Finished sets the total in place", 12, finished.progress)
    assertEquals(Status.COMPLETED, finished.status)
    assertEquals(
      "the finish appends its one row",
      rowsAfterProgress + 1,
      database.hakoDao().activityLog().size,
    )
  }

  /**
   * US-2's *Mark Finished*: the add carries the initial progress, so a finished add is born
   * `COMPLETED` at `total` (rule 5's direction already agrees), and on an already-tracked item the
   * same add moves status and progress in place with no second item and no second row.
   */
  @Test
  fun aFinishedAddIsBornCompletedAtItsTotalAndUpdatesInPlaceOnAnAlreadyTrackedItem() = runTest {
    val repository = newRepository(database, scheduler)
    val links = listOf(Link(tracker = TrackerId.ANILIST, remoteId = "21"))

    val fresh =
      repository.addItem(
        itemId = "finished",
        title = "Finished Work",
        kind = Kind.ANIME,
        status = Status.COMPLETED,
        total = 12,
        links = links,
        progress = 12,
      )
    assertEquals("a finished add is born at its total, not at zero", 12, fresh.progress)
    assertEquals(Status.COMPLETED, fresh.status)

    val repeat =
      repository.addItem(
        itemId = "finished",
        title = "Finished Work",
        kind = Kind.ANIME,
        status = Status.COMPLETED,
        total = 12,
        links = links,
        progress = 12,
      )
    assertEquals("the repeat is the same item in place", "finished", repeat.id)
    assertEquals(12, repeat.progress)
    assertEquals(1, repository.state().items.size)
    assertEquals("the repeat appends no new row", 1, database.hakoDao().activityLog().size)

    // Mark Finished on an already-tracked item that is mid-way: it moves in place, once.
    repository.addItem(
      itemId = "midway",
      title = "Midway Work",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = emptyList(),
    )
    val rowsBefore = database.hakoDao().activityLog().size
    val finished =
      repository.addItem(
        itemId = "midway",
        title = "Midway Work",
        kind = Kind.ANIME,
        status = Status.COMPLETED,
        total = 12,
        links = emptyList(),
        progress = 12,
      )
    assertEquals("midway", finished.id)
    assertEquals("the finish moves the progress in place", 12, finished.progress)
    assertEquals(Status.COMPLETED, finished.status)
    assertEquals(
      "the in-place finish appends its one row",
      rowsBefore + 1,
      database.hakoDao().activityLog().size,
    )
    assertEquals(2, repository.state().items.size)
  }
}
