package com.azusachino.hako.accounts

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.browser.auth.AuthTabIntent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.azusachino.hako.HakoApplication
import com.azusachino.hako.MainActivity
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.model.Viewer
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.settings.trackers.TrackersScreen
import com.azusachino.hako.settings.trackers.TrackersUi
import com.azusachino.hako.trackers.BangumiAuth
import com.azusachino.hako.trackers.HardcoverAuth
import com.azusachino.hako.ui.theme.HakoTheme
import com.slack.circuit.test.FakeNavigator
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.File
import java.net.URLEncoder
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * AC-84: Auth Tab for Bangumi, AniList, and Hardcover sign-ins — result, cancel, Custom Tabs
 * fallback in both orderings, single-delivery deduplication, activity recreation (including after
 * process death and with an older launch intent), no-browser handling, and screen wiring.
 */
@RunWith(RobolectricTestRunner::class)
class AuthTabSignInTest {
  @get:Rule val compose = createComposeRule()

  private lateinit var database: HakoDatabase
  private lateinit var tokens: TokenStore

  @Before
  fun setUp() {
    val context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    tokens = TokenStore(File(context.filesDir, "tokens-${UUID.randomUUID()}"))
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun harness(
    bangumiExchanges: MutableList<String> = mutableListOf(),
    hardcoverExchanges: MutableList<String> = mutableListOf(),
  ): Harness {
    val bangumiTracker =
      FakeTracker(TrackerId.BANGUMI, viewerResult = TrackerResult.Ok(Viewer("bgm-owner")))
    val aniListTracker =
      FakeTracker(TrackerId.ANILIST, viewerResult = TrackerResult.Ok(Viewer("al-owner")))
    val hardcoverTracker =
      FakeTracker(TrackerId.HARDCOVER, viewerResult = TrackerResult.Ok(Viewer("hc-owner")))
    val trackers =
      mapOf(
        TrackerId.BANGUMI to bangumiTracker,
        TrackerId.ANILIST to aniListTracker,
        TrackerId.HARDCOVER to hardcoverTracker,
      )
    val repo = newRepository(database, FakeScheduler(), trackers, tokens)
    val bangumiEngine = MockEngine { request ->
      bangumiExchanges += request.url.toString()
      respond(
        """{"access_token":"bgm-at","refresh_token":"bgm-rt","expires_in":604800}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType, "application/json"),
      )
    }
    val hardcoverEngine = MockEngine { request ->
      hardcoverExchanges += request.url.toString()
      respond(
        """{"access_token":"hc-at","refresh_token":"hc-rt","expires_in":604800,"token_type":"Bearer"}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType, "application/json"),
      )
    }
    val bangumiSession =
      BangumiSession(
        auth = BangumiAuth(bangumiEngine),
        store = tokens,
        clientId = "bgm-client",
        clientSecret = "bgm-secret",
        clock = { NOW },
      )
    val hardcoverSession =
      HardcoverSession(
        auth = HardcoverAuth(hardcoverEngine),
        store = tokens,
        clientId = "hc-client",
        clock = { NOW },
      )
    val signIn =
      AccountSignIn(
        trackers = trackers,
        tokenStore = tokens,
        repository = repo,
        aniListClientId = "al-client",
        bangumi = bangumiSession,
        hardcover = hardcoverSession,
      )
    return Harness(
      signIn = signIn,
      bangumiTracker = bangumiTracker,
      aniListTracker = aniListTracker,
      hardcoverTracker = hardcoverTracker,
      bangumiExchanges = bangumiExchanges,
      hardcoverExchanges = hardcoverExchanges,
    )
  }

  @Test
  fun authTabResultOkSignsInAllThreeTrackersByHost() = runTest {
    val h = harness()

    // AniList
    val aniListResult =
      h.signIn.handleAuthTabResult(
        resultCode = AuthTabIntent.RESULT_OK,
        resultUri = Uri.parse("hako://anilist-auth#access_token=al-at"),
      )
    assertEquals(SignInResult.SignedIn("al-owner"), aniListResult)
    assertEquals("al-at", tokens.token(TrackerId.ANILIST))

    // Bangumi
    val bgmUrl = checkNotNull(h.signIn.beginBangumiSignIn())
    val bgmState = checkNotNull(Uri.parse(bgmUrl).getQueryParameter("state"))
    val bgmResult =
      h.signIn.handleAuthTabResult(
        resultCode = AuthTabIntent.RESULT_OK,
        resultUri = Uri.parse("hako://bangumi-auth?code=bgm-code&state=$bgmState"),
      )
    assertEquals(SignInResult.SignedIn("bgm-owner"), bgmResult)
    assertEquals("bgm-at", tokens.token(TrackerId.BANGUMI))

    // Hardcover
    val hcUrl = checkNotNull(h.signIn.beginHardcoverSignIn())
    val hcState = checkNotNull(Uri.parse(hcUrl).getQueryParameter("state"))
    val iss = URLEncoder.encode(HardcoverAuth.ISSUER, "UTF-8")
    val hcResult =
      h.signIn.handleAuthTabResult(
        resultCode = AuthTabIntent.RESULT_OK,
        resultUri = Uri.parse("hako://hardcover-auth?code=hc-code&state=$hcState&iss=$iss"),
      )
    assertEquals(SignInResult.SignedIn("hc-owner"), hcResult)
    assertEquals("hc-at", tokens.token(TrackerId.HARDCOVER))
  }

  @Test
  fun authTabCancelShowsNoErrorAndKeepsPendingAttempt() = runTest {
    val h = harness()
    val bgmUrl = checkNotNull(h.signIn.beginBangumiSignIn())
    val bgmState = checkNotNull(Uri.parse(bgmUrl).getQueryParameter("state"))

    val result =
      h.signIn.handleAuthTabResult(
        resultCode = AuthTabIntent.RESULT_CANCELED,
        resultUri = null,
      )

    assertNull(result)
    assertNull(h.signIn.redirectResult.value)

    val signedIn =
      h.signIn.handleRedirectUri(Uri.parse("hako://bangumi-auth?code=bgm-code&state=$bgmState"))
    assertEquals(SignInResult.SignedIn("bgm-owner"), signedIn)
    assertEquals("bgm-at", tokens.token(TrackerId.BANGUMI))
  }

  @Test
  fun fallbackRedirectThenCancelKeepsFinishedSignInResult() = runTest {
    val h = harness()
    val bgmUrl = checkNotNull(h.signIn.beginBangumiSignIn())
    val bgmState = checkNotNull(Uri.parse(bgmUrl).getQueryParameter("state"))

    // Custom Tabs fallback: redirect arrives in onNewIntent first.
    val signedIn =
      h.signIn.handleRedirectUri(Uri.parse("hako://bangumi-auth?code=bgm-code&state=$bgmState"))
    assertEquals(SignInResult.SignedIn("bgm-owner"), signedIn)

    // Launcher separately reports cancel afterwards; must not overwrite the finished result.
    val cancelled =
      h.signIn.handleAuthTabResult(
        resultCode = AuthTabIntent.RESULT_CANCELED,
        resultUri = null,
      )

    assertNull(cancelled)
    assertEquals(SignInResult.SignedIn("bgm-owner"), h.signIn.redirectResult.value?.result)
    assertEquals("bgm-at", tokens.token(TrackerId.BANGUMI))
  }

  @Test
  fun fallbackCancelThenRedirectKeepsPendingAttemptAndSignsIn() = runTest {
    val h = harness()
    val hcUrl = checkNotNull(h.signIn.beginHardcoverSignIn())
    val hcState = checkNotNull(Uri.parse(hcUrl).getQueryParameter("state"))
    val iss = URLEncoder.encode(HardcoverAuth.ISSUER, "UTF-8")

    // Custom Tabs fallback: launcher reports cancel before onNewIntent delivers the redirect.
    assertNull(
      h.signIn.handleAuthTabResult(
        resultCode = AuthTabIntent.RESULT_CANCELED,
        resultUri = null,
      ),
    )

    val signedIn =
      h.signIn.handleRedirectUri(
        Uri.parse("hako://hardcover-auth?code=hc-code&state=$hcState&iss=$iss"),
      )

    assertEquals(SignInResult.SignedIn("hc-owner"), signedIn)
    assertEquals("hc-at", tokens.token(TrackerId.HARDCOVER))
  }

  @Test
  fun sameRedirectTwiceIsHandledOnceAcrossAuthTabAndOnNewIntent() = runTest {
    val h = harness()

    // AniList: Auth Tab then onNewIntent -> viewer asked once.
    val alUri = Uri.parse("hako://anilist-auth#access_token=al-at-once")
    assertEquals(
      SignInResult.SignedIn("al-owner"),
      h.signIn.handleAuthTabResult(AuthTabIntent.RESULT_OK, alUri),
    )
    assertNull(h.signIn.handleRedirectUri(alUri))
    assertEquals(1, h.aniListTracker.calls.count { it == "viewer" })

    // Bangumi: onNewIntent then Auth Tab -> exchanged once, no Mismatched over SignedIn.
    val bgmUrl = checkNotNull(h.signIn.beginBangumiSignIn())
    val bgmState = checkNotNull(Uri.parse(bgmUrl).getQueryParameter("state"))
    val bgmUri = Uri.parse("hako://bangumi-auth?code=bgm-code&state=$bgmState")
    assertEquals(SignInResult.SignedIn("bgm-owner"), h.signIn.handleRedirectUri(bgmUri))
    assertNull(h.signIn.handleAuthTabResult(AuthTabIntent.RESULT_OK, bgmUri))
    assertEquals(1, h.bangumiExchanges.size)
    assertEquals(SignInResult.SignedIn("bgm-owner"), h.signIn.redirectResult.value?.result)
  }

  @Test
  fun recreationWithOldIntentIncludingAfterProcessDeathDoesNotRehandleRedirect() {
    val redirectUri = Uri.parse("hako://bangumi-auth?code=old-code&state=old-state")
    val intent = Intent(Intent.ACTION_VIEW, redirectUri)
    val app = RuntimeEnvironment.getApplication() as HakoApplication
    val changesInitial = app.graph.accountSignIn.changes.value

    val first = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
    shadowOf(RuntimeEnvironment.getApplication().mainLooper).idle()
    val changesAfterFirst = app.graph.accountSignIn.changes.value
    assertEquals(
      "expected first MainActivity to handle the redirect once",
      changesInitial + 1,
      changesAfterFirst,
    )

    val saved = Bundle()
    first.saveInstanceState(saved)
    first.destroy()

    // Saved state must never persist the raw redirect URI, code, or state.
    val savedValues =
      saved.keySet().flatMap { key ->
        buildList {
          saved.getString(key)?.let(::add)
          saved.getStringArrayList(key)?.let(::addAll)
        }
      }
    assertTrue(savedValues.isNotEmpty())
    assertTrue(
      savedValues.none {
        it.contains("old-code") || it.contains("old-state") || it.contains("hako://")
      },
    )

    // Simulate process death: clear AccountSignIn's in-memory dedup so only savedInstanceState
    // protects the recreated activity from re-handling the old launch intent.
    app.graph.accountSignIn.clearHandledRedirectsForTest()

    val second =
      Robolectric.buildActivity(MainActivity::class.java, intent).create(saved).start().resume()
    shadowOf(RuntimeEnvironment.getApplication().mainLooper).idle()
    second.destroy()

    assertEquals(changesAfterFirst, app.graph.accountSignIn.changes.value)
  }

  @Test
  fun recreationWithOlderLaunchIntentAfterNewIntentDoesNotRehandleRedirect() {
    val intentA = Intent(Intent.ACTION_VIEW, Uri.parse("hako://bangumi-auth?code=code-a&state=sa"))
    val intentB = Intent(Intent.ACTION_VIEW, Uri.parse("hako://bangumi-auth?code=code-b&state=sb"))
    val app = RuntimeEnvironment.getApplication() as HakoApplication
    val changesInitial = app.graph.accountSignIn.changes.value

    val first = Robolectric.buildActivity(MainActivity::class.java, intentA).setup()
    shadowOf(RuntimeEnvironment.getApplication().mainLooper).idle()
    assertEquals(changesInitial + 1, app.graph.accountSignIn.changes.value)

    first.newIntent(intentB)
    shadowOf(RuntimeEnvironment.getApplication().mainLooper).idle()
    val changesAfterB = app.graph.accountSignIn.changes.value
    assertEquals(changesInitial + 2, changesAfterB)

    val saved = Bundle()
    first.saveInstanceState(saved)
    first.destroy()

    // Simulate process death: clear AccountSignIn's in-memory dedup so only savedInstanceState
    // protects the recreated activity from re-handling the older launch intent A.
    app.graph.accountSignIn.clearHandledRedirectsForTest()

    val second =
      Robolectric.buildActivity(MainActivity::class.java, intentA).create(saved).start().resume()
    shadowOf(RuntimeEnvironment.getApplication().mainLooper).idle()
    second.destroy()

    assertEquals(changesAfterB, app.graph.accountSignIn.changes.value)
  }

  @Test
  fun noBrowserShowsMessageAndDoesNotCrash() {
    val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
    val activity = controller.get()
    val app = RuntimeEnvironment.getApplication() as HakoApplication

    activity.openAuthTab(
      tracker = TrackerId.BANGUMI,
      url = "https://bgm.tv/oauth/authorize?client_id=test",
      launcher = { throw ActivityNotFoundException("no browser") },
    )

    val outcome = app.graph.accountSignIn.redirectResult.value
    assertEquals(TrackerId.BANGUMI, outcome?.tracker)
    assertEquals(SignInResult.NoBrowser, outcome?.result)

    val presenter = AccountsPresenter(FakeNavigator(AccountsScreen), app.graph.accountSignIn)
    compose.setContent {
      HakoTheme {
        AccountsUi().Content(presenter.present(), androidx.compose.ui.Modifier)
      }
    }
    compose.waitForIdle()
    compose
      .onNodeWithText("No browser is installed to sign in with Bangumi.")
      .performScrollTo()
      .assertExists()
    controller.destroy()
  }

  @Test
  fun mainActivityLaunchesAuthTabIntentWithHakoScheme() {
    val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
    val activity = controller.get()

    activity.openAuthTab(
      tracker = TrackerId.ANILIST,
      url = "https://anilist.co/api/v2/oauth/authorize?client_id=test&response_type=token",
    )

    val started = shadowOf(activity).nextStartedActivityForResult?.intent
    assertNotNull("expected AuthTabIntent to be launched", started)
    assertTrue(started!!.getBooleanExtra(AuthTabIntent.EXTRA_LAUNCH_AUTH_TAB, false))
    assertEquals(
      AUTH_REDIRECT_SCHEME,
      started.getStringExtra(AuthTabIntent.EXTRA_REDIRECT_SCHEME),
    )
    controller.destroy()
  }

  @Test
  fun trackersAndAccountsScreensUseAuthTabForAuthorizeAndKeepOrdinaryLinks() {
    val openedAuthTabs = mutableListOf<Pair<TrackerId, String>>()
    val openedOrdinaryLinks = mutableListOf<String>()
    val fakeUriHandler =
      object : UriHandler {
        override fun openUri(uri: String) {
          openedOrdinaryLinks += uri
        }
      }
    val fakeAuthTabOpener = AuthTabOpener { tracker, url -> openedAuthTabs += tracker to url }

    val accountsState =
      AccountsScreen.State(
        accounts =
          listOf(
            AccountsScreen.Account(TrackerId.BANGUMI, name = null, browserSignIn = true),
            AccountsScreen.Account(TrackerId.ANILIST, name = null, browserSignIn = true),
            AccountsScreen.Account(
              TrackerId.HARDCOVER,
              name = null,
              tokenField = true,
              tokenPageUrl = HARDCOVER_TOKEN_PAGE,
              browserSignIn = true,
            ),
          ),
        browserAuthorizeUrl = { tracker -> "https://auth.example/${tracker.name.lowercase()}" },
        message = null,
        eventSink = {},
      )

    compose.setContent {
      HakoTheme {
        CompositionLocalProvider(
          LocalAuthTabOpener provides fakeAuthTabOpener,
          LocalUriHandler provides fakeUriHandler,
        ) {
          AccountsUi().Content(accountsState, androidx.compose.ui.Modifier)
        }
      }
    }

    compose.onNodeWithText("Sign in with Bangumi").performScrollTo().performClick()
    compose.onNodeWithText("Sign in with AniList").performScrollTo().performClick()
    compose.onNodeWithText("Sign in with Hardcover").performScrollTo().performClick()
    compose.onNodeWithText("Get a token").performScrollTo().performClick()

    assertEquals(
      listOf(
        TrackerId.BANGUMI to "https://auth.example/bangumi",
        TrackerId.ANILIST to "https://auth.example/anilist",
        TrackerId.HARDCOVER to "https://auth.example/hardcover",
      ),
      openedAuthTabs,
    )
    assertEquals(listOf(HARDCOVER_TOKEN_PAGE), openedOrdinaryLinks)
  }

  @Test
  fun trackersScreenUsesAuthTabForBrowserRowAndHardcoverSheetAndKeepsGetATokenOrdinary() {
    val openedAuthTabs = mutableListOf<Pair<TrackerId, String>>()
    val openedOrdinaryLinks = mutableListOf<String>()
    val fakeUriHandler =
      object : UriHandler {
        override fun openUri(uri: String) {
          openedOrdinaryLinks += uri
        }
      }
    val fakeAuthTabOpener = AuthTabOpener { tracker, url -> openedAuthTabs += tracker to url }

    val state =
      TrackersScreen.State(
        rows =
          listOf(
            TrackersScreen.Row(
              tracker = TrackerId.BANGUMI,
              name = null,
              initial = 'B',
              browserSignIn = true,
              takesToken = false,
              browserSignInBlocked = null,
            ),
            TrackersScreen.Row(
              tracker = TrackerId.ANILIST,
              name = null,
              initial = 'A',
              browserSignIn = true,
              takesToken = false,
              browserSignInBlocked = null,
            ),
            TrackersScreen.Row(
              tracker = TrackerId.HARDCOVER,
              name = null,
              initial = 'H',
              browserSignIn = true,
              takesToken = true,
              browserSignInBlocked = null,
            ),
          ),
        loaded = true,
        sheet =
          TrackersScreen.Sheet.Token(
            tracker = TrackerId.HARDCOVER,
            tokenPageUrl = HARDCOVER_TOKEN_PAGE,
            browserSignInBlocked = null,
          ),
        offer = null,
        tokenInput = "",
        message = null,
        browserAuthorizeUrl = { tracker -> "https://auth.example/${tracker.name.lowercase()}" },
        eventSink = {},
      )

    compose.setContent {
      HakoTheme {
        CompositionLocalProvider(
          LocalAuthTabOpener provides fakeAuthTabOpener,
          LocalUriHandler provides fakeUriHandler,
        ) {
          TrackersUi().Content(state, androidx.compose.ui.Modifier)
        }
      }
    }

    compose.onNodeWithText("Sign in with Hardcover").performClick()
    compose.onNodeWithText("Get a token").performClick()

    assertEquals(
      listOf(TrackerId.HARDCOVER to "https://auth.example/hardcover"),
      openedAuthTabs,
    )
    assertEquals(listOf(HARDCOVER_TOKEN_PAGE), openedOrdinaryLinks)
    assertFalse(openedOrdinaryLinks.any { it.startsWith("https://auth.example/") })
  }

  @Test
  fun trackersScreenBrowserRowsUseAuthTabForBangumiAndAniList() {
    val openedAuthTabs = mutableListOf<Pair<TrackerId, String>>()
    val fakeAuthTabOpener = AuthTabOpener { tracker, url -> openedAuthTabs += tracker to url }

    val state =
      TrackersScreen.State(
        rows =
          listOf(
            TrackersScreen.Row(
              tracker = TrackerId.BANGUMI,
              name = null,
              initial = 'B',
              browserSignIn = true,
              takesToken = false,
              browserSignInBlocked = null,
            ),
            TrackersScreen.Row(
              tracker = TrackerId.ANILIST,
              name = null,
              initial = 'A',
              browserSignIn = true,
              takesToken = false,
              browserSignInBlocked = null,
            ),
          ),
        loaded = true,
        sheet = null,
        offer = null,
        tokenInput = "",
        message = null,
        browserAuthorizeUrl = { tracker -> "https://auth.example/${tracker.name.lowercase()}" },
        eventSink = {},
      )

    compose.setContent {
      HakoTheme {
        CompositionLocalProvider(LocalAuthTabOpener provides fakeAuthTabOpener) {
          TrackersUi().Content(state, androidx.compose.ui.Modifier)
        }
      }
    }

    compose.onNodeWithText("Bangumi").performClick()
    compose.onNodeWithText("AniList").performClick()

    assertEquals(
      listOf(
        TrackerId.BANGUMI to "https://auth.example/bangumi",
        TrackerId.ANILIST to "https://auth.example/anilist",
      ),
      openedAuthTabs,
    )
  }

  private data class Harness(
    val signIn: AccountSignIn,
    val bangumiTracker: FakeTracker,
    val aniListTracker: FakeTracker,
    val hardcoverTracker: FakeTracker,
    val bangumiExchanges: MutableList<String>,
    val hardcoverExchanges: MutableList<String>,
  )
}
