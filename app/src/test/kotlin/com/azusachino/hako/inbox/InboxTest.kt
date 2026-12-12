package com.azusachino.hako.inbox

import android.content.Context
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.first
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
 * AC-22: a pull puts the collection entries no link matches into the inbox, and each of the three
 * answers takes a row out of it — linking, making a new item, ignoring — with an ignored entry
 * staying ignored on the next pull.
 */
@RunWith(RobolectricTestRunner::class)
class InboxTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var tokens: TokenStore
  private lateinit var aniList: FakeTracker

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    tokens = TokenStore(File(context.filesDir, "tokens-${UUID.randomUUID()}"))
    tokens.save(TrackerId.ANILIST, "anilist-token")
    aniList =
      FakeTracker(
        TrackerId.ANILIST,
        collectionEntries =
          listOf(
            RemoteEntry(
              "2002",
              Status.PLANNING,
              0,
              Instant.parse("2026-01-06T00:00:00Z"),
              title = "Sousou no Frieren",
            ),
            RemoteEntry(
              "2003",
              Status.CURRENT,
              4,
              Instant.parse("2026-01-05T00:00:00Z"),
              title = "Cowboy Bebop",
            ),
          ),
      )
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun repository(): HakoRepository =
    newRepository(database, FakeScheduler(), mapOf(TrackerId.ANILIST to aniList), tokens)

  /** One item already linked on Bangumi, which is what leaves both AniList entries unmatched. */
  private suspend fun repositoryWithOneLink(): HakoRepository {
    val repository = repository()
    repository.addItem(
      itemId = LINKED,
      title = "A Linked Title",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = null,
      links = listOf(Link(TrackerId.BANGUMI, "2001")),
    )
    return repository
  }

  /** AC-22: the pull records the unmatched entry and leaves the linked one out. */
  @Test
  fun aPullInboxesTheEntryNoLinkMatches() = runTest {
    val repository = repositoryWithOneLink()

    repository.pull()

    val inbox = repository.inbox().first()
    assertEquals(listOf("2002", "2003"), inbox.map { it.remoteId })
    assertEquals(TrackerId.ANILIST, inbox.first().tracker)
    assertEquals(Kind.ANIME, inbox.first().kind)
    // The pull carried the entry's own name, so the row reads as the title, not as an id.
    assertEquals("Sousou no Frieren", inbox.first().title)
    assertEquals("Sousou no Frieren", inbox.first().label)
  }

  /** AC-22's first answer: the entry becomes a link on an existing item. */
  @Test
  fun linkingInboxEntryAddsTheLinkAndClearsTheRow() = runTest {
    val repository = repositoryWithOneLink()
    repository.pull()

    val item = repository.linkInboxEntry(TrackerId.ANILIST, "2002", LINKED)

    assertEquals(setOf("2001", "2002"), item!!.links.map { it.remoteId }.toSet())
    assertEquals(
      setOf(TrackerId.BANGUMI, TrackerId.ANILIST),
      item.links.map { it.tracker }.toSet(),
    )
    assertEquals(listOf("2003"), repository.inbox().first().map { it.remoteId })
  }

  /** AC-22's second answer: the entry becomes its own item, with the pulled state. */
  @Test
  fun makingAnItemFromTheInboxKeepsThePulledState() = runTest {
    val repository = repositoryWithOneLink()
    repository.pull()

    val created = repository.newItemFromInbox(TrackerId.ANILIST, "2002", itemId = MADE)

    assertEquals(MADE, created!!.id)
    assertEquals(Status.PLANNING, created.status)
    assertEquals(Kind.ANIME, created.kind)
    assertEquals(listOf("2002"), created.links.map { it.remoteId })
    assertEquals(listOf("2003"), repository.inbox().first().map { it.remoteId })
    assertEquals("Sousou no Frieren", repository.library().first().title(MADE))
  }

  /** AC-22's third answer: ignoring persists, so the next pull does not offer the entry again. */
  @Test
  fun ignoringAnEntryPersistsAcrossTheNextPull() = runTest {
    val repository = repositoryWithOneLink()
    repository.pull()
    assertEquals(2, repository.inbox().first().size)

    repository.ignoreInboxEntry(TrackerId.ANILIST, "2002")
    assertEquals(listOf("2003"), repository.inbox().first().map { it.remoteId })

    repository.pull()

    assertTrue(repository.inbox().first().map { it.remoteId } == listOf("2003"))
    // The item the pull already had is untouched: ignoring is not a delete (rule 11).
    assertEquals(1, repository.state().items.size)
  }

  /**
   * AC-22 on the other collection it names: a Hardcover shelf row no link matches lands in the
   * inbox with the book's own title, and links to a book item the same way.
   */
  @Test
  fun aHardcoverPullInboxesTheEntryNoLinkMatches() = runTest {
    tokens.save(TrackerId.HARDCOVER, "hardcover-token")
    val hardcover =
      FakeTracker(
        TrackerId.HARDCOVER,
        collectionEntries =
          listOf(
            RemoteEntry(
              "3002",
              Status.CURRENT,
              40,
              Instant.parse("2026-01-07T00:00:00Z"),
              title = "A Shelf Book",
            ),
          ),
      )
    val repository =
      newRepository(database, FakeScheduler(), mapOf(TrackerId.HARDCOVER to hardcover), tokens)
    repository.addItem(
      itemId = BOOK_ITEM,
      title = "Already Tracked",
      kind = Kind.BOOK,
      status = Status.CURRENT,
      total = null,
      // Linked on Bangumi, so the item's Hardcover slot is free for the pulled entry (AC-8).
      links = listOf(Link(TrackerId.BANGUMI, "3001")),
    )

    repository.pull()

    val entry = repository.inbox().first().single()
    assertEquals(TrackerId.HARDCOVER, entry.tracker)
    assertEquals("A Shelf Book", entry.label)
    assertEquals(Kind.BOOK, entry.kind)

    val linked = repository.linkInboxEntry(TrackerId.HARDCOVER, "3002", BOOK_ITEM)

    assertEquals(setOf("3001", "3002"), linked!!.links.map { it.remoteId }.toSet())
    assertEquals(
      setOf(TrackerId.BANGUMI, TrackerId.HARDCOVER),
      linked.links.map { it.tracker }.toSet(),
    )
    assertEquals(emptyList<String>(), repository.inbox().first().map { it.remoteId })
  }

  /**
   * AC-22 carried from the slice-10 verification: a row leaves the inbox when its entry is linked
   * by any path, not only by the inbox's own answer. A link made by re-search
   * ([HakoRepository.addLink]) is the same fact — the entry is no longer unmatched — so the row
   * must go.
   */
  @Test
  fun linkingTheEntryByReSearchAlsoClearsTheRow() = runTest {
    val repository = repositoryWithOneLink()
    repository.pull()
    assertEquals(listOf("2002", "2003"), repository.inbox().first().map { it.remoteId })

    repository.addLink(LINKED, Link(TrackerId.ANILIST, "2002"))

    assertEquals(listOf("2003"), repository.inbox().first().map { it.remoteId })
  }

  /**
   * The same fact on the add journey: confirming an AniList counterpart in the add-and-link flow
   * creates the link through [HakoRepository.addItem], which must clear that entry's row too.
   */
  @Test
  fun addingAnItemThatLinksTheEntryAlsoClearsTheRow() = runTest {
    val repository = repository()
    repository.pull()
    assertEquals(listOf("2002", "2003"), repository.inbox().first().map { it.remoteId })

    repository.addItem(
      itemId = MADE,
      title = "Sousou no Frieren",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = null,
      links = listOf(Link(TrackerId.ANILIST, "2002")),
    )

    assertEquals(listOf("2003"), repository.inbox().first().map { it.remoteId })
  }

  private companion object {
    const val LINKED: String = "item-linked"

    const val BOOK_ITEM: String = "item-book"

    const val MADE: String = "item-made"
  }
}
