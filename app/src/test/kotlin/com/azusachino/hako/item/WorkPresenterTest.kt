package com.azusachino.hako.item

import android.content.Context
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.add.AddSheetPresenter
import com.azusachino.hako.add.ItemSetup
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.trackers.SubjectDetail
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * A remote work's page (owner request 2026-12-20): *Add to tracking* opens the add sheet hosted
 * over the page itself — never a pushed screen (the owner's round-2 review) — with the very pick
 * the tap handed the page, and once the library links the work, the page becomes the item's page
 * (the owner's round-2 review: no leaving and re-entering). A Bangumi work asks its subject once —
 * the session's cache answering a revisit — and an AniList work is drawn from its row alone, never
 * asked.
 */
@RunWith(RobolectricTestRunner::class)
class WorkPresenterTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var scheduler: FakeScheduler
  private lateinit var tokens: TokenStore
  private lateinit var bangumi: FakeRelatedTracker
  private val subjectSource = FakeSubjectSource()
  private val subjectCache = SubjectSessionCache()

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    scheduler = FakeScheduler()
    tokens = TokenStore(File(context.filesDir, "tokens-${UUID.randomUUID()}"))
    bangumi = FakeRelatedTracker(TrackerId.BANGUMI)
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun repository(): HakoRepository = newRepository(database, scheduler)

  private fun presenter(
    navigator: FakeNavigator,
    screen: WorkScreen,
    repository: HakoRepository,
  ): WorkPresenter =
    WorkPresenter(
      navigator,
      screen,
      repository,
      subjectSource,
      subjectCache,
      // The hosted sheet over the same fake, the way the item's page binds its own presenters.
      AddSheetPresenter(
        ItemSetup(mapOf(TrackerId.BANGUMI to bangumi), tokens, repository),
        TrackerPluginRegistry(FakeStore()),
        tokens,
      ),
    )

  private suspend fun CircuitReceiveTurbine<WorkScreen.State>.awaitState(
    predicate: (WorkScreen.State) -> Boolean,
  ): WorkScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  @Test
  fun addOpensThePrefilledSheetWithTheTapSOwnPick() = runTest {
    val navigator = FakeNavigator(WORK)
    presenter(navigator, WORK, repository()).test {
      awaitItem().eventSink(WorkScreen.Event.Add)

      // The sheet is the page's own state — the pick's row inside it — not a pushed screen.
      val state = awaitState { it.add?.picked != null }

      assertEquals(PICK.remoteId, state.add!!.picked!!.remoteId)
      assertEquals(PICK.tracker, state.add!!.picked!!.tracker)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The owner's round-2 review: after *Add to Collection* the page becomes the saved item's page —
   * the work screen comes off the stack and the item's own takes its place, so back lands where the
   * tap started.
   */
  @Test
  fun afterAddToCollectionThePageBecomesTheSavedItem() = runTest {
    val navigator = FakeNavigator(WORK)
    val repository = repository()
    presenter(navigator, WORK, repository).test {
      awaitItem().eventSink(WorkScreen.Event.Add)

      val sheet = awaitState { it.add?.picked != null }.add!!
      sheet.eventSink(AddScreen.Event.AddToCollection)

      navigator.awaitPop()
      // The save mints the item's own id; what the page becomes is that item's page.
      val screen = navigator.awaitNextScreen()
      assertTrue("the page became an item's page, not $screen", screen is ItemScreen)
      val saved = repository.state().item((screen as ItemScreen).itemId)!!
      assertTrue(
        "the saved item links this work",
        saved.links.any { it.tracker == TrackerId.BANGUMI && it.remoteId == WORK.remoteId },
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The same answer however the link arrived: the library holding an item linked to this tracker +
   * remote id is the page's whole condition — a pull landing it turns the page too.
   */
  @Test
  fun theLibraryLinkingTheWorkTurnsThePageIntoItsItem() = runTest {
    val navigator = FakeNavigator(WORK)
    val repository = repository()
    presenter(navigator, WORK, repository).test {
      // The work's own page first: nothing in the library links it yet.
      awaitItem()

      repository.addItem(
        itemId = SAVED_ITEM_ID,
        title = "愚者之夜",
        kind = Kind.ANIME,
        status = Status.CURRENT,
        total = null,
        links = listOf(Link(TrackerId.BANGUMI, WORK.remoteId)),
        now = NOW,
      )

      navigator.awaitPop()
      assertEquals(ItemScreen(SAVED_ITEM_ID), navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun backPops() = runTest {
    val navigator = FakeNavigator(WORK)
    presenter(navigator, WORK, repository()).test {
      awaitItem().eventSink(WorkScreen.Event.Back)

      navigator.awaitPop()
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** The page draws what the tapped row carried, the headline and the pick's other names. */
  @Test
  fun thePageCarriesTheRowItWasOpenedWith() = runTest {
    presenter(FakeNavigator(WORK), WORK, repository()).test {
      val state = awaitItem()

      assertEquals("SAKAMOTO DAYS", state.title)
      assertEquals(PICK.coverUrl, state.coverUrl)
      assertEquals(Kind.ANIME, state.kind)
      assertEquals(11, state.total)
      // The pick's own names beside the headline, the headline itself dropped, each one once.
      assertEquals(listOf("坂本日常"), state.otherNames)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** docs/spec.md's subject data: a Bangumi work asks its subject and draws the facts. */
  @Test
  fun aBangumiWorkAsksItsSubjectAndCarriesTheFacts() = runTest {
    presenter(FakeNavigator(WORK), WORK, repository()).test {
      val state = awaitState { it.subject != null }

      assertEquals("496617", state.bangumiId)
      assertEquals(listOf("496617"), subjectSource.calls)
      assertEquals("The wiki's summary.", state.subject!!.summary)
      assertEquals(listOf("日常", "TV", "漫画改"), state.subject!!.tags)
      assertEquals(5.8, state.subject!!.score)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** The session's cache answers a revisit of the same work without asking again. */
  @Test
  fun aRevisitReadsTheSubjectFromTheSessionNotTheSource() = runTest {
    presenter(FakeNavigator(WORK), WORK, repository()).test {
      awaitState { it.subject != null }
      cancelAndIgnoreRemainingEvents()
    }
    subjectSource.calls.clear()

    presenter(FakeNavigator(WORK), WORK, repository()).test {
      val state = awaitState { it.subject != null }

      assertEquals("The wiki's summary.", state.subject!!.summary)
      assertTrue(subjectSource.calls.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** A failed subject read keeps the description hidden; the page itself still stands. */
  @Test
  fun aFailedSubjectReadLeavesTheDescriptionHidden() = runTest {
    subjectSource.answer = TrackerResult.Failed(TrackerFailure.Transient)

    presenter(FakeNavigator(WORK), WORK, repository()).test {
      val state = awaitItem()

      assertNull(state.subject)
      assertEquals("496617", state.bangumiId)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** An AniList work is drawn from its row alone: no subject to ask, no Bangumi id. */
  @Test
  fun anAniListWorkIsNeverAsked() = runTest {
    presenter(FakeNavigator(ANILIST_WORK), ANILIST_WORK, repository()).test {
      val state = awaitItem()

      assertNull(state.bangumiId)
      assertNull(state.subject)
      assertTrue(subjectSource.calls.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  private companion object {
    /** The item the sheet's save writes, or the library already holds in the pull case. */
    const val SAVED_ITEM_ID = "item-saved"

    val PICK =
      AddScreen.Prefill(
        tracker = TrackerId.BANGUMI,
        remoteId = "496617",
        kind = Kind.ANIME,
        title = "坂本日常",
        original = "SAKAMOTO DAYS",
        coverUrl = "https://example.test/cover.jpg",
        total = 11,
        names = AddScreen.Prefill.Names(original = "SAKAMOTO DAYS", localized = "坂本日常"),
      )

    val WORK =
      WorkScreen(
        tracker = TrackerId.BANGUMI,
        remoteId = "496617",
        // The tapped row's own headline — the native name first.
        title = "SAKAMOTO DAYS",
        pick = PICK,
      )

    val ANILIST_WORK =
      WorkScreen(
        tracker = TrackerId.ANILIST,
        remoteId = "3002",
        title = "Romaji Only Two",
        pick =
          AddScreen.Prefill(
            tracker = TrackerId.ANILIST,
            remoteId = "3002",
            kind = Kind.ANIME,
            title = "Romaji Only Two",
          ),
      )

    val SUBJECT =
      SubjectDetail(
        summary = "The wiki's summary.",
        tags = listOf("日常", "TV", "漫画改"),
        date = "2025-01-11",
        platform = "TV",
        score = 5.8,
        totalEpisodes = 11,
      )
  }

  private class FakeSubjectSource(
    var answer: TrackerResult<SubjectDetail> = TrackerResult.Ok(SUBJECT),
  ) : SubjectSource {
    val calls = mutableListOf<String>()

    override suspend fun subject(
      tracker: TrackerId,
      remoteId: String,
    ): TrackerResult<SubjectDetail> {
      calls += remoteId
      return answer
    }
  }

  private class FakeStore(initial: Settings = Settings()) : SettingsStore {
    private val state = MutableStateFlow(initial)

    override val settings: Flow<Settings> = state

    override suspend fun update(transform: (Settings) -> Settings) {
      state.value = transform(state.value)
    }
  }
}
