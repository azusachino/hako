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
   * One pull, two entries, two answers: `b1` matches the owner's item by exact normalized title
   * with a compatible total and auto-links, adopting the tracker's ahead progress and fanning the
   * merge out onto the item's other tracker — silently, whatever the advance; `b2` matches nothing
   * and lands in the inbox with the cover and names triage shows.
   */
  @Test
  fun aPullAutoLinksThePassingEntrySilentlyAndInboxesTheUnmatchedOne() = runTest {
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
    // Rule 13: a silent hydration appends zero rows, however far it advances the item.
    assertEquals(0, database.hakoDao().activityLog().size)

    // Guard fail: the unmatched entry persists with what triage shows (AC-69).
    val inbox = repository.inbox().first()
    assertEquals(listOf("b2"), inbox.map { it.remoteId })
    val row = database.hakoDao().inbox().single { it.remoteId == "b2" }
    assertEquals(TrackerId.BANGUMI, row.tracker)
    assertEquals(Kind.ANIME, row.kind)
    assertEquals("Brand New Show", row.title)
    assertEquals("https://example.test/b2.jpg", row.coverUrl)
    assertEquals("Brand New Show", row.titles?.original)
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
    // No item yet: the entry has no local target, so the first pull triages it.
    repository.pull()
    assertEquals(listOf("b1"), repository.inbox().first().map { it.remoteId })
    repository.ignoreInboxEntry(TrackerId.BANGUMI, "b1")

    // The owner then adds exactly the title the entry names — every other guard now holds.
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

    // Guard 3 wins: the entry stays triage, the item stays unlinked, the row stays ignored.
    assertTrue(repository.state().item("silent")!!.links.isEmpty())
    assertEquals(0, repository.inbox().first().size)
    val row = database.hakoDao().inbox().single()
    assertEquals("b1", row.remoteId)
    assertTrue(row.ignored)
    assertEquals(0, database.hakoDao().activityLog().size)
  }

  /**
   * AC-22 on the other collection it names: a Hardcover shelf row no link matches lands in the
   * inbox with the book's own title, and links to a book item the same way.
   */
  @Test
  fun aHardcoverPullInboxesTheEntryNoLinkMatches() = runTest {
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
      // Linked on Bangumi, so the item's Hardcover slot is free for the pulled entry (AC-8).
      links = listOf(Link(TrackerId.BANGUMI, "3001")),
    )

    repository.pull(NOW.plusSeconds(120))

    val entry = repository.inbox().first().single()
    assertEquals(TrackerId.HARDCOVER, entry.tracker)
    assertEquals("A Shelf Book", entry.label)
    assertEquals(Kind.BOOK, entry.kind)

    val linked = repository.linkInboxEntry(TrackerId.HARDCOVER, "3002", "item-book")

    assertEquals(setOf("3001", "3002"), linked!!.links.map { it.remoteId }.toSet())
    assertEquals(
      setOf(TrackerId.BANGUMI, TrackerId.HARDCOVER),
      linked.links.map { it.tracker }.toSet(),
    )
    assertEquals(emptyList<String>(), repository.inbox().first().map { it.remoteId })
  }
}
