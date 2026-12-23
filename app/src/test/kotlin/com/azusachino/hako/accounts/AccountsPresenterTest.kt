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
 * AC-1 to AC-3 and AC-40 from the screen's side: the row shows what each tracker's `viewer`
 * answered, a refused token is neither saved nor shown as signed in, each browser button follows
 * the configured client id, and the one token field left is Hardcover's.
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

  /**
   * AC-2 and AC-40: the one token field left — Hardcover's — refuses an unauthorized token and
   * saves nothing. Bangumi and AniList have no field to paste into, so the refusal they can reach
   * is the browser's redirect (the two tests below).
   */
  @Test
  fun hardcoverRefusesAnUnauthorizedToken() =
    assertTokenRefused(TrackerId.HARDCOVER, TrackerFailure.Unauthorized)

  /** AC-2: a rejected paste is refused the same way. */
  @Test
  fun hardcoverRefusesARejectedToken() =
    assertTokenRefused(TrackerId.HARDCOVER, TrackerFailure.Rejected("400 invalid token"))

  /** AC-2: a transient failure could not check the token, says so, and saves nothing. */
  @Test fun hardcoverCouldNotCheckAToken() = assertTokenUnchecked(TrackerId.HARDCOVER)

  /**
   * AC-3: Bangumi's and AniList's token fields are gone, and a token event that names either is
   * ignored: no field, no stored token, and `viewer` is never asked.
   */
  @Test
  fun bangumiAndAniListCarryNoTokenField() = runTest {
    val trackers =
      listOf(
        FakeTracker(TrackerId.BANGUMI, viewerResult = TrackerResult.Ok(Viewer("owner"))),
        FakeTracker(TrackerId.ANILIST, viewerResult = TrackerResult.Ok(Viewer("owner"))),
        FakeTracker(TrackerId.HARDCOVER, viewerResult = TrackerResult.Ok(Viewer("owner"))),
      )
    val tokens = tokenStore()

    presenter(trackers, tokens).test {
      val state = awaitState { it.accounts.size == TrackerId.entries.size }

      assertFalse(state.accounts.first { it.tracker == TrackerId.BANGUMI }.tokenField)
      assertFalse(state.accounts.first { it.tracker == TrackerId.ANILIST }.tokenField)
      assertTrue(state.accounts.first { it.tracker == TrackerId.HARDCOVER }.tokenField)

      state.eventSink(AccountsScreen.Event.EditToken(TrackerId.ANILIST, "test-token"))
      state.eventSink(AccountsScreen.Event.SignInWithToken(TrackerId.ANILIST, "test-token"))

      // Nothing changed, so nothing was emitted, and no token reached the store or the tracker.
      expectNoEvents()
      assertNull(tokens.token(TrackerId.ANILIST))
      assertTrue(trackers.flatMap { it.calls }.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-2 and AC-40: the token the one remaining field carries is checked, then shown signed in. */
  @Test
  fun pastedHardcoverTokenSignsIn() = runTest {
    val tracker =
      FakeTracker(TrackerId.HARDCOVER, viewerResult = TrackerResult.Ok(Viewer("hardcover-owner")))
    val tokens = tokenStore()
    presenter(listOf(tracker), tokens).test {
      awaitItem().eventSink(AccountsScreen.Event.SignInWithToken(TrackerId.HARDCOVER, "test-token"))

      val signedIn = awaitSignedIn(TrackerId.HARDCOVER)

      assertEquals(
        "hardcover-owner",
        signedIn.accounts.first { it.tracker == TrackerId.HARDCOVER }.name,
      )
      assertEquals("test-token", tokens.token(TrackerId.HARDCOVER))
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

  /** AC-3: with a client id AniList's browser button is live and carries the authorize URL. */
  @Test
  fun aniListBrowserSignInIsEnabledWithAClientId() = runTest {
    presenter(emptyList(), tokenStore(), clientId = "test-client-id").test {
      val state = awaitState { it.accounts.size == TrackerId.entries.size }

      val aniList = state.accounts.first { it.tracker == TrackerId.ANILIST }
      assertTrue(aniList.browserSignIn)
      assertNull(aniList.browserSignInBlocked)
      assertEquals(
        "https://anilist.co/api/v2/oauth/authorize?client_id=test-client-id&response_type=token",
        state.browserAuthorizeUrl(TrackerId.ANILIST),
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-3: without a client id the button is disabled, explained, and paste still works. */
  @Test
  fun aniListBrowserSignInIsDisabledWithoutAClientId() = runTest {
    presenter(emptyList(), tokenStore(), clientId = null).test {
      val state = awaitState { it.accounts.size == TrackerId.entries.size }

      val aniList = state.accounts.first { it.tracker == TrackerId.ANILIST }
      assertTrue(aniList.browserSignIn)
      assertNotNull(aniList.browserSignInBlocked)
      assertNull(state.browserAuthorizeUrl(TrackerId.ANILIST))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-3: a blank client id is no client id, so the build without the key stays usable. */
  @Test
  fun aniListBrowserSignInIsDisabledWithABlankClientId() = runTest {
    presenter(emptyList(), tokenStore(), clientId = " ").test {
      val state = awaitState { it.accounts.size == TrackerId.entries.size }

      assertNotNull(
        state.accounts.first { it.tracker == TrackerId.ANILIST }.browserSignInBlocked,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-39 and AC-3: Bangumi's row carries its browser button as well, and without the client id and
   * secret the button is disabled with the reason; it has no token field to fall back to, so the
   * browser grant is its only way in.
   */
  @Test
  fun bangumiBrowserSignInIsDisabledWithoutItsClient() = runTest {
    presenter(emptyList(), tokenStore()).test {
      val state = awaitState { it.accounts.size == TrackerId.entries.size }

      val bangumi = state.accounts.first { it.tracker == TrackerId.BANGUMI }
      assertTrue(bangumi.browserSignIn)
      assertNotNull(bangumi.browserSignInBlocked)
      assertNull(state.browserAuthorizeUrl(TrackerId.BANGUMI))
      // AC-83: Hardcover also carries a browser button, disabled with the property name when no
      // client id is configured.
      val hardcover = state.accounts.first { it.tracker == TrackerId.HARDCOVER }
      assertTrue(hardcover.browserSignIn)
      assertTrue(hardcover.browserSignInBlocked.orEmpty().contains("hako.hardcover.clientId"))
      assertNull(state.browserAuthorizeUrl(TrackerId.HARDCOVER))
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

  /**
   * AC-40: a paste fills the row's field with the token the page shows, without its whitespace and
   * `Bearer ` prefix, and stops there — nothing is saved and `viewer` is never asked.
   */
  @Test
  fun pasteFillsTheFieldWithTheTrimmedTokenAndDoesNotSignIn() = runTest {
    val tracker =
      FakeTracker(TrackerId.HARDCOVER, viewerResult = TrackerResult.Ok(Viewer("hardcover-owner")))
    val tokens = tokenStore()

    presenter(listOf(tracker), tokens).test {
      // The first state is the empty one the screen starts from; wait for the rows.
      val signedOut = awaitState { state -> state.accounts.isNotEmpty() }

      signedOut.eventSink(
        AccountsScreen.Event.PasteToken(
          TrackerId.HARDCOVER,
          FakeClipboard("  Bearer hc-token\n").read(),
        ),
      )

      val state = awaitState { it.accounts.any { account -> account.tokenInput == "hc-token" } }

      val hardcover = state.accounts.first { it.tracker == TrackerId.HARDCOVER }
      assertEquals("hc-token", hardcover.tokenInput)
      assertFalse(hardcover.signedIn)
      assertTrue(tracker.calls.isEmpty())
      assertNull(tokens.token(TrackerId.HARDCOVER))
      assertNull(state.message)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-40: a bare token pastes as it is, and the field's own text signs in only when tapped. */
  @Test
  fun pasteKeepsABareTokenAndSignsInOnlyOnTheTap() = runTest {
    val tracker = FakeTracker(TrackerId.HARDCOVER, viewerResult = TrackerResult.Ok(Viewer("owner")))
    val tokens = tokenStore()

    presenter(listOf(tracker), tokens).test {
      // The first state is the empty one the screen starts from; wait for the rows.
      val signedOut = awaitState { state -> state.accounts.isNotEmpty() }

      signedOut.eventSink(
        AccountsScreen.Event.PasteToken(TrackerId.HARDCOVER, FakeClipboard("hc-token ").read()),
      )

      val pasted = awaitState { it.accounts.any { account -> account.tokenInput == "hc-token" } }
      assertNull(tokens.token(TrackerId.HARDCOVER))
      assertTrue(tracker.calls.isEmpty())

      // AC-2: the tap is what asks `viewer`, and the field is cleared once the token is stored.
      pasted.eventSink(AccountsScreen.Event.SignInWithToken(TrackerId.HARDCOVER, "hc-token"))

      val signedIn = awaitSignedIn(TrackerId.HARDCOVER)
      assertEquals("hc-token", tokens.token(TrackerId.HARDCOVER))
      assertTrue(
        signedIn.accounts.first { it.tracker == TrackerId.HARDCOVER }.tokenInput.isEmpty(),
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-40: a blank clipboard leaves the field alone instead of wiping what was typed. */
  @Test
  fun pasteFromABlankClipboardChangesNothing() = runTest {
    presenter(emptyList(), tokenStore()).test {
      // The first state is the empty one the screen starts from; wait for the rows.
      val state = awaitState { state -> state.accounts.isNotEmpty() }

      state.eventSink(AccountsScreen.Event.EditToken(TrackerId.HARDCOVER, "typed-token"))
      val typed = awaitState { it.accounts.any { account -> account.tokenInput == "typed-token" } }

      typed.eventSink(
        AccountsScreen.Event.PasteToken(TrackerId.HARDCOVER, FakeClipboard("   ").read()),
      )

      // Nothing changed, so nothing was emitted: the typed token is still in the field.
      expectNoEvents()
      assertEquals(
        "typed-token",
        typed.accounts.first { account -> account.tracker == TrackerId.HARDCOVER }.tokenInput,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-40: only Hardcover's row carries the token page to open. */
  @Test
  fun onlyTheHardcoverRowCarriesTheTokenPage() = runTest {
    presenter(emptyList(), tokenStore()).test {
      val state = awaitState { it.accounts.size == TrackerId.entries.size }

      assertEquals(
        "https://hardcover.app/account/api",
        state.accounts.first { it.tracker == TrackerId.HARDCOVER }.tokenPageUrl,
      )
      assertNull(state.accounts.first { it.tracker == TrackerId.BANGUMI }.tokenPageUrl)
      assertNull(state.accounts.first { it.tracker == TrackerId.ANILIST }.tokenPageUrl)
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

/**
 * AC-40: the fake clipboard source. The screen reads the device clipboard with Compose's API and
 * hands the text to the presenter, so a test fakes the source rather than the platform.
 */
private class FakeClipboard(private val text: String) {
  fun read(): String = text
}
