package com.azusachino.hako.data

import android.content.Context
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.ReleaseDate
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.TrackerId
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-95's storage and sync half: a pull fills an existing work's release date without touching any
 * synced value, a later entry with no date keeps the known one, and a second identical pull changes
 * nothing.
 */
@RunWith(RobolectricTestRunner::class)
class ReleaseDatePersistenceTest {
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

  @Test
  fun aSyncFillsAnExistingWorksDateWithoutChangingAnythingElseAndASecondChangesNothing() = runTest {
    val undated = entry(date = null)
    val dated = entry(date = ReleaseDate(2020, 4, 2))
    bangumi.collectionEntries = listOf(dated)
    val repository =
      newRepository(database, FakeScheduler(), mapOf(TrackerId.BANGUMI to bangumi), tokens)
    repository.save(stateConfirmedBy(undated))

    repository.pull()

    val after = repository.state().item(A1)!!
    val link = after.link(TrackerId.BANGUMI)!!
    assertEquals(ReleaseDate(2020, 4, 2), link.confirmed!!.releaseDate)
    assertEquals(Status.CURRENT, after.status)
    assertEquals(4, after.progress)
    assertEquals(OLD, after.statusChangedAt)
    assertEquals(OLD, after.updatedAt)
    assertNull(link.owed)

    val settled = repository.state()
    repository.pull()

    assertEquals(settled, repository.state())
  }

  @Test
  fun aLaterEntryWithoutADateKeepsTheKnownOne() = runTest {
    val dated = entry(date = ReleaseDate(2020, 4, 2))
    val undated = entry(date = null)
    bangumi.collectionEntries = listOf(undated)
    val repository =
      newRepository(database, FakeScheduler(), mapOf(TrackerId.BANGUMI to bangumi), tokens)
    repository.save(stateConfirmedBy(dated))

    repository.pull()

    assertEquals(
      ReleaseDate(2020, 4, 2),
      repository.state().item(A1)!!.link(TrackerId.BANGUMI)!!.confirmed!!.releaseDate,
    )

    // A later entry that does carry a date replaces it.
    bangumi.collectionEntries = listOf(entry(date = ReleaseDate(2021, 1)))
    repository.pull()
    assertEquals(
      ReleaseDate(2021, 1),
      repository.state().item(A1)!!.link(TrackerId.BANGUMI)!!.confirmed!!.releaseDate,
    )
  }

  /** AC-95: a repeat add whose single-entry read has no date keeps the stored date. */
  @Test
  fun anUndatedRepeatAddKeepsTheKnownDate() = runTest {
    val repository =
      newRepository(database, FakeScheduler(), mapOf(TrackerId.BANGUMI to bangumi), tokens)
    repository.save(stateConfirmedBy(entry(date = ReleaseDate(2020, 4, 2))))
    bangumi.entry = entry(date = null)

    repository.addItem(
      itemId = A1,
      title = "Same Work",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(TrackerId.BANGUMI, REMOTE_BANGUMI)),
      now = OLD,
    )

    assertEquals(
      ReleaseDate(2020, 4, 2),
      repository.state().item(A1)!!.link(TrackerId.BANGUMI)!!.confirmed!!.releaseDate,
    )
  }

  /** AC-95: a repeat add moved to another remote work must not keep the old work's date. */
  @Test
  fun aRepeatAddOnAnotherRemoteWorkDoesNotKeepTheOldDate() = runTest {
    val repository =
      newRepository(database, FakeScheduler(), mapOf(TrackerId.BANGUMI to bangumi), tokens)
    repository.save(stateConfirmedBy(entry(date = ReleaseDate(2020, 4, 2))))
    bangumi.entry =
      RemoteEntry(
        remoteId = OTHER_REMOTE,
        status = Status.CURRENT,
        progress = 4,
        updatedAt = OLD,
      )

    repository.addItem(
      itemId = A1,
      title = "Another Work",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(TrackerId.BANGUMI, OTHER_REMOTE)),
      now = OLD,
    )

    val link = repository.state().item(A1)!!.link(TrackerId.BANGUMI)!!
    assertEquals(OTHER_REMOTE, link.remoteId)
    assertNull(link.confirmed!!.releaseDate)
  }

  private fun entry(date: ReleaseDate?): RemoteEntry =
    RemoteEntry(
      remoteId = REMOTE_BANGUMI,
      status = Status.CURRENT,
      progress = 4,
      updatedAt = OLD,
      releaseDate = date,
    )

  private fun stateConfirmedBy(confirmed: RemoteEntry): SyncState =
    SyncState(
      items =
        listOf(
          Item(
            id = A1,
            kind = Kind.ANIME,
            status = Status.CURRENT,
            progress = 4,
            total = 12,
            statusChangedAt = OLD,
            links = listOf(Link(TrackerId.BANGUMI, REMOTE_BANGUMI, confirmed = confirmed)),
            updatedAt = OLD,
          ),
        ),
    )

  private companion object {
    const val A1 = "a1"
    const val REMOTE_BANGUMI = "remote-bangumi"
    const val OTHER_REMOTE = "remote-other"
    val OLD: Instant = Instant.parse("2026-01-01T00:00:00Z")
  }
}
