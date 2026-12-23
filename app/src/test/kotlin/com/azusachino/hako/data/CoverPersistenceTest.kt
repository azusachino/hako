package com.azusachino.hako.data

import android.content.Context
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-26's display data reaching storage: every path that stores a link's confirmed entry keeps the
 * cover and the names the tracker returned, and a pull never blanks out what it did not read.
 */
@RunWith(RobolectricTestRunner::class)
class CoverPersistenceTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var tokens: TokenStore
  private lateinit var bangumi: FakeTracker

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    tokens = TokenStore(File(context.filesDir, "tokens-${UUID.randomUUID()}"))
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    bangumi = FakeTracker(TrackerId.BANGUMI)
  }

  @After
  fun tearDown() {
    database.close()
  }

  /** AC-5 to AC-8: the entry an add confirmed is stored whole, cover and names included. */
  @Test
  fun anAddedItemsCoverAndTitlesSurvive() = runTest {
    val repository = newRepository(database, FakeScheduler())

    repository.addItem(
      itemId = A1,
      title = "Test Title",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(TrackerId.BANGUMI, REMOTE_BANGUMI, confirmed = CONFIRMED)),
      now = NOW,
    )

    val stored = repository.state().item(A1)!!.link(TrackerId.BANGUMI)!!.confirmed!!
    assertEquals(CONFIRMED.coverUrl, stored.coverUrl)
    assertEquals(CONFIRMED.titles, stored.titles)
    assertEquals(CONFIRMED.title, stored.title)
    assertEquals(CONFIRMED, stored)
  }

  /** AC-19: an import stores the same entry, so an imported shelf row shows its cover too. */
  @Test
  fun anImportedItemsCoverAndTitlesSurvive() = runTest {
    val repository = newRepository(database, FakeScheduler())

    repository.importItem(
      itemId = A1,
      title = "Test Title",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      progress = 4,
      total = 12,
      links = listOf(Link(TrackerId.BANGUMI, REMOTE_BANGUMI, confirmed = CONFIRMED)),
      now = NOW,
    )

    val stored = repository.state().item(A1)!!.link(TrackerId.BANGUMI)!!.confirmed!!
    assertEquals(CONFIRMED.coverUrl, stored.coverUrl)
    assertEquals(CONFIRMED.titles, stored.titles)
  }

  /** AC-14 and AC-26: a pull replaces the stored entry, and with it the cover and the names. */
  @Test
  fun aPullReplacesTheStoredCoverAndTitles() = runTest {
    bangumi.entry = PULLED
    val repository =
      newRepository(database, FakeScheduler(), mapOf(TrackerId.BANGUMI to bangumi), tokens)
    repository.save(stateConfirmedBy(CONFIRMED))

    repository.pull()

    val stored = repository.state().item(A1)!!.link(TrackerId.BANGUMI)!!.confirmed!!
    assertEquals(PULLED.coverUrl, stored.coverUrl)
    assertEquals(PULLED.titles, stored.titles)
    assertEquals(Status.PAUSED, stored.status)
  }

  /**
   * AC-26: a pull whose entry arrived without a cover or without one of its names keeps what is
   * already stored — the pull is adopted, its gaps are not.
   */
  @Test
  fun aPullWithoutACoverKeepsTheStoredOne() = runTest {
    bangumi.entry = PULLED.copy(coverUrl = null, titles = Titles(original = "葬送のフリーレン"))
    val repository =
      newRepository(database, FakeScheduler(), mapOf(TrackerId.BANGUMI to bangumi), tokens)
    repository.save(stateConfirmedBy(CONFIRMED))

    repository.pull()

    val stored = repository.state().item(A1)!!.link(TrackerId.BANGUMI)!!.confirmed!!
    assertEquals(CONFIRMED.coverUrl, stored.coverUrl)
    // The name the pull did carry answers; only the field it left empty falls back.
    assertEquals("葬送のフリーレン", stored.titles.original)
    assertEquals(CONFIRMED.titles.localized, stored.titles.localized)
    // The rest of the entry is the pull's, so the test reads a merge and not a skipped reading.
    assertEquals(Status.PAUSED, stored.status)
    assertEquals(PULLED.updatedAt, stored.updatedAt)
  }

  /**
   * AC-58 and AC-69: an item born from an inbox row stores the row's own cover and names at once —
   * a triage add displays its data without waiting for a pull to re-read the entry. The row is what
   * the owner's auto-import still leaves a pull: the entry matches two shelf items (guard 5), which
   * is the ambiguity that stays open for the owner.
   */
  @Test
  fun anItemBornFromTheInboxStoresTheRowCoverAndTitles() = runTest {
    seedTheTwins("葬送のフリーレン")
    bangumi.collectionEntries =
      listOf(
        RemoteEntry(
          REMOTE_BANGUMI,
          Status.PLANNING,
          progress = 0,
          updatedAt = NOW,
          title = "葬送のフリーレン",
          coverUrl = "https://example.test/bangumi-cover.jpg",
          titles = Titles(original = "葬送のフリーレン", localized = "葬送的芙莉莲"),
        ),
      )
    val repository =
      newRepository(database, FakeScheduler(), mapOf(TrackerId.BANGUMI to bangumi), tokens)
    repository.pull()

    val born = repository.newItemFromInbox(TrackerId.BANGUMI, REMOTE_BANGUMI, itemId = A1)

    assertNotNull(born)
    val stored = repository.library().first().item(A1)!!
    assertEquals("https://example.test/bangumi-cover.jpg", stored.coverUrl)
    assertEquals(Titles(original = "葬送のフリーレン", localized = "葬送的芙莉莲"), stored.titles)
  }

  /** A pull that read an entry with no cover at all leaves a cover-less item cover-less. */
  @Test
  fun aPullOfAnEntryWithoutACoverStoresNoCover() = runTest {
    bangumi.entry = PULLED.copy(coverUrl = null, titles = Titles())
    val repository =
      newRepository(database, FakeScheduler(), mapOf(TrackerId.BANGUMI to bangumi), tokens)
    repository.save(stateConfirmedBy(null))

    repository.pull()

    val stored = repository.state().item(A1)!!.link(TrackerId.BANGUMI)!!.confirmed!!
    assertNull(stored.coverUrl)
    assertEquals(Titles(), stored.titles)
  }

  /** Two shelf items the pulled entry matches: guard 5's ambiguity, which still inboxes. */
  private suspend fun seedTheTwins(title: String) {
    database
      .hakoDao()
      .insertItems(
        listOf(
          ItemEntity(
            id = "twin-1",
            title = title,
            kind = Kind.ANIME,
            status = Status.PLANNING,
            progress = 0,
            total = null,
            statusChangedAt = NOW,
            titles = Titles(original = title),
          ),
          ItemEntity(
            id = "twin-2",
            title = title,
            kind = Kind.ANIME,
            status = Status.PLANNING,
            progress = 0,
            total = null,
            statusChangedAt = NOW,
            titles = Titles(original = title),
          ),
        ),
      )
  }

  /** A stored item at [progress] — 4 matches what the tracker already had — and one link. */
  private fun stateConfirmedBy(
    confirmed: RemoteEntry?,
    owed: OwedWrite? = null,
    progress: Int = 4,
  ): SyncState =
    SyncState(
      items =
        listOf(
          Item(
            id = A1,
            kind = Kind.ANIME,
            status = Status.CURRENT,
            progress = progress,
            total = 12,
            statusChangedAt = NOW,
            links =
              listOf(Link(TrackerId.BANGUMI, REMOTE_BANGUMI, confirmed = confirmed, owed = owed)),
          ),
        ),
    )

  /**
   * AC-26 and rule 10: a pull that drains an owed write re-reads the entry and stores that fresh
   * reading, so a reading without a cover must not blank the cover and names already on screen.
   */
  @Test
  fun aPullThatOwesAWriteKeepsTheStoredCoverAndTitles() = runTest {
    bangumi.entry = COVERLESS_READ
    val repository =
      newRepository(database, FakeScheduler(), mapOf(TrackerId.BANGUMI to bangumi), tokens)
    // A log the owner has not drained yet: local progress ahead, the write still owed.
    repository.save(stateConfirmedBy(CONFIRMED, owed = OWED_PROGRESS, progress = 6))

    repository.pull()

    val stored = repository.state().item(A1)!!.link(TrackerId.BANGUMI)!!.confirmed!!
    assertEquals(CONFIRMED.coverUrl, stored.coverUrl)
    assertEquals(CONFIRMED.titles, stored.titles)
    // The drain really did write, so this reads the drained state and not a skipped drain.
    assertEquals(1, bangumi.writes.size)
    assertEquals(6, bangumi.writes.single().third)
    assertEquals(6, stored.progress)
  }

  /**
   * AC-26: the standalone drain has the same exposure as the pull's — it stores the entry it
   * re-read, so an owed write whose reading carries no cover keeps the stored one there too.
   */
  @Test
  fun aDrainThatOwesAWriteKeepsTheStoredCoverAndTitles() = runTest {
    bangumi.entry = COVERLESS_READ
    val repository =
      newRepository(database, FakeScheduler(), mapOf(TrackerId.BANGUMI to bangumi), tokens)
    repository.save(stateConfirmedBy(CONFIRMED, owed = OWED_PROGRESS, progress = 6))

    repository.drain()

    val stored = repository.state().item(A1)!!.link(TrackerId.BANGUMI)!!.confirmed!!
    assertEquals(CONFIRMED.coverUrl, stored.coverUrl)
    assertEquals(CONFIRMED.titles, stored.titles)
    assertEquals(1, bangumi.writes.size)
    assertEquals(6, stored.progress)
  }

  /**
   * AC-22 and AC-29: an item born from the inbox starts from the collection entry, which carries no
   * cover; the first pull whose read has one gives the Library a cover to draw. The row is the
   * ambiguity a pull still leaves — the entry matches two shelf items (guard 5).
   */
  @Test
  fun anItemBornFromTheInboxGetsTheCoverTheNextPullReads() = runTest {
    seedTheTwins("葬送のフリーレン")
    bangumi.collectionEntries = listOf(COVERLESS_READ)
    val repository =
      newRepository(database, FakeScheduler(), mapOf(TrackerId.BANGUMI to bangumi), tokens)
    repository.pull()

    val born = repository.newItemFromInbox(TrackerId.BANGUMI, REMOTE_BANGUMI, itemId = A1)
    assertNotNull(born)
    assertNull(repository.library().first().cover(A1))

    bangumi.collectionEntries = listOf(PULLED)
    repository.pull()

    assertEquals(PULLED.coverUrl, repository.library().first().cover(A1))
  }

  private companion object {
    const val A1 = "a1"
    const val REMOTE_BANGUMI = "remote-bangumi"

    /** An owed progress write: rule 3 turns it into a real write against [COVERLESS_READ]. */
    val OWED_PROGRESS: OwedWrite = OwedWrite(progress = 6)

    /**
     * What a drain re-reads for the same link: the same state its tracker already had, and no cover
     * or per-language names at all.
     */
    val COVERLESS_READ: RemoteEntry =
      RemoteEntry(
        remoteId = REMOTE_BANGUMI,
        status = Status.CURRENT,
        progress = 4,
        updatedAt = NOW,
        title = "葬送のフリーレン",
      )

    /** AC-26: the entry an add or an import confirms, with what Bangumi's own response carried. */
    val CONFIRMED: RemoteEntry =
      RemoteEntry(
        remoteId = REMOTE_BANGUMI,
        status = Status.CURRENT,
        progress = 4,
        updatedAt = NOW,
        title = "葬送のフリーレン",
        coverUrl = "https://example.test/bangumi-cover.jpg",
        titles = Titles(original = "葬送のフリーレン", localized = "葬送的芙莉莲"),
      )

    /** The same entry a later pull reads: newer state, its own cover, more names. */
    val PULLED: RemoteEntry =
      RemoteEntry(
        remoteId = REMOTE_BANGUMI,
        status = Status.PAUSED,
        progress = 6,
        updatedAt = NOW.plusSeconds(3600),
        coverUrl = "https://example.test/bangumi-cover-new.jpg",
        titles = Titles(original = "葬送のフリーレン", localized = "葬送的芙莉莲", romaji = "Sousou no Frieren"),
      )
  }
}
