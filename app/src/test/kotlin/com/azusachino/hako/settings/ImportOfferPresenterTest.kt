package com.azusachino.hako.settings

import android.content.Context
import com.azusachino.hako.accounts.AccountSignIn
import com.azusachino.hako.accounts.SignInResult
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.importer.ImportJob
import com.azusachino.hako.importer.ImportScreen
import com.azusachino.hako.settings.trackers.TrackersPresenter
import com.azusachino.hako.settings.trackers.TrackersScreen
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.io.File
import java.util.UUID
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
 * AC-50 from the offer's side: the first sign-in to Bangumi or AniList asks once, carrying that
 * collection's size; accepting runs the existing import, declining creates nothing, and a later
 * sign-in is offered nothing because the answer is in [SettingsStore].
 */
@RunWith(RobolectricTestRunner::class)
class ImportOfferPresenterTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
  }

  @After
  fun tearDown() {
    database.close()
  }

  /** One Trackers screen, with the pieces a test needs to read back what it stored. */
  private class Session(
    val presenter: TrackersPresenter,
    val navigator: FakeNavigator,
    val store: RecordingSettingsStore,
    val accountSignIn: AccountSignIn,
    val repository: HakoRepository,
  )

  private fun tokens(): TokenStore =
    TokenStore(File(context.filesDir, "tokens-${UUID.randomUUID()}"))

  private fun session(
    trackers: Map<TrackerId, Tracker>,
    tokens: TokenStore = tokens(),
    store: RecordingSettingsStore = RecordingSettingsStore(),
    source: FakeCollectionSource = FakeCollectionSource(),
  ): Session {
    val repository = newRepository(database, FakeScheduler(), tokens = tokens)
    val accountSignIn =
      AccountSignIn(trackers, tokens, repository, aniListClientId = "test-client-id")
    val navigator = FakeNavigator(TrackersScreen)
    val job =
      ImportJob(
        source = source,
        trackers = trackers,
        tokens = tokens,
        repository = repository,
        newId = { "item" },
      )
    return Session(
      presenter = TrackersPresenter(navigator, accountSignIn, store, job),
      navigator = navigator,
      store = store,
      accountSignIn = accountSignIn,
      repository = repository,
    )
  }

  /** AC-50: the first AniList sign-in asks with its anime and manga titles counted together. */
  @Test
  fun theFirstAniListSignInOffersItsCollection() = runTest {
    val aniList =
      CountingTracker(
        TrackerId.ANILIST,
        mapOf(Kind.ANIME to entries(2, "anime-"), Kind.MANGA to entries(3, "manga-")),
      )
    val tokens = tokens()
    tokens.save(TrackerId.ANILIST, "test-token")
    val session = session(mapOf(TrackerId.ANILIST to aniList), tokens = tokens)

    session.presenter.test {
      val offered = awaitState { it.offer != null }

      assertEquals(TrackersScreen.Offer(TrackerId.ANILIST, 5), offered.offer)
      assertEquals("Bring in your 5 titles from AniList?", offered.offer?.question)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-50: Bangumi's N is the collection the import itself would read. */
  @Test
  fun theFirstBangumiSignInOffersTheCollectionTheImportReads() = runTest {
    val tokens = tokens()
    tokens.save(TrackerId.BANGUMI, "test-token")
    val source = FakeCollectionSource(collected(4))
    val session =
      session(
        mapOf(TrackerId.BANGUMI to CountingTracker(TrackerId.BANGUMI, emptyMap())),
        tokens = tokens,
        source = source,
      )

    session.presenter.test {
      val offered = awaitState { it.offer != null }

      assertEquals(TrackersScreen.Offer(TrackerId.BANGUMI, 4), offered.offer)
      assertEquals("Bring in your 4 titles from Bangumi?", offered.offer?.question)
      assertEquals(1, source.reads)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-50: accepting records the answer and runs the import, where AC-36's matches start ticked.
   */
  @Test
  fun acceptingTheOfferRecordsItAndRunsTheImport() = runTest {
    val tokens = tokens()
    tokens.save(TrackerId.ANILIST, "test-token")
    val session =
      session(
        mapOf(
          TrackerId.ANILIST to
            CountingTracker(TrackerId.ANILIST, mapOf(Kind.ANIME to entries(2, "anime-"))),
        ),
        tokens = tokens,
      )

    session.presenter.test {
      val offered = awaitState { it.offer != null }

      offered.eventSink(TrackersScreen.Event.AcceptOffer)

      assertEquals(ImportScreen, session.navigator.awaitNextScreen())
      val answered = awaitState { it.offer == null }
      assertNull(answered.offer)
      assertEquals(setOf(TrackerId.ANILIST), session.store.stored.importOfferAnswered)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-50: declining creates nothing and records the same answer, so the offer is made once. */
  @Test
  fun decliningTheOfferCreatesNothingAndRecordsTheAnswer() = runTest {
    val tokens = tokens()
    tokens.save(TrackerId.ANILIST, "test-token")
    val session =
      session(
        mapOf(
          TrackerId.ANILIST to
            CountingTracker(TrackerId.ANILIST, mapOf(Kind.ANIME to entries(2, "anime-"))),
        ),
        tokens = tokens,
      )

    session.presenter.test {
      awaitState { it.offer != null }.eventSink(TrackersScreen.Event.DeclineOffer)

      awaitState { it.offer == null }

      assertEquals(setOf(TrackerId.ANILIST), session.store.stored.importOfferAnswered)
      // AC-50: nothing was imported, so the library is still empty and no link was made.
      assertTrue(session.repository.state().items.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-50: the answer is the store's, not the session's — a later sign-in to the same tracker is
   * offered nothing.
   */
  @Test
  fun aLaterSignInOffersNothing() = runTest {
    val tokens = tokens()
    tokens.save(TrackerId.ANILIST, "test-token")
    val session =
      session(
        mapOf(
          TrackerId.ANILIST to
            CountingTracker(TrackerId.ANILIST, mapOf(Kind.ANIME to entries(2, "anime-"))),
        ),
        tokens = tokens,
      )

    session.presenter.test {
      awaitState { it.offer != null }.eventSink(TrackersScreen.Event.DeclineOffer)
      awaitState { it.offer == null }

      // Signing out and back in is another sign-in of the same tracker.
      session.accountSignIn.signOut(TrackerId.ANILIST)
      awaitState { state -> state.rows.any { it.tracker == TrackerId.ANILIST && !it.signedIn } }

      val signedIn = session.accountSignIn.signIn(TrackerId.ANILIST, "test-token")
      assertTrue(signedIn is SignInResult.SignedIn)

      val settled = awaitState { state ->
        state.rows.any { it.tracker == TrackerId.ANILIST && it.signedIn }
      }
      assertNull(settled.offer)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-50: Hardcover's sign-in is not offered the import, because no collection comes from it. */
  @Test
  fun hardcoversSignInOffersNothing() = runTest {
    val tokens = tokens()
    tokens.save(TrackerId.HARDCOVER, "test-token")
    val session =
      session(
        mapOf(TrackerId.HARDCOVER to CountingTracker(TrackerId.HARDCOVER, emptyMap())),
        tokens = tokens,
      )

    session.presenter.test {
      val signedIn = awaitState { state ->
        state.rows.any { it.tracker == TrackerId.HARDCOVER && it.signedIn }
      }

      assertNull(signedIn.offer)
      assertEquals(emptySet<TrackerId>(), session.store.stored.importOfferAnswered)
      cancelAndIgnoreRemainingEvents()
    }
  }

  private suspend fun CircuitReceiveTurbine<TrackersScreen.State>.awaitState(
    predicate: (TrackersScreen.State) -> Boolean,
  ): TrackersScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }
}
