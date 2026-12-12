package com.azusachino.hako.accounts

import android.content.Context
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.model.Viewer
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.io.File
import java.util.UUID
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-1 to AC-3 from the screen's side: the row shows what each tracker's `viewer` answered, a
 * refused token is neither saved nor shown as signed in, and AniList's OAuth button follows the
 * configured client id.
 */
@RunWith(RobolectricTestRunner::class)
class AccountsPresenterTest {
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

  private fun tokenStore(): TokenStore =
    TokenStore(File(context.filesDir, "tokens-${UUID.randomUUID()}"))

  private fun presenter(
    trackers: List<FakeTracker>,
    tokens: TokenStore,
    clientId: String? = "test-client-id",
  ): AccountsPresenter {
    val byId = trackers.associateBy { it.id }
    val repository = newRepository(database, FakeScheduler(), byId, tokens)
    return AccountsPresenter(
      navigator = FakeNavigator(AccountsScreen),
      accountSignIn = AccountSignIn(byId, tokens, repository, clientId),
    )
  }

  /** AC-1: a signed-in row carries the name `viewer` returned. */
  @Test fun bangumiRowShowsTheViewerName() = assertRowShowsName(TrackerId.BANGUMI)

  @Test fun aniListRowShowsTheViewerName() = assertRowShowsName(TrackerId.ANILIST)

  @Test fun hardcoverRowShowsTheViewerName() = assertRowShowsName(TrackerId.HARDCOVER)

  /** AC-2: an unauthorized paste on each tracker is refused and never reaches the token store. */
  @Test
  fun bangumiRefusesAnUnauthorizedToken() =
    assertTokenRefused(TrackerId.BANGUMI, TrackerFailure.Unauthorized)

  @Test
  fun aniListRefusesAnUnauthorizedToken() =
    assertTokenRefused(TrackerId.ANILIST, TrackerFailure.Unauthorized)

  @Test
  fun hardcoverRefusesAnUnauthorizedToken() =
    assertTokenRefused(TrackerId.HARDCOVER, TrackerFailure.Unauthorized)

  /** AC-2: a rejected paste on each tracker is refused the same way. */
  @Test
  fun bangumiRefusesARejectedToken() =
    assertTokenRefused(TrackerId.BANGUMI, TrackerFailure.Rejected("400 invalid token"))

  @Test
  fun aniListRefusesARejectedToken() =
    assertTokenRefused(TrackerId.ANILIST, TrackerFailure.Rejected("400 invalid token"))

  @Test
  fun hardcoverRefusesARejectedToken() =
    assertTokenRefused(TrackerId.HARDCOVER, TrackerFailure.Rejected("400 invalid token"))

  /** AC-2: a transient failure could not check the token, says so, and saves nothing. */
  @Test fun bangumiCouldNotCheckAToken() = assertTokenUnchecked(TrackerId.BANGUMI)

  @Test fun aniListCouldNotCheckAToken() = assertTokenUnchecked(TrackerId.ANILIST)

  @Test fun hardcoverCouldNotCheckAToken() = assertTokenUnchecked(TrackerId.HARDCOVER)

  /** AC-1 and AC-3's fallback: a pasted AniList token is checked and then shown as signed in. */
  @Test
  fun pastedAniListTokenSignsIn() = runTest {
    val tracker =
      FakeTracker(TrackerId.ANILIST, viewerResult = TrackerResult.Ok(Viewer("anilist-owner")))
    val tokens = tokenStore()
    presenter(listOf(tracker), tokens).test {
      awaitItem().eventSink(AccountsScreen.Event.SignInWithToken(TrackerId.ANILIST, "test-token"))

      val signedIn = awaitSignedIn(TrackerId.ANILIST)

      assertEquals(
        "anilist-owner",
        signedIn.accounts.first { it.tracker == TrackerId.ANILIST }.name,
      )
      assertEquals("test-token", tokens.token(TrackerId.ANILIST))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-4: signing out from the screen deletes the token and shows the tracker as signed out. */
  @Test
  fun signOutDeletesTheToken() = runTest {
    val tracker = FakeTracker(TrackerId.BANGUMI, viewerResult = TrackerResult.Ok(Viewer("owner")))
    val tokens = tokenStore()
    tokens.save(TrackerId.BANGUMI, "test-token")
    presenter(listOf(tracker), tokens).test {
      val signedIn = awaitSignedIn(TrackerId.BANGUMI)

      signedIn.eventSink(AccountsScreen.Event.SignOut(TrackerId.BANGUMI))

      val signedOut = awaitSignedOut(TrackerId.BANGUMI)
      assertNull(signedOut.accounts.first { it.tracker == TrackerId.BANGUMI }.name)
      assertNull(tokens.token(TrackerId.BANGUMI))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-3: with a client id the OAuth button is live and carries the authorize URL. */
  @Test
  fun aniListOAuthIsEnabledWithAClientId() = runTest {
    presenter(emptyList(), tokenStore(), clientId = "test-client-id").test {
      val state = awaitItem()

      assertTrue(state.aniListOAuth.enabled)
      assertEquals(
        "https://anilist.co/api/v2/oauth/authorize?client_id=test-client-id&response_type=token",
        state.aniListOAuth.authorizeUrl,
      )
      assertNull(state.aniListOAuth.explanation)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-3: without a client id the button is disabled, explained, and paste still works. */
  @Test
  fun aniListOAuthIsDisabledWithoutAClientId() = runTest {
    presenter(emptyList(), tokenStore(), clientId = null).test {
      val state = awaitItem()

      assertFalse(state.aniListOAuth.enabled)
      assertNull(state.aniListOAuth.authorizeUrl)
      assertNotNull(state.aniListOAuth.explanation)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-3: a blank client id is no client id, so the build without the key stays usable. */
  @Test
  fun aniListOAuthIsDisabledWithABlankClientId() = runTest {
    presenter(emptyList(), tokenStore(), clientId = " ").test {
      assertFalse(awaitItem().aniListOAuth.enabled)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-2, carried from slice 7: a token that arrives through AniList's redirect is checked by
   * `viewer` exactly like a pasted one, so a rejected one says the same thing and saves nothing.
   */
  @Test
  fun aRedirectedTokenTheViewerRejectsSaysSoAndSavesNothing() = runTest {
    val tracker =
      FakeTracker(
        TrackerId.ANILIST,
        viewerResult = TrackerResult.Failed(TrackerFailure.Rejected("400 Invalid token")),
      )
    val tokens = tokenStore()
    val accountSignIn = accountSignIn(listOf(tracker), tokens)

    AccountsPresenter(navigator = FakeNavigator(AccountsScreen), accountSignIn = accountSignIn)
      .test {
        awaitItem()
        // What MainActivity does when the browser sends the grant back.
        accountSignIn.signInWithRedirect("access_token=test-bad-token&token_type=Bearer")

        val state = awaitMessage()

        assertEquals(AccountsScreen.SignInMessage.Rejected(TrackerId.ANILIST), state.message)
        assertNull(tokens.token(TrackerId.ANILIST))
        cancelAndIgnoreRemainingEvents()
      }
  }

  /**
   * The same redirect, a token AniList accepts: the row turns signed in and no message is shown.
   */
  @Test
  fun aRedirectedTokenTheViewerAcceptsSignsIn() = runTest {
    val tracker =
      FakeTracker(TrackerId.ANILIST, viewerResult = TrackerResult.Ok(Viewer("anilist-owner")))
    val tokens = tokenStore()
    val accountSignIn = accountSignIn(listOf(tracker), tokens)

    AccountsPresenter(navigator = FakeNavigator(AccountsScreen), accountSignIn = accountSignIn)
      .test {
        awaitItem()
        accountSignIn.signInWithRedirect("access_token=test-token&token_type=Bearer")

        val state = awaitSignedIn(TrackerId.ANILIST)

        assertEquals("anilist-owner", state.accounts.first { it.tracker == TrackerId.ANILIST }.name)
        assertEquals("test-token", tokens.token(TrackerId.ANILIST))
        assertNull(state.message)
        cancelAndIgnoreRemainingEvents()
      }
  }

  private fun accountSignIn(trackers: List<FakeTracker>, tokens: TokenStore): AccountSignIn {
    val byId = trackers.associateBy { it.id }
    val repository = newRepository(database, FakeScheduler(), byId, tokens)
    return AccountSignIn(byId, tokens, repository, "test-client-id")
  }

  private fun assertRowShowsName(trackerId: TrackerId): TestResult = runTest {
    val tracker = FakeTracker(trackerId, viewerResult = TrackerResult.Ok(Viewer("test-viewer")))
    val tokens = tokenStore()
    tokens.save(trackerId, "test-token")

    presenter(listOf(tracker), tokens).test {
      val state = awaitSignedIn(trackerId)

      assertEquals("test-viewer", state.accounts.first { it.tracker == trackerId }.name)
      cancelAndIgnoreRemainingEvents()
    }
  }

  private fun assertTokenRefused(
    trackerId: TrackerId,
    failure: TrackerFailure,
  ): TestResult = runTest {
    val tracker = FakeTracker(trackerId, viewerResult = TrackerResult.Failed(failure))
    val tokens = tokenStore()

    presenter(listOf(tracker), tokens).test {
      awaitItem().eventSink(AccountsScreen.Event.SignInWithToken(trackerId, "test-bad-token"))

      val state = awaitMessage()
      assertEquals(
        AccountsScreen.SignInMessage.Rejected(trackerId),
        state.message,
      )
      assertNull(tokens.token(trackerId))
      cancelAndIgnoreRemainingEvents()
    }
  }

  private fun assertTokenUnchecked(trackerId: TrackerId): TestResult = runTest {
    val tracker =
      FakeTracker(trackerId, viewerResult = TrackerResult.Failed(TrackerFailure.Transient))
    val tokens = tokenStore()

    presenter(listOf(tracker), tokens).test {
      awaitItem().eventSink(AccountsScreen.Event.SignInWithToken(trackerId, "test-token"))

      val state = awaitMessage()
      assertEquals(
        AccountsScreen.SignInMessage.CouldNotCheck(trackerId),
        state.message,
      )
      assertNull(tokens.token(trackerId))
      cancelAndIgnoreRemainingEvents()
    }
  }

  private suspend fun CircuitReceiveTurbine<AccountsScreen.State>.awaitSignedIn(
    tracker: TrackerId,
  ): AccountsScreen.State = awaitState { state ->
    state.accounts.any { it.tracker == tracker && it.signedIn }
  }

  private suspend fun CircuitReceiveTurbine<AccountsScreen.State>.awaitSignedOut(
    tracker: TrackerId,
  ): AccountsScreen.State = awaitState { state ->
    state.accounts.any { it.tracker == tracker && !it.signedIn }
  }

  private suspend fun CircuitReceiveTurbine<AccountsScreen.State>.awaitMessage():
    AccountsScreen.State = awaitState { state -> state.message != null }

  private suspend fun CircuitReceiveTurbine<AccountsScreen.State>.awaitState(
    predicate: (AccountsScreen.State) -> Boolean,
  ): AccountsScreen.State {
    repeat(10) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 10 items")
  }
}
