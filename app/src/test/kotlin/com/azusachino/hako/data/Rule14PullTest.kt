package com.azusachino.hako.data

import android.content.Context
import androidx.room3.withWriteTransaction
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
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
}
