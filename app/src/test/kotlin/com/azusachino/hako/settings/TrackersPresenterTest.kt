package com.azusachino.hako.settings

import android.content.Context
import com.azusachino.hako.accounts.AccountSignIn
import com.azusachino.hako.accounts.HARDCOVER_TOKEN_PAGE
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.model.Viewer
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.importer.AniListImportScreen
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-49, AC-3 and AC-40 from the list's side: a row carries a tracker's initial and the account
 * name or *Sign in*, a signed-out row starts that tracker's sign-in, a signed-in row's sheet holds
 * Sign out, and the only token field left is Hardcover's. AC-51: *Import collection* is on each
 * sheet whose collection the import can read, and runs the import on that collection.
 */
@RunWith(RobolectricTestRunner::class)
class TrackersPresenterTest {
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
    navigator: FakeNavigator = FakeNavigator(TrackersScreen),
  ): TrackersPresenter {
    val byId = trackers.associateBy { it.id }
    val repository = newRepository(database, FakeScheduler(), byId, tokens)
    return TrackersPresenter(
      navigator = navigator,
      accountSignIn = AccountSignIn(byId, tokens, repository, clientId),
      settingsStore = RecordingSettingsStore(),
      importJob =
        ImportJob(
          bangumi = FakeCollectionSource(),
          trackers = byId,
          tokens = tokens,
          repository = repository,
          newId = { "item" },
        ),
    )
  }

  /** AC-49: three rows, each with its tracker's initial and *Sign in* while it is signed out. */
  @Test
  fun theRowsCarryEachTrackersInitialAndSignIn() = runTest {
    presenter(emptyList(), tokenStore()).test {
      val state = awaitState { it.rows.size == TrackerId.entries.size }

      assertEquals(listOf('B', 'A', 'H'), state.rows.map { it.initial })
      assertEquals(TrackerId.entries, state.rows.map { it.tracker })
      assertTrue(state.rows.all { it.supporting == "Sign in" })
      assertTrue(state.rows.none { it.signedIn })
      assertNull(state.sheet)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-49: a signed-in row carries the account name, and its sheet is where Sign out lives. */
  @Test
  fun aSignedInRowOpensItsSheetAndSignsOut() = runTest {
    val tracker =
      FakeTracker(TrackerId.ANILIST, viewerResult = TrackerResult.Ok(Viewer("test-owner")))
    val tokens = tokenStore()
    tokens.save(TrackerId.ANILIST, "test-token")

    presenter(listOf(tracker), tokens).test {
      val signedIn = awaitState { state ->
        state.rows.any { it.tracker == TrackerId.ANILIST && it.signedIn }
      }
      assertEquals(
        "test-owner",
        signedIn.rows.first { it.tracker == TrackerId.ANILIST }.supporting,
      )

      signedIn.eventSink(TrackersScreen.Event.Tap(TrackerId.ANILIST))

      val sheet = awaitState { it.sheet != null }
      assertEquals(
        TrackersScreen.Sheet.Account(TrackerId.ANILIST, "test-owner", canImport = true),
        sheet.sheet,
      )

      sheet.eventSink(TrackersScreen.Event.SignOut(TrackerId.ANILIST))

      val signedOut = awaitState { state ->
        state.sheet == null && state.rows.any { it.tracker == TrackerId.ANILIST && !it.signedIn }
      }
      assertEquals("Sign in", signedOut.rows.first { it.tracker == TrackerId.ANILIST }.supporting)
      assertNull(tokens.token(TrackerId.ANILIST))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-3: a signed-out Bangumi or AniList row starts that tracker's browser sign-in and opens no
   * sheet: the composable hands the authorize URL to the browser.
   */
  @Test
  fun aSignedOutBrowserRowOpensTheAuthorizePage() = runTest {
    presenter(emptyList(), tokenStore()).test {
      val state = awaitState { it.rows.size == TrackerId.entries.size }

      state.eventSink(TrackersScreen.Event.Tap(TrackerId.ANILIST))

      assertEquals(
        "https://anilist.co/api/v2/oauth/authorize?client_id=test-client-id&response_type=token",
        state.browserAuthorizeUrl(TrackerId.ANILIST),
      )
      // AC-3: no token field is left for AniList, so nothing but the browser is offered.
      val aniList = state.rows.first { it.tracker == TrackerId.ANILIST }
      assertTrue(aniList.browserSignIn)
      assertFalse(aniList.takesToken)
      assertNull(aniList.browserSignInBlocked)
      assertNull(state.sheet)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-3: a build without Bangumi's client id cannot open its authorize page, so the tap says which
   * property is missing instead of doing nothing.
   */
  @Test
  fun bangumiWithoutAClientIdSaysWhatIsMissing() = runTest {
    presenter(emptyList(), tokenStore()).test {
      val signedOut = awaitState { state ->
        state.rows.any { it.tracker == TrackerId.BANGUMI && it.browserSignInBlocked != null }
      }
      assertNull(signedOut.browserAuthorizeUrl(TrackerId.BANGUMI))

      signedOut.eventSink(TrackersScreen.Event.Tap(TrackerId.BANGUMI))

      val state = awaitState { it.message != null }
      assertEquals(
        TrackersScreen.Message.NotConfigured(TrackerId.BANGUMI),
        state.message,
      )
      assertNull(state.sheet)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-40: Hardcover is the one row that takes a token, and the only one with a token page. */
  @Test
  fun onlyHardcoverTakesAToken() = runTest {
    presenter(emptyList(), tokenStore()).test {
      val state = awaitState { it.rows.size == TrackerId.entries.size }

      assertFalse(state.rows.first { it.tracker == TrackerId.BANGUMI }.takesToken)
      assertFalse(state.rows.first { it.tracker == TrackerId.ANILIST }.takesToken)
      assertTrue(state.rows.first { it.tracker == TrackerId.HARDCOVER }.takesToken)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-40: Hardcover's signed-out row opens the token sheet, and the token signs it in. */
  @Test
  fun hardcoverSignsInFromItsTokenSheet() = runTest {
    val tracker =
      FakeTracker(TrackerId.HARDCOVER, viewerResult = TrackerResult.Ok(Viewer("hardcover-owner")))
    val tokens = tokenStore()

    presenter(listOf(tracker), tokens).test {
      val signedOut = awaitState { it.rows.size == TrackerId.entries.size }

      signedOut.eventSink(TrackersScreen.Event.Tap(TrackerId.HARDCOVER))

      val sheet = awaitState { it.sheet != null }
      assertEquals(
        TrackersScreen.Sheet.Token(TrackerId.HARDCOVER, HARDCOVER_TOKEN_PAGE),
        sheet.sheet,
      )

      // AC-40: a paste fills the field with the token the page shows, minus its prefix.
      sheet.eventSink(TrackersScreen.Event.PasteToken("  Bearer hc-token\n"))
      val pasted = awaitState { it.tokenInput == "hc-token" }
      assertNull(tokens.token(TrackerId.HARDCOVER))
      assertTrue(tracker.calls.isEmpty())

      // AC-2: the tap is what asks `viewer`, and the sheet closes once the token is stored.
      pasted.eventSink(TrackersScreen.Event.SignInWithToken(TrackerId.HARDCOVER))

      val signedIn = awaitState { state ->
        state.sheet == null && state.rows.any { it.tracker == TrackerId.HARDCOVER && it.signedIn }
      }
      assertEquals(
        "hardcover-owner",
        signedIn.rows.first { it.tracker == TrackerId.HARDCOVER }.supporting,
      )
      assertEquals("hc-token", tokens.token(TrackerId.HARDCOVER))
      assertTrue(signedIn.tokenInput.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-51: *Import collection* is on Bangumi's signed-in sheet — the collection the run reads — and
   * it opens Bangumi's import.
   */
  @Test
  fun theImportRunsFromTheSignedInBangumiRowsSheet() = runTest {
    val bangumi =
      FakeTracker(TrackerId.BANGUMI, viewerResult = TrackerResult.Ok(Viewer("test-owner")))
    val tokens = tokenStore()
    tokens.save(TrackerId.BANGUMI, "test-token")
    val navigator = FakeNavigator(TrackersScreen)

    presenter(listOf(bangumi), tokens, navigator = navigator).test {
      val signedIn = awaitState { state ->
        state.rows.any { it.tracker == TrackerId.BANGUMI && it.signedIn }
      }

      signedIn.eventSink(TrackersScreen.Event.Tap(TrackerId.BANGUMI))

      val sheet = awaitState { it.sheet != null }
      assertEquals(
        TrackersScreen.Sheet.Account(TrackerId.BANGUMI, "test-owner", canImport = true),
        sheet.sheet,
      )

      sheet.eventSink(TrackersScreen.Event.ImportCollection(TrackerId.BANGUMI))

      assertEquals(ImportScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-51 and AC-50: AniList's sheet carries the same action, and it opens the run that reads
   * AniList's collection — not Bangumi's, which is a different import.
   */
  @Test
  fun theImportRunsFromTheSignedInAniListsSheet() = runTest {
    val aniList =
      FakeTracker(TrackerId.ANILIST, viewerResult = TrackerResult.Ok(Viewer("test-owner")))
    val tokens = tokenStore()
    tokens.save(TrackerId.ANILIST, "test-token")
    val navigator = FakeNavigator(TrackersScreen)

    presenter(listOf(aniList), tokens, navigator = navigator).test {
      val signedIn = awaitState { state ->
        state.rows.any { it.tracker == TrackerId.ANILIST && it.signedIn }
      }

      signedIn.eventSink(TrackersScreen.Event.Tap(TrackerId.ANILIST))

      val sheet = awaitState { it.sheet != null }
      assertEquals(
        TrackersScreen.Sheet.Account(TrackerId.ANILIST, "test-owner", canImport = true),
        sheet.sheet,
      )

      sheet.eventSink(TrackersScreen.Event.ImportCollection(TrackerId.ANILIST))

      assertEquals(AniListImportScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-51: Hardcover's sheet carries no import, because Hardcover keeps no collection to read. */
  @Test
  fun hardcoversSheetCarriesNoImport() = runTest {
    val hardcover =
      FakeTracker(TrackerId.HARDCOVER, viewerResult = TrackerResult.Ok(Viewer("test-owner")))
    val tokens = tokenStore()
    tokens.save(TrackerId.HARDCOVER, "test-token")

    presenter(listOf(hardcover), tokens).test {
      val signedIn = awaitState { state ->
        state.rows.any { it.tracker == TrackerId.HARDCOVER && it.signedIn }
      }

      signedIn.eventSink(TrackersScreen.Event.Tap(TrackerId.HARDCOVER))

      val sheet = awaitState { it.sheet != null }
      assertEquals(
        TrackersScreen.Sheet.Account(TrackerId.HARDCOVER, "test-owner", canImport = false),
        sheet.sheet,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-46 and AC-49: Settings' Trackers row opens this list. The other five sections are covered by
   * [SettingsPresenterTest.everySectionOpensItsOwnScreen], which is where the shared placeholder
   * route those sections used to share was retired.
   */
  @Test
  fun theSettingsIndexOpensThisListForTrackers() = runTest {
    val navigator = FakeNavigator(SettingsScreen)
    SettingsPresenter(navigator).test {
      awaitItem().eventSink(SettingsScreen.Event.Open(SettingsSection.TRACKERS))

      assertEquals(TrackersScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  private suspend fun CircuitReceiveTurbine<TrackersScreen.State>.awaitState(
    predicate: (TrackersScreen.State) -> Boolean,
  ): TrackersScreen.State {
    repeat(10) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 10 items")
  }
}
