package com.azusachino.hako.item

import android.content.Context
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.add.ItemSetup
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.Relation
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.LinkSync
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.trackers.SubjectDetail
import com.azusachino.hako.tracking.TrackingSheetPresenter
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
  private lateinit var tokens: TokenStore
  private lateinit var bangumi: FakeRelatedTracker
  private lateinit var hardcover: FakeRelatedTracker
  private lateinit var subjectSource: FakeSubjectSource
  private lateinit var subjectCache: SubjectSessionCache

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    scheduler = FakeScheduler()
    tokens = TokenStore(File(context.filesDir, "tokens-${UUID.randomUUID()}"))
    bangumi = FakeRelatedTracker(TrackerId.BANGUMI)
    hardcover = FakeRelatedTracker(TrackerId.HARDCOVER)
    subjectSource = FakeSubjectSource()
    // One session per test, shared by every presenter run in it, so a cache hit is observable.
    subjectCache = SubjectSessionCache()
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
    presenter(repository(), navigator).test {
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
   * The owner's phone review (2026-12-20, round 3): the page's first frame is the library's
   * pre-load one — the item is unknown, not "(untitled)" and not gone — and the first real load
   * settles it, the way Collection's `loaded` gate fixed the shelf's ghost.
   */
  @Test
  fun thePreLoadFrameIsUnknownAndTheFirstLoadSettlesIt() = runTest {
    val repository = repository()
    add(repository, links = twoLinks())

    presenter(repository).test {
      val first = awaitItem()

      assertTrue(
        "a pre-load frame must not read as settled, gone or titled",
        !first.loaded || (!first.gone && first.title == TITLE),
      )
      awaitState { it.loaded && !it.gone && it.title == TITLE }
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
            // The native name first — the owner's title preference.
            title = "葬送のフリーレン",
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

  /**
   * AC-31: an item no link has read yet still draws every row — no title, and rule 2's queued
   * initial write in place of numbers it does not know until the drain reads (rule 3).
   */
  @Test
  fun aTrackerNothingWasReadFromYetShowsNoTitleAndItsQueuedInitialWrite() = runTest {
    val repository = repository()
    // Links nothing was ever read for: the add owes each one rule 2's initial write.
    add(
      repository,
      links =
        listOf(
          Link(TrackerId.BANGUMI, "remote-bangumi"),
          Link(TrackerId.ANILIST, "remote-anilist"),
        ),
    )

    presenter(repository).test {
      val state = awaitState { it.trackers.size == 2 }

      assertNull(state.coverUrl)
      assertTrue(state.otherTitles.isEmpty())
      for (row in state.trackers) {
        // No title: nothing the tracker said was stored. Status and progress show the write the
        // add queued for a link nothing is known about (rule 2), until the drain reads (rule 3).
        assertNull(row.title)
        assertEquals(Status.CURRENT, row.status)
        assertEquals(0, row.progress)
      }
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-32: the section is the tracker's own answer — one card per relation, titled in the owner's
   * language, labelled with the tracker's word for the relation, and read with the stored token.
   */
  @Test
  fun theSectionListsTheTrackersRelations() = runTest {
    tokens.save(TrackerId.BANGUMI, TOKEN)
    // The same relation twice: one card, because a card is identified by (tracker, remote id).
    bangumi.answer = { TrackerResult.Ok(listOf(SEQUEL, PREQUEL, SEQUEL)) }
    val repository = repository()
    add(repository)

    presenter(repository).test {
      val state = awaitState { !it.gone && !it.related.loading }

      assertEquals(listOf(TOKEN to REMOTE_ID), bangumi.relatedCalls)
      assertEquals(
        listOf(
          ItemScreen.RelatedCard(
            tracker = TrackerId.BANGUMI,
            remoteId = SEQUEL.remoteId,
            kind = Kind.ANIME,
            title = "Sequel",
            relation = "续集",
            coverUrl = SEQUEL.coverUrl,
            inLibrary = false,
          ),
          ItemScreen.RelatedCard(
            tracker = TrackerId.BANGUMI,
            remoteId = PREQUEL.remoteId,
            kind = Kind.MANGA,
            title = "Prequel",
            relation = "前传",
            coverUrl = null,
            inLibrary = false,
          ),
        ),
        state.related.cards,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-32: a relation of a kind hako does not collect — a music or game subject — is dropped rather
   * than drawn as a card that the add flow could never add.
   */
  @Test
  fun aRelationOfNoKindIsDropped() = runTest {
    tokens.save(TrackerId.BANGUMI, TOKEN)
    bangumi.answer = {
      TrackerResult.Ok(listOf(SEQUEL, Relation(remoteId = "3001", kind = null, relation = "音乐")))
    }
    val repository = repository()
    add(repository)

    presenter(repository).test {
      val state = awaitState { !it.gone && !it.related.loading }

      assertEquals(listOf(SEQUEL.remoteId), state.related.cards.map { it.remoteId })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-32: no relations is no section at all, and nothing else on the page changes. */
  @Test
  fun anItemWithNoRelationsHasNoSection() = runTest {
    tokens.save(TrackerId.BANGUMI, TOKEN)
    val repository = repository()
    add(repository)

    presenter(repository).test {
      val state = awaitState { !it.gone && !it.related.loading }

      assertTrue(state.related.cards.isEmpty())
      assertFalse(state.related.failed)
      assertFalse(state.related.shown)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-59: a signed-out *public-search* plugin is asked with the blank token — `token.orEmpty()`,
   * no short-circuit — so its relations still load; the auth-gated Hardcover link is not asked at
   * all.
   */
  @Test
  fun signedOutPublicPluginsAreAskedWithTheBlankTokenAndAuthGatedOnesAreNot() = runTest {
    bangumi.answer = { TrackerResult.Ok(listOf(SEQUEL)) }
    val repository = repository()
    add(
      repository,
      links =
        listOf(
          Link(TrackerId.BANGUMI, "remote-bangumi"),
          Link(TrackerId.HARDCOVER, "remote-hardcover"),
        ),
    )

    presenter(repository).test {
      val state = awaitState { !it.gone && !it.related.loading }

      // Bangumi read publicly, with the blank token; Hardcover was never asked.
      assertEquals(listOf("" to "remote-bangumi"), bangumi.relatedCalls)
      assertTrue(hardcover.relatedCalls.isEmpty())
      assertEquals(listOf(SEQUEL.remoteId), state.related.cards.map { it.remoteId })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-32 and AC-34: a related work the library already links opens that item, badge and all. */
  @Test
  fun tappingARelatedWorkInTheLibraryOpensItsItem() = runTest {
    tokens.save(TrackerId.BANGUMI, TOKEN)
    bangumi.answer = { TrackerResult.Ok(listOf(SEQUEL)) }
    val repository = repository()
    add(repository)
    repository.addItem(
      itemId = OTHER_ITEM_ID,
      title = "Sequel's Item",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = null,
      links = listOf(Link(TrackerId.BANGUMI, SEQUEL.remoteId)),
      now = NOW,
    )
    val navigator = FakeNavigator(ItemScreen(ITEM_ID))

    presenter(repository, navigator).test {
      val state = awaitState {
        !it.gone &&
          !it.related.loading &&
          it.related.cards.size == 1 &&
          it.related.cards.single().inLibrary
      }

      state.eventSink(ItemScreen.Event.OpenRelated(TrackerId.BANGUMI, SEQUEL.remoteId))

      assertEquals(ItemScreen(OTHER_ITEM_ID), navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-32, AC-34 and AC-58: a related work the library does not link opens the add flow prefilled
   * with it — its cover and title included, so the item an add from here saves owns the display
   * data the card drew, even when every counterpart is skipped and it stays 0-link.
   */
  @Test
  fun tappingARelatedWorkOutsideTheLibraryOpensTheAddFlowWithItsCoverAndTitle() = runTest {
    tokens.save(TrackerId.BANGUMI, TOKEN)
    bangumi.answer = { TrackerResult.Ok(listOf(SEQUEL)) }
    val repository = repository()
    add(repository)
    val navigator = FakeNavigator(ItemScreen(ITEM_ID))

    presenter(repository, navigator).test {
      val state = awaitState { !it.gone && !it.related.loading && it.related.cards.isNotEmpty() }

      assertFalse(state.related.cards.single().inLibrary)
      state.eventSink(ItemScreen.Event.OpenRelated(TrackerId.BANGUMI, SEQUEL.remoteId))

      assertEquals(
        AddScreen(
          prefill =
            AddScreen.Prefill(
              tracker = TrackerId.BANGUMI,
              remoteId = SEQUEL.remoteId,
              kind = Kind.ANIME,
              // The native name first — the owner's title preference — stored as the original.
              title = "Sequel",
              coverUrl = SEQUEL.coverUrl,
              names = AddScreen.Prefill.Names(original = "Sequel"),
            ),
        ),
        navigator.awaitNextScreen(),
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The owner's title preference: the header reads `titles` native-first, the stored title a
   * fallback.
   */
  @Test
  fun theHeaderReadsTheTitlesNativeFirstWithTheStoredTitleFallingBack() = runTest {
    val repository = repository()
    repository.addItem(
      itemId = ITEM_ID,
      // The stored title an older add picked localized-first, the item's own names beside it.
      title = TITLE,
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(TrackerId.BANGUMI, "remote-bangumi")),
      titles = Titles(original = "葬送のフリーレン", localized = "葬送的芙莉莲"),
      now = NOW,
    )

    presenter(repository).test {
      val state = awaitState { !it.gone }
      assertEquals("葬送のフリーレン", state.title)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-32: a failed read is one line and a Retry, and the Retry reads again. */
  @Test
  fun aFailedReadOffersRetryAndRetryReadsAgain() = runTest {
    tokens.save(TrackerId.BANGUMI, TOKEN)
    var reads = 0
    bangumi.answer = {
      reads++
      if (reads == 1) TrackerResult.Failed(RELATED_FAILURE) else TrackerResult.Ok(listOf(SEQUEL))
    }
    val repository = repository()
    add(repository)

    presenter(repository).test {
      val failed = awaitState { !it.gone && !it.related.loading }

      assertTrue(failed.related.failed)
      assertTrue(failed.related.shown)

      failed.eventSink(ItemScreen.Event.RetryRelated)

      val retried = awaitState { !it.gone && !it.related.loading && !it.related.failed }

      assertFalse(retried.related.cards.isEmpty())
      assertEquals(listOf(SEQUEL.remoteId), retried.related.cards.map { it.remoteId })
      assertEquals(2, bangumi.relatedCalls.size)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Two links born confirmed at the add's own target (rule 2), so a test starts from a library
   * whose add owed nothing and each action's own owed writes are the only ones it sees.
   */
  private fun twoLinks(): List<Link> =
    listOf(
      Link(
        TrackerId.BANGUMI,
        "remote-bangumi",
        confirmed = RemoteEntry("remote-bangumi", Status.CURRENT, progress = 0, updatedAt = NOW),
      ),
      Link(
        TrackerId.ANILIST,
        "remote-anilist",
        confirmed = RemoteEntry("remote-anilist", Status.CURRENT, progress = 0, updatedAt = NOW),
      ),
    )

  /**
   * One stored item at 5 of 12, `current`, with nothing owed — written straight, so a test starts
   * from a synced item and each action's own owed writes are the only ones it sees.
   */
  private suspend fun add(
    repository: HakoRepository,
    links: List<Link> = listOf(Link(TrackerId.BANGUMI, "remote-bangumi")),
    kind: Kind = Kind.ANIME,
  ): Item {
    repository.addItem(
      itemId = ITEM_ID,
      title = TITLE,
      kind = kind,
      status = Status.CURRENT,
      total = 12,
      links = links,
      now = NOW,
    )
    val stored = repository.state().item(ITEM_ID)!!
    repository.save(repository.state().withItem(stored.copy(progress = 5)))
    return repository.state().item(ITEM_ID)!!
  }

  private suspend fun CircuitReceiveTurbine<ItemScreen.State>.awaitState(
    predicate: (ItemScreen.State) -> Boolean,
  ): ItemScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  /** The presenter under test, over Bangumi (public search) and Hardcover (auth-gated). */
  private fun presenter(
    repository: HakoRepository,
    navigator: FakeNavigator = FakeNavigator(ItemScreen(ITEM_ID)),
  ): ItemPresenter =
    ItemPresenter(
      navigator,
      ItemScreen(ITEM_ID),
      repository,
      RelatedWorks(
        mapOf(TrackerId.BANGUMI to bangumi, TrackerId.HARDCOVER to hardcover),
        tokens,
        TrackerPluginRegistry(FakeStore()),
      ),
      trackingSheet(repository),
      subjectSource,
      subjectCache,
    )

  /** AC-64: the sheet's presenter over the same fakes, so a bind here is a bind everywhere. */
  private fun trackingSheet(repository: HakoRepository): TrackingSheetPresenter {
    val trackers = mapOf(TrackerId.BANGUMI to bangumi, TrackerId.HARDCOVER to hardcover)
    return TrackingSheetPresenter(
      repository,
      TrackerPluginRegistry(FakeStore()),
      ItemSetup(trackers, tokens, repository),
      trackers,
      tokens,
    )
  }

  private class FakeStore(initial: Settings = Settings()) : SettingsStore {
    private val state = MutableStateFlow(initial)

    override val settings: Flow<Settings> = state

    override suspend fun update(transform: (Settings) -> Settings) {
      state.value = transform(state.value)
    }
  }

  /** docs/spec.md's subject display data: the one read the Detail page's Bangumi side makes. */
  private class FakeSubjectSource(
    var answer: TrackerResult<SubjectDetail> = TrackerResult.Ok(SUBJECT),
  ) : SubjectSource {
    val calls = mutableListOf<String>()

    val trackers = mutableListOf<TrackerId>()

    override suspend fun subject(
      tracker: TrackerId,
      remoteId: String,
    ): TrackerResult<SubjectDetail> {
      trackers += tracker
      calls += remoteId
      return answer
    }
  }

  /**
   * AC-63 and rule 11: *Remove from Collection* deletes the item and touches no tracker — the page
   * pops once the item is gone.
   */
  @Test
  fun removeDeletesTheItemLocallyAndPops() = runTest {
    val repository = repository()
    add(repository)
    val navigator = FakeNavigator(ItemScreen(ITEM_ID))

    presenter(repository, navigator).test {
      awaitState { !it.gone }.eventSink(ItemScreen.Event.Remove)

      navigator.awaitPop()
      assertTrue(repository.state().items.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-63 and rule 13: the activity slice is the item's own, newest first — another item's rows
   * never appear, and this item's latest action leads. The add itself is the oldest row.
   */
  @Test
  fun theActivitySliceIsTheItemsOwnNewestFirst() = runTest {
    val repository = repository()
    add(repository)
    repository.addItem(
      itemId = OTHER_ITEM_ID,
      title = "Other Title",
      kind = Kind.MANGA,
      status = Status.CURRENT,
      total = null,
      links = emptyList(),
      now = NOW,
    )
    // This item moves by ones; the other item moves by a page set and a downward correction, so
    // any row carrying the other item's numbers fails the slice on sight.
    repository.increment(ITEM_ID)
    repository.increment(ITEM_ID)
    repository.log(OTHER_ITEM_ID, progress = 4)
    repository.log(OTHER_ITEM_ID, progress = 3, exact = true)

    presenter(repository).test {
      // The add's own row (a status-only change at the item's birth), then the two increments.
      val state = awaitState { it.activity.size == 3 }

      // Newest first: the second increment leads, its predecessor follows, the add trails.
      assertEquals(listOf("+1 → 7", "+1 → 6", "Current"), state.activity.map { it.summary })
      assertTrue(state.activity.all { it.badge == "Local" })
      assertTrue(
        state.activity.zipWithNext().all { (newest, older) -> newest.timestamp >= older.timestamp },
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-63: the `Tracking` summary — the count and the overall state, or `Local only` at 0 links.
   */
  @Test
  fun theTrackingSummaryReadsTheOverallState() = runTest {
    val repository = repository()
    add(repository, links = twoLinks())

    presenter(repository).test {
      assertEquals("2 trackers · Synced", awaitState { it.trackers.size == 2 }.trackingSummary)

      awaitState { it.trackers.size == 2 }.eventSink(ItemScreen.Event.Increment)
      assertEquals("2 trackers · Pending", awaitState { it.progress == 6 }.trackingSummary)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-63: a 0-link item reads `Local only` — nothing to sync. */
  @Test
  fun aZeroLinkItemReadsLocalOnly() = runTest {
    val repository = repository()
    repository.addItem(
      itemId = ITEM_ID,
      title = TITLE,
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = null,
      links = emptyList(),
      now = NOW,
    )

    presenter(repository).test {
      assertEquals("Local only", awaitState { !it.gone }.trackingSummary)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * docs/spec.md's subject display data: the page's one Bangumi read feeds the description and the
   * header's info rows — the summary, the tags, the air date, the platform, the rating and the
   * episode count (the airing anime's list takes it when the item's own total is still null) — kept
   * under the Bangumi link's own id.
   */
  @Test
  fun theSubjectReadFeedsTheDescriptionAndTheHeaderFacts() = runTest {
    val repository = repository()
    add(repository)

    presenter(repository).test {
      val state = awaitState { it.subject != null }

      assertEquals(REMOTE_ID, state.bangumiId)
      assertEquals(listOf(REMOTE_ID), subjectSource.calls)
      assertEquals("The wiki's summary.", state.subject!!.summary)
      assertEquals(listOf("日常", "TV", "漫画改"), state.subject!!.tags)
      assertEquals("2025-01-11", state.subject!!.date)
      assertEquals("TV", state.subject!!.platform)
      assertEquals(5.8, state.subject!!.score)
      assertEquals(12, state.subject!!.totalEpisodes)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The owner's round-2 review: the item page shows the same names the work's page showed — a name
   * the add flow stored that no link ever confirmed still sits under the title.
   */
  @Test
  fun theHeaderCarriesTheStoredNamesNoLinkConfirmed() = runTest {
    val repository = repository()
    repository.addItem(
      itemId = ITEM_ID,
      title = "フールナイト",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = null,
      // The link confirmed the native name only; the localized one never reached an entry.
      links =
        listOf(
          Link(
            TrackerId.BANGUMI,
            REMOTE_ID,
            confirmed =
              RemoteEntry(
                remoteId = REMOTE_ID,
                status = Status.CURRENT,
                progress = 0,
                updatedAt = NOW,
                titles = Titles(original = "フールナイト"),
              ),
          ),
        ),
      // AC-58: the pick's own names the add flow recorded, both of them.
      titles = Titles(original = "フールナイト", localized = "愚者之夜"),
      now = NOW,
    )

    presenter(repository).test {
      val state = awaitState { it.loaded && !it.gone }

      assertEquals("フールナイト", state.title)
      assertEquals(listOf("愚者之夜"), state.otherTitles)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** A failed subject read keeps the section hidden: no description, no retry line of its own. */
  @Test
  fun aFailedSubjectReadLeavesTheDescriptionHidden() = runTest {
    subjectSource.answer = TrackerResult.Failed(TrackerFailure.Transient)
    val repository = repository()
    add(repository)

    presenter(repository).test {
      val state = awaitState { it.loaded && !it.gone }

      assertNull(state.subject)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-90: without a Bangumi link the Hardcover link's book is read, and no Bangumi button. */
  @Test
  fun aBookLinkedOnlyToHardcoverReadsHardcover() = runTest {
    val repository = repository()
    add(
      repository,
      kind = Kind.BOOK,
      links = listOf(Link(TrackerId.HARDCOVER, "remote-hardcover")),
    )

    presenter(repository).test {
      val state = awaitState { it.subject != null }

      assertNull(state.bangumiId)
      assertEquals(TrackerId.HARDCOVER, state.subject!!.source)
      assertEquals(listOf(TrackerId.HARDCOVER), subjectSource.trackers)
      assertEquals(listOf("remote-hardcover"), subjectSource.calls)
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun aBangumiLinkKeepsAnsweringBesideAHardcoverOne() = runTest {
    val repository = repository()
    add(
      repository,
      kind = Kind.BOOK,
      links = listOf(Link(TrackerId.HARDCOVER, "remote-hardcover"), Link(TrackerId.BANGUMI, "7")),
    )

    presenter(repository).test {
      val state = awaitState { it.subject != null }

      assertEquals(TrackerId.BANGUMI, state.subject!!.source)
      assertEquals(listOf(TrackerId.BANGUMI), subjectSource.trackers)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-90: a Bangumi subject and a Hardcover book can share a number; the cache keeps them apart.
   */
  @Test
  fun theSessionCacheNeverAnswersOneTrackerWithAnothers() = runTest {
    subjectCache.put(TrackerId.BANGUMI, "7", SUBJECT.drawn(TrackerId.BANGUMI))
    val repository = repository()
    add(
      repository,
      kind = Kind.BOOK,
      links = listOf(Link(TrackerId.HARDCOVER, "7")),
    )

    presenter(repository).test {
      val state = awaitState { it.subject != null }

      assertEquals(TrackerId.HARDCOVER, state.subject!!.source)
      assertEquals(listOf(TrackerId.HARDCOVER), subjectSource.trackers)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** An item linked only to AniList is never asked: there is no subject read for it. */
  @Test
  fun anItemWithoutABangumiOrHardcoverLinkIsNotAsked() = runTest {
    val repository = repository()
    add(repository, links = listOf(Link(TrackerId.ANILIST, "remote-anilist")))

    presenter(repository).test {
      val state = awaitState { it.loaded && !it.gone }

      assertNull(state.bangumiId)
      assertNull(state.subject)
      assertTrue(subjectSource.calls.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** The session's cache answers a revisit without asking the source again. */
  @Test
  fun aRevisitReadsTheSubjectFromTheSessionNotTheSource() = runTest {
    val repository = repository()
    add(repository)

    presenter(repository).test {
      awaitState { it.subject != null }
      cancelAndIgnoreRemainingEvents()
    }
    subjectSource.calls.clear()

    // The second visit, the same session: the cache answers, the source is not asked again.
    presenter(repository).test {
      val state = awaitState { it.subject != null }

      assertEquals(SUBJECT.summary, state.subject!!.summary)
      assertTrue(subjectSource.calls.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The episode list's tap: progress lands at the tapped episode — Home's keypad move upward, and
   * rule 4's exact write downward, so a later row never writes anything but the tapped number.
   */
  @Test
  fun anEpisodeTapSetsTheExactProgress() = runTest {
    val repository = repository()
    add(repository, links = twoLinks())

    presenter(repository).test {
      val state = awaitState { it.trackers.isNotEmpty() }

      state.eventSink(ItemScreen.Event.SetProgress(8))
      val up = awaitState { it.progress == 8 }
      assertEquals(8, up.progress)
      for (link in repository.state().item(ITEM_ID)!!.links) {
        assertEquals(8, link.owed?.progress)
        assertFalse(link.owed!!.exact)
      }

      state.eventSink(ItemScreen.Event.SetProgress(3))
      awaitState { it.progress == 3 }
      for (link in repository.state().item(ITEM_ID)!!.links) {
        assertEquals(3, link.owed?.progress)
        assertTrue(link.owed!!.exact)
      }
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** Rule 5: the tap on the last episode completes the item, and the write carries the status. */
  @Test
  fun theTapOnTheLastEpisodeCompletesTheItem() = runTest {
    val repository = repository()
    add(repository, links = twoLinks())

    presenter(repository).test {
      awaitState { it.trackers.isNotEmpty() }.eventSink(ItemScreen.Event.SetProgress(12))

      val state = awaitState { it.status == Status.COMPLETED }

      assertEquals(12, state.progress)
      for (link in repository.state().item(ITEM_ID)!!.links) {
        assertEquals(Status.COMPLETED, link.owed?.status)
      }
      cancelAndIgnoreRemainingEvents()
    }
  }

  private companion object {
    const val ITEM_ID = "item-1"
    const val OTHER_ITEM_ID = "item-2"
    const val TITLE = "First Title"
    const val BANGUMI_COVER = "https://example.test/bangumi.jpg"
    const val TOKEN = "bangumi-token"
    const val REMOTE_ID = "remote-bangumi"

    /** docs/spec.md's subject display data, as the fake source answers it. */
    val SUBJECT =
      SubjectDetail(
        summary = "The wiki's summary.",
        tags = listOf("日常", "TV", "漫画改"),
        date = "2025-01-11",
        platform = "TV",
        score = 5.8,
        totalEpisodes = 12,
      )

    /** AC-32: two related works, one of each kind hako draws, as Bangumi labels its relations. */
    val SEQUEL =
      Relation(
        remoteId = "2001",
        kind = Kind.ANIME,
        relation = "续集",
        titles = Titles(original = "Sequel", localized = "续集标题"),
        coverUrl = "https://example.test/sequel.jpg",
      )

    val PREQUEL =
      Relation(
        remoteId = "2000",
        kind = Kind.MANGA,
        relation = "前传",
        titles = Titles(original = "Prequel", localized = "前传标题"),
      )
  }
}
