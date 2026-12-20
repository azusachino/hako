package com.azusachino.hako.data

import android.content.Context
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-22 carried from the slice-10 verification: a triage row exists only while its entry matches no
 * link, so the row leaves the inbox when its entry is linked by *any* path, not only by the triage
 * sheet's own answers — a link made through [HakoRepository.addLink] (re-search) or
 * [HakoRepository.addItem] (add-and-link) clears the entry's row the same way a pull's hydration or
 * founded item does (`forgetLinked`). The rows are seeded the door a pull's ambiguity leaves them
 * in — with the owner's auto-import, the merely-unmatched never become rows at all.
 */
@RunWith(RobolectricTestRunner::class)
class ForgetLinkedTest {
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

  /** A repository with no tracker wired: the rows the adds place below were seeded, not pulled. */
  private fun repository(): HakoRepository = newRepository(database, scheduler)

  /** The two open rows a pull's ambiguity left, for the entries the adds below will place. */
  private suspend fun seedOpenRows() {
    database
      .hakoDao()
      .insertInbox(
        listOf(
          InboxEntity(
            tracker = TrackerId.ANILIST,
            remoteId = "2002",
            title = "Sousou no Frieren",
            kind = Kind.ANIME,
            status = Status.PLANNING,
            progress = 0,
            updatedAt = NOW,
            ignored = false,
          ),
          InboxEntity(
            tracker = TrackerId.ANILIST,
            remoteId = "2003",
            title = "Cowboy Bebop",
            kind = Kind.ANIME,
            status = Status.CURRENT,
            progress = 4,
            updatedAt = NOW,
            ignored = false,
          ),
        ),
      )
  }

  /** One item already linked on Bangumi, which is what leaves both AniList entries unmatched. */
  private suspend fun repositoryWithOneLink(): HakoRepository {
    val repository = repository()
    seedOpenRows()
    repository.addItem(
      itemId = "item-linked",
      title = "A Linked Title",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = null,
      links = listOf(Link(TrackerId.BANGUMI, "2001")),
    )
    return repository
  }

  /**
   * A link made by re-search is the same fact — the entry is no longer unmatched — so the row goes.
   */
  @Test
  fun linkingTheEntryByReSearchAlsoClearsTheRow() = runTest {
    val repository = repositoryWithOneLink()
    assertEquals(listOf("2002", "2003"), repository.inbox().first().map { it.remoteId })

    repository.addLink("item-linked", Link(TrackerId.ANILIST, "2002"))

    assertEquals(listOf("2003"), repository.inbox().first().map { it.remoteId })
  }

  /** Confirming a counterpart in the add-and-link flow clears that entry's row too. */
  @Test
  fun addingAnItemThatLinksTheEntryAlsoClearsTheRow() = runTest {
    val repository = repository()
    seedOpenRows()
    assertEquals(listOf("2002", "2003"), repository.inbox().first().map { it.remoteId })

    repository.addItem(
      itemId = "item-made",
      title = "Sousou no Frieren",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = null,
      links = listOf(Link(TrackerId.ANILIST, "2002")),
    )

    assertEquals(listOf("2003"), repository.inbox().first().map { it.remoteId })
  }
}
