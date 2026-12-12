package com.azusachino.hako.item

import android.content.Context
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.LinkSync
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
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
 * AC-10 to AC-12 from the item screen's side: every action goes through `HakoRepository` and owes
 * the item's write to every link (the stored owed writes are read back here), *correct progress*
 * asks before it overwrites, and each linked tracker shows one of AC-12's five states.
 */
@RunWith(RobolectricTestRunner::class)
class ItemPresenterTest {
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

  private fun repository(): HakoRepository = newRepository(database, scheduler)

  /** AC-12: nothing owed and nothing missing means each tracker already has this item. */
  @Test
  fun anItemWithNothingOwedShowsEveryTrackerSynced() = runTest {
    val repository = repository()
    add(repository, links = twoLinks())

    presenter(repository).test {
      val state = awaitState { it.trackers.isNotEmpty() }

      assertEquals(listOf(LinkSync.Synced, LinkSync.Synced), state.trackers.map { it.state })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-12 and rule 1: a log action owes a write, which reads as *pending* until a drain sends it.
   */
  @Test
  fun anOwedWriteShowsAsPending() = runTest {
    val repository = repository()
    add(repository, links = twoLinks())

    presenter(repository).test {
      awaitState { it.trackers.isNotEmpty() }.eventSink(ItemScreen.Event.Increment)

      // Room's three observed tables settle in their own order, so a state can carry the owed
      // writes before the item's own row does. The settled state is the one where both are
      // visible: waiting on the tracker states alone latches that order and reads a stale progress.
      val state = awaitState { state ->
        state.progress == 6 && state.trackers.all { it.state == LinkSync.Pending }
      }

      assertEquals(6, state.progress)
      assertEquals(listOf(LinkSync.Pending, LinkSync.Pending), state.trackers.map { it.state })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-12 and rule 10: a failed write shows the reason the tracker gave. */
  @Test
  fun aFailedWriteShowsItsReason() = runTest {
    val repository = repository()
    add(repository)
    val stored = repository.state().item(ITEM_ID)!!
    repository.save(
      repository
        .state()
        .withItem(
          stored.copy(
            links =
              listOf(
                Link(
                  tracker = TrackerId.BANGUMI,
                  remoteId = "remote-bangumi",
                  owed =
                    OwedWrite(
                      status = Status.CURRENT,
                      progress = 5,
                      failure = TrackerFailure.Rejected("episode out of range"),
                    ),
                ),
              ),
          ),
        ),
    )

    presenter(repository).test {
      val state = awaitState { it.trackers.isNotEmpty() }

      val failure = state.trackers.single().state
      assertTrue(failure is LinkSync.Failed)
      assertEquals("episode out of range", (failure as LinkSync.Failed).reason)
      assertEquals("failed: episode out of range", failure.label)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-12 and rule 10: a 401 marks the tracker signed out while its owed write waits. */
  @Test
  fun aSignedOutTrackerShowsAsSignedOut() = runTest {
    val repository = repository()
    add(repository, links = twoLinks())
    repository.save(repository.state().copy(signedOut = setOf(TrackerId.ANILIST)))

    presenter(repository).test {
      val state = awaitState { it.trackers.size == 2 }

      assertEquals(
        listOf(LinkSync.Synced, LinkSync.SignedOut),
        state.trackers.map { it.state },
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-12 and rule 11: an entry the tracker no longer has shows as *missing*, never deleted. */
  @Test
  fun aMissingEntryShowsAsMissing() = runTest {
    val repository = repository()
    add(repository)
    val stored = repository.state().item(ITEM_ID)!!
    repository.save(
      repository
        .state()
        .withItem(
          stored.copy(
            links = listOf(Link(TrackerId.BANGUMI, "remote-bangumi", missing = true)),
          ),
        ),
    )

    presenter(repository).test {
      val state = awaitState { it.trackers.isNotEmpty() }

      assertEquals(LinkSync.Missing, state.trackers.single().state)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-10: +1 goes through the repository and replaces the owed write of every link. */
  @Test
  fun incrementOwesEveryLinkOnce() = runTest {
    val repository = repository()
    add(repository, links = twoLinks())

    presenter(repository).test {
      awaitState { it.trackers.isNotEmpty() }.eventSink(ItemScreen.Event.Increment)

      awaitState { it.progress == 6 }

      val links = repository.state().item(ITEM_ID)!!.links
      assertEquals(2, links.size)
      for (link in links) {
        assertEquals(6, link.owed?.progress)
        assertEquals(Status.CURRENT, link.owed?.status)
        assertFalse(link.owed!!.exact)
      }
      assertEquals(1, scheduler.drains.size)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-10: a status change replaces the owed write of every link with the new target. */
  @Test
  fun aStatusChangeOwesEveryLinkOnce() = runTest {
    val repository = repository()
    add(repository, links = twoLinks())

    presenter(repository).test {
      awaitState { it.trackers.isNotEmpty() }.eventSink(ItemScreen.Event.SetStatus(Status.PAUSED))

      val state = awaitState { it.status == Status.PAUSED }

      assertEquals(5, state.progress)
      assertEquals(12, state.total)
      for (link in repository.state().item(ITEM_ID)!!.links) {
        assertEquals(Status.PAUSED, link.owed?.status)
      }
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-10 and rule 4: *correct progress* asks for a number, says that it overwrites every trackers,
   * and only then owes the exact value — lower than the stored one here.
   */
  @Test
  fun correctProgressAsksAndThenOwesTheExactValue() = runTest {
    val repository = repository()
    add(repository, links = twoLinks())

    presenter(repository).test {
      val events = awaitState { it.trackers.isNotEmpty() }.eventSink
      events(ItemScreen.Event.StartCorrection)

      val asking = awaitState { it.correcting != null }.correcting!!
      assertEquals("5", asking.text)
      assertTrue(asking.canConfirm)

      events(ItemScreen.Event.ChangeCorrection("3"))

      val corrected = awaitState { it.correcting?.text == "3" }.correcting!!
      assertEquals(3, corrected.exact)
      assertTrue(corrected.canConfirm)

      events(ItemScreen.Event.ConfirmCorrection)

      val after = awaitState { it.progress == 3 }

      assertNull(after.correcting)
      for (link in repository.state().item(ITEM_ID)!!.links) {
        assertEquals(3, link.owed?.progress)
        assertTrue(link.owed!!.exact)
      }
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** Rule 4: a field that is not a number cannot be confirmed, so nothing is written. */
  @Test
  fun aCorrectionThatIsNotANumberIsNotWritten() = runTest {
    val repository = repository()
    add(repository, links = twoLinks())

    presenter(repository).test {
      val events = awaitState { it.trackers.isNotEmpty() }.eventSink
      events(ItemScreen.Event.StartCorrection)
      awaitState { it.correcting != null }
      events(ItemScreen.Event.ChangeCorrection("three"))

      val state = awaitState { it.correcting?.text == "three" }

      assertFalse(state.correcting!!.canConfirm)
      events(ItemScreen.Event.ConfirmCorrection)

      awaitState { it.correcting == null }
      assertEquals(5, repository.state().item(ITEM_ID)!!.progress)
      assertNull(repository.state().item(ITEM_ID)!!.links.first().owed)
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun backPops() = runTest {
    val navigator = FakeNavigator(ItemScreen(ITEM_ID))
    ItemPresenter(navigator, ItemScreen(ITEM_ID), repository()).test {
      awaitItem().eventSink(ItemScreen.Event.Back)

      navigator.awaitPop()
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-9's title, which the app owns, is what the detail shows. */
  @Test
  fun theDetailShowsTheItemsTitle() = runTest {
    val repository = repository()
    add(repository, links = twoLinks())

    presenter(repository).test {
      val state = awaitState { it.title == TITLE }

      assertFalse(state.gone)
      assertEquals(Kind.ANIME, state.kind)
      assertEquals(Status.CURRENT, state.status)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-31: the header and the tracker rows come from the item's links — one cover, the app's title
   * with the trackers' other names beside it, and one row per tracker carrying that tracker's own
   * title, status and progress.
   */
  @Test
  fun theDetailCarriesTheCoverTheOtherTitlesAndOneRowPerTracker() = runTest {
    val repository = repository()
    add(repository, links = twoLinks())
    val stored = repository.state().item(ITEM_ID)!!
    repository.save(
      repository
        .state()
        .withItem(
          stored.copy(
            links =
              listOf(
                Link(
                  tracker = TrackerId.BANGUMI,
                  remoteId = "remote-bangumi",
                  confirmed =
                    RemoteEntry(
                      remoteId = "remote-bangumi",
                      status = Status.CURRENT,
                      progress = 4,
                      updatedAt = NOW,
                      coverUrl = BANGUMI_COVER,
                      titles = Titles(original = "葬送のフリーレン", localized = "葬送的芙莉莲"),
                    ),
                ),
                Link(
                  tracker = TrackerId.ANILIST,
                  remoteId = "remote-anilist",
                  confirmed =
                    RemoteEntry(
                      remoteId = "remote-anilist",
                      status = Status.PAUSED,
                      progress = 3,
                      updatedAt = NOW,
                      coverUrl = "https://example.test/anilist.jpg",
                      titles =
                        Titles(
                          original = "Sousou no Frieren",
                          romaji = "Sousou no Frieren",
                          english = "Frieren: Beyond Journey's End",
                        ),
                    ),
                ),
              ),
          ),
        ),
    )

    presenter(repository).test {
      val state = awaitState { it.trackers.size == 2 && it.coverUrl != null }

      // The cover is the first one in the trackers' own order (Bangumi, then AniList).
      assertEquals(BANGUMI_COVER, state.coverUrl)
      // The app's title stays the headline; every other name a tracker has sits under it, once.
      assertEquals(TITLE, state.title)
      assertEquals(
        listOf("葬送のフリーレン", "Sousou no Frieren", "Frieren: Beyond Journey's End", "葬送的芙莉莲"),
        state.otherTitles,
      )
      assertEquals(
        listOf(
          ItemScreen.TrackerRow(
            tracker = TrackerId.BANGUMI,
            title = "葬送的芙莉莲",
            status = Status.CURRENT,
            progress = 4,
            state = LinkSync.Synced,
          ),
          ItemScreen.TrackerRow(
            tracker = TrackerId.ANILIST,
            title = "Sousou no Frieren",
            status = Status.PAUSED,
            progress = 3,
            state = LinkSync.Synced,
          ),
        ),
        state.trackers,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-31: an item no link has read yet still draws every row, saying it knows neither number. */
  @Test
  fun aTrackerNothingWasReadFromYetHasNoTitleOrProgress() = runTest {
    val repository = repository()
    add(repository, links = twoLinks())

    presenter(repository).test {
      val state = awaitState { it.trackers.size == 2 }

      assertNull(state.coverUrl)
      assertTrue(state.otherTitles.isEmpty())
      for (row in state.trackers) {
        assertNull(row.title)
        assertNull(row.status)
        assertNull(row.progress)
      }
      cancelAndIgnoreRemainingEvents()
    }
  }

  private fun twoLinks(): List<Link> =
    listOf(Link(TrackerId.BANGUMI, "remote-bangumi"), Link(TrackerId.ANILIST, "remote-anilist"))

  /**
   * One stored item at 5 of 12, `current`, with nothing owed — written straight, so a test starts
   * from a synced item and each action's own owed writes are the only ones it sees.
   */
  private suspend fun add(
    repository: HakoRepository,
    links: List<Link> = listOf(Link(TrackerId.BANGUMI, "remote-bangumi")),
  ): Item {
    repository.addItem(
      itemId = ITEM_ID,
      title = TITLE,
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = links,
      now = NOW,
    )
    val stored = repository.state().item(ITEM_ID)!!
    repository.save(repository.state().withItem(stored.copy(progress = 5)))
    return repository.state().item(ITEM_ID)!!
  }

  private fun presenter(repository: HakoRepository): ItemPresenter =
    ItemPresenter(FakeNavigator(ItemScreen(ITEM_ID)), ItemScreen(ITEM_ID), repository)

  private suspend fun CircuitReceiveTurbine<ItemScreen.State>.awaitState(
    predicate: (ItemScreen.State) -> Boolean,
  ): ItemScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  private companion object {
    const val ITEM_ID = "item-1"
    const val TITLE = "First Title"
    const val BANGUMI_COVER = "https://example.test/bangumi.jpg"
  }
}
