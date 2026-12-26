package com.azusachino.hako.data

import android.content.Context
import androidx.room3.withWriteTransaction
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Rule 14 as the pull wires it (AC-68): the collections a pull reads run through `:core`'s
 * `AutoMerge` — an entry passing all six guards links onto its one matching item and merges
 * silently, with **zero** activity rows (rule 13); an entry failing any guard persists in `inbox`
 * with its cover and titles (AC-69).
 */
@RunWith(RobolectricTestRunner::class)
class Rule14PullTest {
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
   * One pull, three answers: `b1` matches the owner's item by exact normalized title with a
   * compatible total and auto-links, adopting the tracker's ahead progress and fanning the merge
   * out onto the item's other tracker — silently, whatever the advance; `b2` matches nothing, so
   * the owner's auto-import founds its own item from the entry — linked born confirmed, owing the
   * tracker it came from nothing — and the inbox stays empty, because nothing is ambiguous.
   */
  @Test
  fun aPullAutoLinksThePassingEntrySilentlyAndCreatesTheUnmatchedOne() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "token-anilist")
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    // The item's AniList link sits behind at 2, so the hydration's rules 6–8 merge has a target
    // to fan out onto; the Bangumi slot is free, which is what guard 2 reads.
    val anilist =
      FakeTracker(
        TrackerId.ANILIST,
        entry = RemoteEntry("a1", Status.CURRENT, progress = 2, updatedAt = NOW),
        // The tracker's own collection carries only its own entry, which is already a link.
        collectionEntries =
          listOf(RemoteEntry("a1", Status.CURRENT, progress = 2, updatedAt = NOW)),
      )
    val bangumi =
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
              coverUrl = "https://example.test/b1.jpg",
              titles = Titles(original = "Silent Target", romaji = "Silent Target"),
              total = 12,
            ),
            RemoteEntry(
              "b2",
              Status.PLANNING,
              progress = 0,
              updatedAt = NOW.plusSeconds(60),
              title = "Brand New Show",
              coverUrl = "https://example.test/b2.jpg",
              titles = Titles(original = "Brand New Show"),
            ),
          ),
      )
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.ANILIST to anilist, TrackerId.BANGUMI to bangumi),
        tokens = tokens,
      )
    // The item is seeded the door a restore uses, because guard 4 reads the app-owned `titles`
    // column, which [HakoDao.save] preserves rather than writes; no activity rows exist yet.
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
      database
        .hakoDao()
        .insertLinks(
          listOf(
            LinkEntity(
              itemId = "silent",
              tracker = TrackerId.ANILIST,
              remoteId = "a1",
              offset = 0,
              missing = false,
              confirmed = RemoteEntry("a1", Status.CURRENT, progress = 2, updatedAt = NOW),
            ),
          ),
        )
    }

    repository.pull(NOW.plusSeconds(120))

    // Guard pass: the entry is a real link, born confirmed, and the merge adopted its ahead
    // progress (rule 6) while owing the tracker it came from nothing (rule 9).
    val item = repository.state().item("silent")!!
    assertEquals(
      setOf(TrackerId.ANILIST, TrackerId.BANGUMI),
      item.links.map { it.tracker }.toSet(),
    )
    val link = item.link(TrackerId.BANGUMI)!!
    assertEquals("b1", link.remoteId)
    assertEquals("b1", link.confirmed!!.remoteId)
    assertNull("rule 9: the tracker already holds the merged state", link.owed)
    assertEquals(5, item.progress)
    // Rules 6–8 fanned the merge out: AniList, behind at 2, was written the merged 5.
    assertEquals(
      listOf(Triple<TrackerId, Status?, Int?>(TrackerId.ANILIST, null, 5)),
      anilist.writes,
    )

    // The unmatched entry founded its own item: the entry's kind, status and progress, linked born
    // confirmed from the entry it came from — rule 9 owes the tracker that holds it nothing, so
    // the source tracker hears nothing at all (no owed write, no drain).
    val founded = repository.state().items.single { it.id != "silent" }
    assertEquals(Kind.ANIME, founded.kind)
    assertEquals(Status.PLANNING, founded.status)
    assertEquals(0, founded.progress)
    assertEquals("https://example.test/b2.jpg", founded.coverUrl)
    assertEquals(Titles(original = "Brand New Show"), founded.titles)
    val foundedLink = founded.link(TrackerId.BANGUMI)!!
    assertEquals("b2", foundedLink.remoteId)
    assertEquals("b2", foundedLink.confirmed!!.remoteId)
    assertNull("rule 9: the entry's own tracker already holds the founded state", foundedLink.owed)
    assertEquals(
      "nothing is owed anywhere, so no write reached either tracker",
      0,
      bangumi.writes.size,
    )
    // Rule 13: a silent hydration and a founded item append zero rows, however far they advance.
    assertEquals(0, database.hakoDao().activityLog().size)
    // Nothing was ambiguous, so the pull asks for no review (AC-69).
    assertEquals(0, repository.inbox().first().size)
    // AC-9 and AC-58: the founded item displays the tracker's stored title at once.
    assertEquals("Brand New Show", repository.library().first().title(founded.id))
  }

  /**
   * AC-58's data answer to the E2E's pre-seeded case: an item the add path created — a plain
   * [HakoRepository.addItem], no seed — stores its own ISBN, and a later pull's entry carrying the
   * same ISBN passes Rule 14's guard 4 on it and auto-links silently. The names differ, so the ISBN
   * is what decides: with both sides carrying one, guard 4 matches on it alone.
   */
  @Test
  fun anAddedItemsIsbnPassesGuardFourOnALaterPullAndAutoLinksSilently() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.HARDCOVER, "token-hardcover")
    val hardcover =
      FakeTracker(
        TrackerId.HARDCOVER,
        collectionEntries =
          listOf(
            RemoteEntry(
              "3002",
              Status.CURRENT,
              progress = 40,
              updatedAt = NOW.plusSeconds(60),
              title = "Under Another Name",
              isbn = "978-4-04-100000-0",
            ),
          ),
      )
    val repository =
      newRepository(database, scheduler, mapOf(TrackerId.HARDCOVER to hardcover), tokens)
    repository.addItem(
      itemId = "item-book",
      title = "A Local Book",
      kind = Kind.BOOK,
      status = Status.PLANNING,
      total = null,
      links = emptyList(),
      isbn = "978-4-04-100000-0",
      now = NOW,
    )

    repository.pull(NOW.plusSeconds(120))

    // Guard pass: the pulled entry linked the added item, born confirmed, owing nothing (rule 9).
    val item = repository.state().item("item-book")!!
    val link = item.link(TrackerId.HARDCOVER)!!
    assertEquals("3002", link.remoteId)
    assertEquals("3002", link.confirmed!!.remoteId)
    assertNull("rule 9: the tracker already holds the pulled state", link.owed)
    assertEquals(40, item.progress)
    // Rule 13: the hydration appends zero rows — the log holds exactly the add's one LOCAL row,
    // and no REMOTE_PULL row; the entry never became triage either (AC-69).
    val rows = database.hakoDao().activityLog()
    assertEquals(1, rows.size)
    assertEquals(ActivitySource.LOCAL, rows.single().source)
    assertEquals(0, repository.inbox().first().size)
  }

  /**
   * The owner's auto-import on the pair it exists for: the same work sits on both trackers' shelves
   * and no local item holds it. The collections are planned Bangumi first, then AniList — so the
   * Bangumi entry founds the item and the AniList entry, planned against what the planning already
   * built, links onto it (guard 4 matches the shared title both ways): one item, two links, the
   * ahead progress adopted, the behind source written once by the fan-out's drain, and the tracker
   * each entry came from owing nothing back to itself. Rule 13 keeps the whole pull silent.
   */
  @Test
  fun aWorkOnBothTrackersEndsAsOneItemWithTwoLinks() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    tokens.save(TrackerId.ANILIST, "token-anilist")
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        collectionEntries =
          listOf(
            RemoteEntry(
              "b1",
              Status.CURRENT,
              progress = 2,
              updatedAt = NOW.plusSeconds(60),
              title = "One Work",
              total = 12,
              titles = Titles(original = "One Work"),
            ),
          ),
      )
    val anilist =
      FakeTracker(
        TrackerId.ANILIST,
        collectionEntries =
          listOf(
            RemoteEntry(
              "a1",
              Status.CURRENT,
              progress = 5,
              updatedAt = NOW.plusSeconds(60),
              title = "One Work",
              total = 12,
              titles = Titles(romaji = "One Work"),
            ),
          ),
      )
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.ANILIST to anilist, TrackerId.BANGUMI to bangumi),
        tokens = tokens,
      )

    repository.pull(NOW.plusSeconds(120))

    // One item, not two: the AniList entry linked onto the item the Bangumi entry founded.
    val items = repository.state().items
    assertEquals(1, items.size)
    val item = items.single()
    assertEquals(setOf(TrackerId.BANGUMI, TrackerId.ANILIST), item.links.map { it.tracker }.toSet())
    assertEquals("b1", item.link(TrackerId.BANGUMI)!!.remoteId)
    assertEquals("a1", item.link(TrackerId.ANILIST)!!.remoteId)
    // Rule 6: the merge adopted the ahead progress; rule 9 owes each source nothing for its own
    // entry — the only owed write is the fan-out onto the behind link, written once.
    assertEquals(5, item.progress)
    assertNull(item.link(TrackerId.ANILIST)!!.owed)
    assertEquals(
      listOf(Triple<TrackerId, Status?, Int?>(TrackerId.BANGUMI, Status.CURRENT, 5)),
      bangumi.writes,
    )
    assertEquals(0, anilist.writes.size)
    // Rule 13: founding and hydrating are silent; nothing is ambiguous, so no review is asked.
    assertEquals(0, database.hakoDao().activityLog().size)
    assertEquals(0, repository.inbox().first().size)
  }

  /**
   * The open inbox rows an older install (or a restore) left behind drain once, by the same rule: a
   * pull whose collection still carries the row's entry founds its item from it — the entry's
   * state, not the stale row's — and the row leaves the inbox. Only the ambiguous stay.
   */
  @Test
  fun anOpenInboxRowDrainsIntoItsCreatedItemOnTheNextPull() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        collectionEntries =
          listOf(
            RemoteEntry(
              "b1",
              Status.CURRENT,
              progress = 7,
              updatedAt = NOW.plusSeconds(60),
              title = "An Old Stray",
              coverUrl = "https://example.test/b1.jpg",
              total = 12,
              titles = Titles(original = "An Old Stray"),
            ),
          ),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.BANGUMI to bangumi), tokens)
    // The row a pull left open before the owner's auto-import, with what that pull read then.
    database.withWriteTransaction {
      database
        .hakoDao()
        .insertInbox(
          listOf(
            InboxEntity(
              tracker = TrackerId.BANGUMI,
              remoteId = "b1",
              title = "An Old Stray",
              kind = Kind.ANIME,
              status = Status.PLANNING,
              progress = 0,
              updatedAt = NOW,
              ignored = false,
            ),
          ),
        )
    }

    repository.pull(NOW.plusSeconds(120))

    // The row drained into the item the entry founds — the entry's own state, cover and names.
    assertEquals(0, repository.inbox().first().size)
    val founded = repository.state().items.single()
    assertEquals(Kind.ANIME, founded.kind)
    assertEquals(Status.CURRENT, founded.status)
    assertEquals(7, founded.progress)
    assertEquals(12, founded.total)
    assertEquals("https://example.test/b1.jpg", founded.coverUrl)
    assertEquals("b1", founded.link(TrackerId.BANGUMI)!!.remoteId)
    assertNull(
      "rule 9: the source tracker already holds the founded state",
      founded.link(TrackerId.BANGUMI)!!.owed,
    )
    assertEquals("An Old Stray", repository.library().first().title(founded.id))
    assertEquals(0, database.hakoDao().activityLog().size)
  }

  /**
   * Guard 3 through the wiring: an entry the owner ignored never auto-links, even once a matching
   * item exists for it — the pull keeps it triaged and the row stays marked.
   */
  @Test
  fun anIgnoredEntryNeverAutoLinksOnALaterPull() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi =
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
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.BANGUMI to bangumi), tokens)
    // The ignored row, as a restore or an older install carries it.
    database.withWriteTransaction {
      database
        .hakoDao()
        .insertInbox(
          listOf(
            InboxEntity(
              tracker = TrackerId.BANGUMI,
              remoteId = "b1",
              title = "Silent Target",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 5,
              updatedAt = NOW,
              ignored = true,
            ),
          ),
        )
    }

    // The owner has exactly the title the entry names — every other guard now holds.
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

    repository.pull(NOW.plusSeconds(120))

    // Guard 3 wins: the entry stays triage, the item stays unlinked, the row stays ignored — and
    // nothing is founded for it either, though the create branch is exactly what it would pass.
    assertTrue(repository.state().item("silent")!!.links.isEmpty())
    assertEquals(1, repository.state().items.size)
    assertEquals(0, repository.inbox().first().size)
    val row = database.hakoDao().inbox().single()
    assertEquals("b1", row.remoteId)
    assertTrue(row.ignored)
    assertEquals(0, database.hakoDao().activityLog().size)
  }

  /**
   * AC-22 and AC-69 on the other collection it names: two Hardcover shelf rows matching the same
   * book item are the ambiguity the owner's auto-import still leaves to triage (guard 6 — the batch
   * carries one work twice), each row landing with its own title, and `Link to…` places the chosen
   * one on the book item the same way it always has.
   */
  @Test
  fun aHardcoverPullInboxesTheEntriesNoRuleCanPlace() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.HARDCOVER, "token-hardcover")
    val hardcover =
      FakeTracker(
        TrackerId.HARDCOVER,
        collectionEntries =
          listOf(
            RemoteEntry(
              "3002",
              Status.CURRENT,
              progress = 40,
              updatedAt = NOW.plusSeconds(60),
              title = "A Shelf Book",
            ),
            RemoteEntry(
              "3003",
              Status.PLANNING,
              progress = 0,
              updatedAt = NOW.plusSeconds(60),
              title = "A Shelf Book",
            ),
          ),
      )
    val repository =
      newRepository(database, scheduler, mapOf(TrackerId.HARDCOVER to hardcover), tokens)
    repository.addItem(
      itemId = "item-book",
      title = "Already Tracked",
      kind = Kind.BOOK,
      status = Status.CURRENT,
      total = null,
      // Linked on Bangumi, so the item's Hardcover slot is free for the pulled entries (AC-8).
      links = listOf(Link(TrackerId.BANGUMI, "3001")),
    )

    repository.pull(NOW.plusSeconds(120))

    // Both entries match the same one item, so neither links and neither founds: they are triage.
    val open = repository.inbox().first()
    assertEquals(listOf("3002", "3003"), open.map { it.remoteId })
    assertEquals(listOf(TrackerId.HARDCOVER, TrackerId.HARDCOVER), open.map { it.tracker })
    assertEquals("A Shelf Book", open.first().label)
    assertEquals(listOf(Kind.BOOK, Kind.BOOK), open.map { it.kind })

    val linked = repository.linkInboxEntry(TrackerId.HARDCOVER, "3002", "item-book")

    assertEquals(setOf("3001", "3002"), linked!!.links.map { it.remoteId }.toSet())
    assertEquals(
      setOf(TrackerId.BANGUMI, TrackerId.HARDCOVER),
      linked.links.map { it.tracker }.toSet(),
    )
    // The placed entry's row went; its twin — still one work twice — waits for the owner.
    assertEquals(listOf("3003"), repository.inbox().first().map { it.remoteId })
  }

  /**
   * AC-58's import rule, founded half: an item the pull founds is born at its entry's own time —
   * both stamps — not at the pull's instant, so the shelf reads by the tracker's own update.
   */
  @Test
  fun aFoundedItemIsBornAtItsEntrysOwnTime() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        collectionEntries =
          listOf(
            RemoteEntry(
              "b1",
              Status.PLANNING,
              progress = 0,
              updatedAt = NOW.plusSeconds(60),
              title = "Born Late",
              titles = Titles(original = "Born Late"),
            ),
          ),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.BANGUMI to bangumi), tokens)

    // The pull runs a full step after the entry's own last update.
    repository.pull(NOW.plusSeconds(120))

    val founded = repository.state().items.single()
    assertEquals("the entry's own time, not the pull's", NOW.plusSeconds(60), founded.updatedAt)
    assertEquals(NOW.plusSeconds(60), founded.statusChangedAt)
  }

  /**
   * AC-58's import rule, linked half: an entry the pull links onto an existing item stamps the item
   * with the entry's own time — `updatedAt` by the link rule, `statusChangedAt` by rule 7's
   * adoption of the entry's newer status — instead of the pull's instant. The entry agrees with
   * what the item already holds, so rule 9 owes nothing anywhere and the pull is quiet: only the
   * link and its stamp happen.
   */
  @Test
  fun aLinkedItemIsStampedWithTheEntrysOwnTime() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "token-anilist")
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val anilist =
      FakeTracker(
        TrackerId.ANILIST,
        entry = RemoteEntry("a1", Status.CURRENT, progress = 5, updatedAt = NOW),
        collectionEntries =
          listOf(RemoteEntry("a1", Status.CURRENT, progress = 5, updatedAt = NOW)),
      )
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        collectionEntries =
          listOf(
            RemoteEntry(
              "b1",
              Status.CURRENT,
              progress = 5,
              updatedAt = NOW.plusSeconds(60),
              title = "Stamped Target",
              titles = Titles(original = "Stamped Target"),
              total = 12,
            ),
          ),
      )
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.ANILIST to anilist, TrackerId.BANGUMI to bangumi),
        tokens = tokens,
      )
    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(
          listOf(
            ItemEntity(
              id = "silent",
              title = "Stamped Target",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 5,
              total = 12,
              statusChangedAt = NOW,
              titles = Titles(original = "Stamped Target"),
            ),
          ),
        )
      database
        .hakoDao()
        .insertLinks(
          listOf(
            LinkEntity(
              itemId = "silent",
              tracker = TrackerId.ANILIST,
              remoteId = "a1",
              offset = 0,
              missing = false,
              confirmed = RemoteEntry("a1", Status.CURRENT, progress = 5, updatedAt = NOW),
            ),
          ),
        )
    }

    // The pull runs a full step after the entry's own last update.
    repository.pull(NOW.plusSeconds(120))

    val item = repository.state().item("silent")!!
    assertEquals("the entry's own time, not the pull's", NOW.plusSeconds(60), item.updatedAt)
    assertEquals(
      "rule 7 moved it with the adopted status",
      NOW.plusSeconds(60),
      item.statusChangedAt,
    )
    // The quiet pull's other half: nothing was owed anywhere, so no write reached a tracker.
    assertEquals(0, anilist.writes.size)
    assertEquals(0, bangumi.writes.size)
  }

  /**
   * AC-58's import rule, several entries: the item founded by the Bangumi entry and linked by the
   * later AniList one carries the **newest** entry's time on both stamps — the AniList entry's,
   * whose status adoption rule 7 also records — never the pull's instant. Both entries agree with
   * each other, so rule 9 owes nothing anywhere and the pull is quiet.
   */
  @Test
  fun aMultiEntryItemCarriesTheNewestEntrysTime() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    tokens.save(TrackerId.ANILIST, "token-anilist")
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        collectionEntries =
          listOf(
            RemoteEntry(
              "b1",
              Status.CURRENT,
              progress = 5,
              updatedAt = NOW.plusSeconds(30),
              title = "Two Tracks",
              total = 12,
              titles = Titles(original = "Two Tracks"),
            ),
          ),
      )
    val anilist =
      FakeTracker(
        TrackerId.ANILIST,
        collectionEntries =
          listOf(
            RemoteEntry(
              "a1",
              Status.CURRENT,
              progress = 5,
              updatedAt = NOW.plusSeconds(90),
              title = "Two Tracks",
              total = 12,
              titles = Titles(romaji = "Two Tracks"),
            ),
          ),
      )
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.ANILIST to anilist, TrackerId.BANGUMI to bangumi),
        tokens = tokens,
      )

    repository.pull(NOW.plusSeconds(120))

    val items = repository.state().items
    assertEquals(1, items.size)
    val item = items.single()
    assertEquals(setOf(TrackerId.BANGUMI, TrackerId.ANILIST), item.links.map { it.tracker }.toSet())
    assertEquals("the newest entry's time, not the pull's", NOW.plusSeconds(90), item.updatedAt)
    assertEquals(NOW.plusSeconds(90), item.statusChangedAt)
    assertEquals(5, item.progress)
    assertEquals(0, bangumi.writes.size)
    assertEquals(0, anilist.writes.size)
  }

  /**
   * AC-58's one-time backfill: an item an earlier build imported (the owner's phone: 575 items
   * carrying the import instant) that the owner has never edited takes its linked entries'
   * **newest** `updatedAt` on the next pull, and a further pull moves nothing.
   */
  @Test
  fun anImportedItemWithoutLocalEditsTakesTheNewestLinkedEntrysTimeOnTheNextPull() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "token-anilist")
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    // The entries sit exactly where the links confirmed them, so the pull itself changes nothing:
    // only the backfill can move the item.
    val anilist =
      FakeTracker(
        TrackerId.ANILIST,
        entry =
          RemoteEntry("a-old", Status.CURRENT, progress = 2, updatedAt = NOW.minusSeconds(60)),
        collectionEntries =
          listOf(
            RemoteEntry("a-old", Status.CURRENT, progress = 2, updatedAt = NOW.minusSeconds(60)),
          ),
      )
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        entry =
          RemoteEntry("b-old", Status.CURRENT, progress = 2, updatedAt = NOW.minusSeconds(3600)),
        collectionEntries =
          listOf(
            RemoteEntry(
              "b-old",
              Status.CURRENT,
              progress = 2,
              updatedAt = NOW.minusSeconds(3600),
            ),
          ),
      )
    val repository =
      newRepository(
        database,
        scheduler,
        trackers = mapOf(TrackerId.ANILIST to anilist, TrackerId.BANGUMI to bangumi),
        tokens = tokens,
      )
    // The imported row: both stamps at the import instant, links born confirmed at the entries'
    // own older times, and no activity row anywhere — nobody ever edited it locally.
    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(
          listOf(
            ItemEntity(
              id = "imported",
              title = "An Import",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 2,
              total = 12,
              statusChangedAt = NOW,
              updatedAt = NOW,
            ),
          ),
        )
      database
        .hakoDao()
        .insertLinks(
          listOf(
            LinkEntity(
              itemId = "imported",
              tracker = TrackerId.BANGUMI,
              remoteId = "b-old",
              offset = 0,
              missing = false,
              confirmed =
                RemoteEntry(
                  "b-old",
                  Status.CURRENT,
                  progress = 2,
                  updatedAt = NOW.minusSeconds(3600),
                ),
            ),
            LinkEntity(
              itemId = "imported",
              tracker = TrackerId.ANILIST,
              remoteId = "a-old",
              offset = 0,
              missing = false,
              confirmed =
                RemoteEntry(
                  "a-old",
                  Status.CURRENT,
                  progress = 2,
                  updatedAt = NOW.minusSeconds(60),
                ),
            ),
          ),
        )
    }

    repository.pull(NOW)
    assertEquals(
      "the newest entry's time",
      NOW.minusSeconds(60),
      repository.state().item("imported")!!.updatedAt,
    )

    // The backfill is once: the second pull moves nothing further.
    repository.pull(NOW.plusSeconds(600))
    assertEquals(NOW.minusSeconds(60), repository.state().item("imported")!!.updatedAt)
  }

  /**
   * The backfill's guard: an item the owner edited locally — a `LOCAL` or a `CORRECTION` row in
   * `activity_log` — is never moved, whatever its entries' times say.
   */
  @Test
  fun aLocallyEditedItemIsNeverMoved() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        entry =
          RemoteEntry("b-edited", Status.CURRENT, progress = 2, updatedAt = NOW.minusSeconds(3600)),
        collectionEntries =
          listOf(
            RemoteEntry(
              "b-edited",
              Status.CURRENT,
              progress = 2,
              updatedAt = NOW.minusSeconds(3600),
            ),
          ),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.BANGUMI to bangumi), tokens)
    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(
          listOf(
            ItemEntity(
              id = "edited-local",
              title = "Locally Logged",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 2,
              total = 12,
              statusChangedAt = NOW,
              updatedAt = NOW,
            ),
            ItemEntity(
              id = "edited-correction",
              title = "Locally Corrected",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 2,
              total = 12,
              statusChangedAt = NOW,
              updatedAt = NOW,
            ),
          ),
        )
      database
        .hakoDao()
        .insertLinks(
          listOf(
            LinkEntity(
              itemId = "edited-local",
              tracker = TrackerId.BANGUMI,
              remoteId = "b-edited",
              offset = 0,
              missing = false,
              confirmed =
                RemoteEntry(
                  "b-edited",
                  Status.CURRENT,
                  progress = 2,
                  updatedAt = NOW.minusSeconds(3600),
                ),
            ),
            LinkEntity(
              itemId = "edited-correction",
              tracker = TrackerId.BANGUMI,
              remoteId = "b-edited",
              offset = 0,
              missing = false,
              confirmed =
                RemoteEntry(
                  "b-edited",
                  Status.CURRENT,
                  progress = 2,
                  updatedAt = NOW.minusSeconds(3600),
                ),
            ),
          ),
        )
      database
        .hakoDao()
        .insertActivityLog(
          listOf(
            localRow("edited-local", ActivitySource.LOCAL),
            localRow("edited-correction", ActivitySource.CORRECTION),
          ),
        )
    }

    repository.pull(NOW)

    assertEquals(
      "the owner's edit stands",
      NOW,
      repository.state().item("edited-local")!!.updatedAt,
    )
    assertEquals(
      "the owner's correction stands",
      NOW,
      repository.state().item("edited-correction")!!.updatedAt,
    )
  }

  /**
   * AC-58's link rule on an item the owner has edited (verifier-1 on cd8ab64): the entry the pull
   * links is **newer** than the edit and agrees with the item on status and progress, so the
   * hydration stamps the entry's time — and the save must keep that stamp even where the merge
   * changed neither field, because the backfill skips an edited item and the save is the only place
   * the stamp can survive. Nothing moves backwards: the entry is newer than the edit.
   */
  @Test
  fun aLinkedLocallyEditedItemTakesTheEntrysNewerTime() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        collectionEntries =
          listOf(
            RemoteEntry(
              "b-link",
              Status.CURRENT,
              progress = 2,
              updatedAt = NOW.plusSeconds(60),
              title = "Edited Link",
              titles = Titles(original = "Edited Link"),
              total = 12,
            ),
          ),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.BANGUMI to bangumi), tokens)
    // The owner's edited item, seeded the door a restore uses (guard 4 reads the app-owned
    // `titles` column), with no Bangumi link yet — guard 2's slot is free, so the pull links it.
    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(
          listOf(
            ItemEntity(
              id = "edited-linked",
              title = "Edited Link",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 2,
              total = 12,
              statusChangedAt = NOW,
              updatedAt = NOW,
              titles = Titles(original = "Edited Link"),
            ),
          ),
        )
      database.hakoDao().insertActivityLog(listOf(localRow("edited-linked", ActivitySource.LOCAL)))
    }

    // The pull runs a full step after the entry's own last update, and Rule 14 links the entry
    // onto the owner's edited item silently — same status, same progress, nothing owed.
    repository.pull(NOW.plusSeconds(120))

    assertEquals(
      "the entry's newer time, not the edit's and not the pull's",
      NOW.plusSeconds(60),
      repository.state().item("edited-linked")!!.updatedAt,
    )
  }

  /**
   * The backfill clamps: an entry stamped ahead of the pull's clock never moves the item into the
   * future.
   */
  @Test
  fun theBackfillNeverMovesUpdatedAtIntoTheFuture() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        entry =
          RemoteEntry("b-ahead", Status.CURRENT, progress = 2, updatedAt = NOW.plusSeconds(3600)),
        collectionEntries =
          listOf(
            RemoteEntry(
              "b-ahead",
              Status.CURRENT,
              progress = 2,
              updatedAt = NOW.plusSeconds(3600),
            ),
          ),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.BANGUMI to bangumi), tokens)
    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(
          listOf(
            ItemEntity(
              id = "ahead",
              title = "A Skewed Clock",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 2,
              total = 12,
              statusChangedAt = NOW.minusSeconds(10),
              updatedAt = NOW.minusSeconds(10),
            ),
          ),
        )
      database
        .hakoDao()
        .insertLinks(
          listOf(
            LinkEntity(
              itemId = "ahead",
              tracker = TrackerId.BANGUMI,
              remoteId = "b-ahead",
              offset = 0,
              missing = false,
              confirmed =
                RemoteEntry(
                  "b-ahead",
                  Status.CURRENT,
                  progress = 1,
                  updatedAt = NOW.plusSeconds(3600),
                ),
            ),
          ),
        )
    }

    repository.pull(NOW)

    assertEquals("clamped to the pull's clock", NOW, repository.state().item("ahead")!!.updatedAt)
  }

  /**
   * The backfill's other guard: an item whose links were never read (no confirmed entry anywhere)
   * has no entry time to take, and keeps its own rather than jumping to the pull's clock.
   */
  @Test
  fun anItemNoEntryWasEverReadForKeepsItsOwnTime() = runTest {
    val repository = newRepository(database, scheduler)
    database.withWriteTransaction {
      database
        .hakoDao()
        .insertItems(
          listOf(
            ItemEntity(
              id = "unread",
              title = "Never Read",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 0,
              total = null,
              statusChangedAt = NOW,
              updatedAt = NOW,
            ),
          ),
        )
      database
        .hakoDao()
        .insertLinks(
          listOf(
            LinkEntity(
              itemId = "unread",
              tracker = TrackerId.BANGUMI,
              remoteId = "b-never",
              offset = 0,
              missing = false,
              confirmed = null,
            ),
          ),
        )
    }

    repository.pull(NOW)

    assertEquals(NOW, repository.state().item("unread")!!.updatedAt)
  }

  /**
   * AC-58, the owner's library of 2026-12-26: hako's own redundant write moved Hardcover's time on
   * about 150 books, and the next pull moved those works to that day. A time that moves alone moves
   * nothing, however many pulls see it.
   */
  @Test
  fun aTrackerTimeThatMovesAloneNeverMovesTheItem() = runTest {
    val hardcover = FakeTracker(TrackerId.HARDCOVER)
    val repository = datedRepository(hardcover)
    val right = NOW.minusSeconds(3600)
    val confirmed = RemoteEntry("h1", Status.CURRENT, progress = null, updatedAt = right)
    seedDated(repository, Kind.BOOK, 0, right, Link(TrackerId.HARDCOVER, "h1", 0, confirmed))

    for (pull in 1L..3L) {
      val at = NOW.plusSeconds(pull * 600)
      // None and zero are the same progress, so neither spelling is a change.
      hardcover.entry =
        confirmed.copy(progress = if (pull % 2 == 1L) 0 else null, updatedAt = at.minusSeconds(60))
      repository.pull(at)
      assertEquals("pull $pull", right, repository.state().item("dated")!!.updatedAt)
    }
    assertEquals(0, hardcover.writes.size)
  }

  /** AC-58: the change's own time counts, not the time another tracker moved without a change. */
  @Test
  fun aRealChangeTakesItsOwnTimeAndNotAnotherTrackersMovedOne() = runTest {
    val bangumi = FakeTracker(TrackerId.BANGUMI)
    val anilist = FakeTracker(TrackerId.ANILIST)
    val repository = datedRepository(bangumi, anilist)
    val old = NOW.minusSeconds(3600)
    val ahead = RemoteEntry("b1", Status.CURRENT, progress = 5, updatedAt = old)
    val behind = RemoteEntry("a1", Status.CURRENT, progress = 2, updatedAt = old)
    seedDated(
      repository,
      Kind.ANIME,
      5,
      old,
      Link(TrackerId.BANGUMI, "b1", 0, ahead),
      Link(TrackerId.ANILIST, "a1", 0, behind),
    )
    bangumi.entry = ahead.copy(updatedAt = NOW.minusSeconds(60))
    anilist.entry = behind.copy(progress = 5, updatedAt = NOW.minusSeconds(600))

    repository.pull(NOW)

    assertEquals(NOW.minusSeconds(600), repository.state().item("dated")!!.updatedAt)
  }

  /**
   * AC-58: a changed offset moves the item's progress, a real change even with a repeated entry.
   */
  @Test
  fun progressThatMovesOnARepeatedEntryStillStampsTheItem() = runTest {
    val bangumi = FakeTracker(TrackerId.BANGUMI)
    val repository = datedRepository(bangumi)
    val old = NOW.minusSeconds(3600)
    val entry = RemoteEntry("b1", Status.CURRENT, progress = 5, updatedAt = NOW.minusSeconds(60))
    seedDated(repository, Kind.ANIME, 2, old, Link(TrackerId.BANGUMI, "b1", 0, entry))
    bangumi.entry = entry

    repository.pull(NOW)

    val item = repository.state().item("dated")!!
    assertEquals(5, item.progress)
    assertEquals(NOW.minusSeconds(60), item.updatedAt)
  }

  /**
   * AC-58: a real change never moves the work's date backwards to a tracker's behind clock — the
   * item dated NOW-600 at progress 5 whose entry advances to 6 at NOW-700 stays at NOW-600.
   */
  @Test
  fun aRealChangeNeverMovesTheItemsDateBackwards() = runTest {
    val bangumi = FakeTracker(TrackerId.BANGUMI)
    val repository = datedRepository(bangumi)
    val before = NOW.minusSeconds(600)
    val confirmed = RemoteEntry("b1", Status.CURRENT, progress = 5, updatedAt = before)
    seedDated(repository, Kind.ANIME, 5, before, Link(TrackerId.BANGUMI, "b1", 0, confirmed))
    bangumi.entry = confirmed.copy(progress = 6, updatedAt = NOW.minusSeconds(700))

    repository.pull(NOW)

    val item = repository.state().item("dated")!!
    assertEquals(6, item.progress)
    assertEquals(before, item.updatedAt)
  }

  /**
   * AC-58: a changed entry's own later time is still used, never replaced by the pull's instant.
   */
  @Test
  fun aRealChangeTakesAChangedEntrysLaterTime() = runTest {
    val bangumi = FakeTracker(TrackerId.BANGUMI)
    val repository = datedRepository(bangumi)
    val before = NOW.minusSeconds(600)
    val confirmed = RemoteEntry("b1", Status.CURRENT, progress = 5, updatedAt = before)
    seedDated(repository, Kind.ANIME, 5, before, Link(TrackerId.BANGUMI, "b1", 0, confirmed))
    bangumi.entry = confirmed.copy(progress = 6, updatedAt = NOW.minusSeconds(60))

    repository.pull(NOW)

    val item = repository.state().item("dated")!!
    assertEquals(6, item.progress)
    assertEquals(NOW.minusSeconds(60), item.updatedAt)
  }

  private fun datedRepository(vararg trackers: FakeTracker): HakoRepository {
    val tokens = newTokenStore(context)
    for (tracker in trackers) tokens.save(tracker.id, "token")
    return newRepository(database, scheduler, trackers.associateBy { it.id }, tokens)
  }

  /** One item nobody edited, at [updatedAt], with [links] as an earlier pull confirmed them. */
  private suspend fun seedDated(
    repository: HakoRepository,
    kind: Kind,
    progress: Int,
    updatedAt: Instant,
    vararg links: Link,
  ) {
    repository.save(
      SyncState(
        items =
          listOf(
            Item(
              id = "dated",
              kind = kind,
              status = Status.CURRENT,
              progress = progress,
              statusChangedAt = updatedAt,
              updatedAt = updatedAt,
              links = links.toList(),
            ),
          ),
      ),
    )
  }

  /** One owner-edit row for the backfill's guard, as rule 13 stores it. */
  private fun localRow(itemId: String, source: ActivitySource) =
    ActivityEventEntity(
      timestamp = NOW,
      itemId = itemId,
      itemTitles = Titles(),
      kind = Kind.ANIME,
      source = source,
      previousStatus = Status.CURRENT,
      previousProgress = 1,
      newStatus = Status.CURRENT,
      newProgress = 2,
      delta = 1,
    )
}
