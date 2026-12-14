package com.azusachino.hako.data

import android.content.Context
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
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
 * [HakoRepository.addItem] (add-and-link) clears the entry's row the same way a pull's hydration
 * does (`forgetLinked`).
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

  /** One AniList collection whose two entries match nothing yet, so a pull triages both. */
  private fun repository(): HakoRepository {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "anilist-token")
    val aniList =
      FakeTracker(
        TrackerId.ANILIST,
        collectionEntries =
          listOf(
            RemoteEntry(
              "2002",
              Status.PLANNING,
              progress = 0,
              updatedAt = NOW,
              title = "Sousou no Frieren",
            ),
            RemoteEntry(
              "2003",
              Status.CURRENT,
              progress = 4,
              updatedAt = NOW,
              title = "Cowboy Bebop",
            ),
          ),
      )
    return newRepository(database, scheduler, mapOf(TrackerId.ANILIST to aniList), tokens)
  }

  /** One item already linked on Bangumi, which is what leaves both AniList entries unmatched. */
  private suspend fun repositoryWithOneLink(): HakoRepository {
    val repository = repository()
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
    repository.pull()
    assertEquals(listOf("2002", "2003"), repository.inbox().first().map { it.remoteId })

    repository.addLink("item-linked", Link(TrackerId.ANILIST, "2002"))

    assertEquals(listOf("2003"), repository.inbox().first().map { it.remoteId })
  }

  /** Confirming a counterpart in the add-and-link flow clears that entry's row too. */
  @Test
  fun addingAnItemThatLinksTheEntryAlsoClearsTheRow() = runTest {
    val repository = repository()
    // No item yet, so the pull triages both entries before the add links one of them.
    repository.pull()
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
