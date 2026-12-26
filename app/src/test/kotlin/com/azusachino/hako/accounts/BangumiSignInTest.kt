package com.azusachino.hako.accounts

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.CandidateFacts
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Relation
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.model.Viewer
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.TokenGrant
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.sync.SyncScheduler
import com.azusachino.hako.trackers.BangumiAuth
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
 * AC-39 at the seam where the grant becomes stored state and where it is renewed.
 *
 * The token endpoint is a `MockEngine`, so no test reaches Bangumi and no real client id, secret or
 * token appears: every value below is a placeholder, written from Bangumi's
 * [How to Auth](https://github.com/bangumi/api/blob/master/docs-raw/How-to-Auth.md).
 */
@RunWith(RobolectricTestRunner::class)
class BangumiSignInTest {
  private lateinit var database: HakoDatabase
  private lateinit var directory: File
  private lateinit var tokens: TokenStore
  private lateinit var endpoint: FakeTokenEndpoint

  @Before
  fun setUp() {
    val context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    directory = File(context.filesDir, "tokens-${UUID.randomUUID()}")
    tokens = TokenStore(directory)
    endpoint = FakeTokenEndpoint()
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun session(clock: () -> Instant = { NOW }): BangumiSession =
    BangumiSession(
      auth = BangumiAuth(endpoint.engine),
      store = tokens,
      clientId = CLIENT_ID,
      clientSecret = CLIENT_SECRET,
      clock = clock,
    )

  private fun accountSignIn(
    bangumi: Tracker,
    session: BangumiSession = session(),
    repository: HakoRepository = newRepository(database, FakeScheduler(), tokens = tokens),
  ): AccountSignIn =
    AccountSignIn(
      trackers = mapOf(TrackerId.BANGUMI to bangumi),
      tokenStore = tokens,
      repository = repository,
      aniListClientId = null,
      bangumi = session,
    )

  /**
   * AC-39's happy path: the redirect's code is exchanged, `viewer` accepts the access token, and
   * all three values are stored — the access token where Bangumi's token has always been, the
   * refresh token and the expiry beside it.
   */
  @Test
  fun theExchangeStoresTheAccessTokenTheRefreshTokenAndTheExpiry() = runTest {
    endpoint.answer(tokenAnswer(ACCESS_TOKEN, REFRESH_TOKEN))
    val viewer = RecordingBangumi(TrackerResult.Ok(Viewer("test-viewer")))
    val signIn = accountSignIn(viewer)

    val authorizeUrl = checkNotNull(signIn.beginBangumiSignIn())
    val result = signIn.signInWithBangumiRedirect("code=$CODE&state=${stateOf(authorizeUrl)}")

    assertEquals(SignInResult.SignedIn("test-viewer"), result)
    assertEquals(ACCESS_TOKEN, tokens.token(TrackerId.BANGUMI))
    assertEquals(
      TokenGrant(refreshToken = REFRESH_TOKEN, expiresAt = NOW.plusSeconds(EXPIRES_IN)),
      tokens.grant(TrackerId.BANGUMI),
    )
    // The exchange is one POST, carrying the code; the state never leaves the app.
    assertEquals(1, endpoint.forms.size)
    assertTrue(endpoint.forms.single().contains("code=$CODE"))
  }

  /**
   * AC-39: a `state` this app did not generate is refused before the exchange, so a redirect
   * someone else crafted cannot put a token in the store.
   */
  @Test
  fun aStateThatDoesNotMatchStoresNothingAndAsksBangumiNothing() = runTest {
    endpoint.answer(tokenAnswer(ACCESS_TOKEN, REFRESH_TOKEN))
    val signIn = accountSignIn(RecordingBangumi(TrackerResult.Ok(Viewer("test-viewer"))))
    checkNotNull(signIn.beginBangumiSignIn())

    val result = signIn.signInWithBangumiRedirect("code=$CODE&state=test-other-state")

    assertEquals(SignInResult.Mismatched, result)
    assertNull(tokens.token(TrackerId.BANGUMI))
    assertNull(tokens.grant(TrackerId.BANGUMI))
    assertTrue(endpoint.forms.isEmpty())
  }

  /** AC-39: a denial and a redirect with no code both show an error and store nothing. */
  @Test
  fun aDenialAndAMissingCodeStoreNothing() = runTest {
    endpoint.answer(tokenAnswer(ACCESS_TOKEN, REFRESH_TOKEN))
    val signIn = accountSignIn(RecordingBangumi(TrackerResult.Ok(Viewer("test-viewer"))))

    val authorizeUrl = checkNotNull(signIn.beginBangumiSignIn())
    assertEquals(
      SignInResult.Rejected,
      signIn.signInWithBangumiRedirect("error=access_denied&state=${stateOf(authorizeUrl)}"),
    )
    assertNull(tokens.token(TrackerId.BANGUMI))
    assertNull(tokens.grant(TrackerId.BANGUMI))

    val second = checkNotNull(signIn.beginBangumiSignIn())
    assertEquals(
      SignInResult.Mismatched,
      signIn.signInWithBangumiRedirect("state=${stateOf(second)}"),
    )
    assertNull(tokens.token(TrackerId.BANGUMI))
    assertNull(tokens.grant(TrackerId.BANGUMI))
    assertTrue(endpoint.forms.isEmpty())
  }

  /** AC-39: an exchange Bangumi refuses stores nothing, exactly as a refused paste does. */
  @Test
  fun aRejectedCodeStoresNothing() = runTest {
    endpoint.answer("""{"error":"invalid_grant"}""", HttpStatusCode.BadRequest)
    val signIn = accountSignIn(RecordingBangumi(TrackerResult.Ok(Viewer("test-viewer"))))

    val authorizeUrl = checkNotNull(signIn.beginBangumiSignIn())
    val result = signIn.signInWithBangumiRedirect("code=$CODE&state=${stateOf(authorizeUrl)}")

    assertEquals(SignInResult.Rejected, result)
    assertNull(tokens.token(TrackerId.BANGUMI))
    assertNull(tokens.grant(TrackerId.BANGUMI))
  }

  /**
   * AC-39: within a day of expiring the stored pair is renewed before the call, and the call uses
   * the new access token; the new refresh token and expiry replace the old ones.
   */
  @Test
  fun aTokenNearExpiryIsRenewedBeforeTheCall() = runTest {
    tokens.save(TrackerId.BANGUMI, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.BANGUMI, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    endpoint.answer(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN))
    val viewer = RecordingBangumi(TrackerResult.Ok(Viewer("test-viewer")))

    val result = RefreshingTracker(viewer, session()).viewer(ACCESS_TOKEN)

    assertEquals(TrackerResult.Ok(Viewer("test-viewer")), result)
    assertEquals(listOf(NEW_ACCESS_TOKEN), viewer.tokens)
    assertEquals(NEW_ACCESS_TOKEN, tokens.token(TrackerId.BANGUMI))
    assertEquals(
      TokenGrant(NEW_REFRESH_TOKEN, NOW.plusSeconds(EXPIRES_IN)),
      tokens.grant(TrackerId.BANGUMI),
    )
    assertEquals(1, endpoint.forms.size)
    assertTrue(endpoint.forms.single().contains("grant_type=refresh_token"))
  }

  /** AC-39: a token nowhere near expiring is not renewed, so a normal call costs one request. */
  @Test
  fun aTokenWellBeforeExpiryIsNotRenewed() = runTest {
    tokens.save(TrackerId.BANGUMI, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.BANGUMI, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofDays(3))))
    endpoint.answer(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN))
    val viewer = RecordingBangumi(TrackerResult.Ok(Viewer("test-viewer")))

    RefreshingTracker(viewer, session()).viewer(ACCESS_TOKEN)

    assertEquals(listOf(ACCESS_TOKEN), viewer.tokens)
    assertTrue(endpoint.forms.isEmpty())
  }

  /**
   * AC-39: a call that comes back Unauthorized is retried once with a renewed token, even well
   * before the expiry the store believed in.
   */
  @Test
  fun anUnauthorizedAnswerRenewsOnceAndRetriesTheCall() = runTest {
    tokens.save(TrackerId.BANGUMI, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.BANGUMI, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofDays(3))))
    endpoint.answer(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN))
    val viewer =
      RecordingBangumi(
        TrackerResult.Failed(TrackerFailure.Unauthorized),
        TrackerResult.Ok(Viewer("test-viewer")),
      )

    val result = RefreshingTracker(viewer, session()).viewer(ACCESS_TOKEN)

    assertEquals(TrackerResult.Ok(Viewer("test-viewer")), result)
    assertEquals(listOf(ACCESS_TOKEN, NEW_ACCESS_TOKEN), viewer.tokens)
    assertEquals(NEW_ACCESS_TOKEN, tokens.token(TrackerId.BANGUMI))
    assertEquals(1, endpoint.forms.size)
  }

  /**
   * AC-39 and rule 10: a refresh Bangumi rejects leaves the account signed out — the grant it would
   * renew with is gone and every later call reports Unauthorized — while the access token stays.
   */
  @Test
  fun aRejectedRefreshLeavesTheAccountSignedOut() = runTest {
    tokens.save(TrackerId.BANGUMI, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.BANGUMI, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    endpoint.answer("", HttpStatusCode.Unauthorized)
    val viewer = RecordingBangumi(TrackerResult.Failed(TrackerFailure.Unauthorized))
    val signIn = accountSignIn(RefreshingTracker(viewer, session()))

    val result = RefreshingTracker(viewer, session()).viewer(ACCESS_TOKEN)

    assertEquals(TrackerResult.Failed(TrackerFailure.Unauthorized), result)
    assertNull(tokens.grant(TrackerId.BANGUMI))
    // AC-39: the account reads as signed out, because the token left behind answers `viewer` with
    // the same Unauthorized a rejected refresh did.
    assertNull(signIn.accounts().first { it.tracker == TrackerId.BANGUMI }.name)
    assertEquals(listOf(ACCESS_TOKEN), viewer.tokens)
  }

  /** AC-4: signing out deletes all three — the access token, the refresh token and the expiry. */
  @Test
  fun signingOutDeletesAllThree() = runTest {
    val signIn = accountSignIn(RecordingBangumi(TrackerResult.Ok(Viewer("test-viewer"))))
    tokens.save(TrackerId.BANGUMI, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.BANGUMI, TokenGrant(REFRESH_TOKEN, NOW.plusSeconds(EXPIRES_IN)))
    checkNotNull(tokens.grant(TrackerId.BANGUMI))

    signIn.signOut(TrackerId.BANGUMI)

    assertNull(tokens.token(TrackerId.BANGUMI))
    assertNull(tokens.grant(TrackerId.BANGUMI))
  }

  /**
   * hako#23 and hako#32: two calls that reach the refresh window together make one request, and
   * both use the grant the first stored. Both callers are held deterministically at a gate before
   * the endpoint answers, so the interleaving never depends on the coroutine scheduler.
   */
  @Test
  fun twoCallsInTheRefreshWindowMakeOneRefresh() = runBlocking {
    tokens.save(TrackerId.BANGUMI, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.BANGUMI, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    endpoint.answer(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN))
    val session = session()
    val first = RecordingBangumi(TrackerResult.Ok(Viewer("test-viewer")))
    val second = RecordingBangumi(TrackerResult.Ok(Viewer("test-viewer")))

    val calls = twoCalls(session, first, second)

    assertEquals(List(2) { TrackerResult.Ok(Viewer("test-viewer")) }, calls)
    assertEquals(1, endpoint.forms.size)
    assertEquals(listOf(NEW_ACCESS_TOKEN), first.tokens)
    assertEquals(listOf(NEW_ACCESS_TOKEN), second.tokens)
    assertEquals(NEW_ACCESS_TOKEN, tokens.token(TrackerId.BANGUMI))
  }

  /**
   * hako#23 and hako#32: the retry after a 401 follows the same rule — two calls refused with the
   * same token make one refresh, and the second retries with the token that refresh stored.
   */
  @Test
  fun twoUnauthorizedCallsMakeOneRefresh() = runBlocking {
    tokens.save(TrackerId.BANGUMI, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.BANGUMI, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofDays(3))))
    endpoint.answer(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN))
    val session = session()
    val first = RecordingBangumi(TrackerResult.Failed(TrackerFailure.Unauthorized))
    val second = RecordingBangumi(TrackerResult.Failed(TrackerFailure.Unauthorized))

    val calls = twoCalls(session, first, second)

    assertEquals(List(2) { TrackerResult.Ok(Viewer("test-viewer")) }, calls)
    assertEquals(1, endpoint.forms.size)
    assertEquals(listOf(ACCESS_TOKEN, NEW_ACCESS_TOKEN), first.tokens)
    assertEquals(listOf(ACCESS_TOKEN, NEW_ACCESS_TOKEN), second.tokens)
  }

  @Test
  fun signOutDuringInFlightRefreshLeavesNothingStored() = runBlocking {
    tokens.save(TrackerId.BANGUMI, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.BANGUMI, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    endpoint.answer(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN))
    val session = session()
    val viewer = RecordingBangumi()
    val signIn = accountSignIn(RefreshingTracker(viewer, session), session)

    endpoint.hold()
    val refreshCall =
      async(start = CoroutineStart.UNDISPATCHED) {
        RefreshingTracker(viewer, session).viewer(ACCESS_TOKEN)
      }
    endpoint.awaitFirstRequest()
    // Sign-out does not wait for the held refresh.
    signIn.signOut(TrackerId.BANGUMI)
    endpoint.release()

    assertEquals(TrackerResult.Failed(TrackerFailure.Unauthorized), refreshCall.await())
    assertNull(tokens.token(TrackerId.BANGUMI))
    assertNull(tokens.grant(TrackerId.BANGUMI))
    assertTrue("a deleted account must not be called", viewer.tokens.isEmpty())
  }

  @Test
  fun browserSignInOverAnOldGrantReplacesThePairBeforeDrainStarts() = runTest {
    tokens.save(TrackerId.BANGUMI, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.BANGUMI, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    endpoint.answer(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN))

    var tokenAtDrain: String? = null
    var grantAtDrain: TokenGrant? = null
    val observingScheduler =
      object : SyncScheduler {
        override fun enqueueDrain() {
          tokenAtDrain = tokens.token(TrackerId.BANGUMI)
          grantAtDrain = tokens.grant(TrackerId.BANGUMI)
        }

        override fun enqueueDrain(delay: kotlin.time.Duration) = Unit

        override fun enqueuePullNow() = Unit

        override fun ensurePeriodicPull() = Unit
      }
    val session = session()
    val wrapped = RefreshingTracker(RecordingBangumi(), session)
    val repo =
      newRepository(
        database = database,
        scheduler = observingScheduler,
        trackers = mapOf(TrackerId.BANGUMI to wrapped),
        tokens = tokens,
      )
    repo.save(SyncState(signedOut = setOf(TrackerId.BANGUMI)))
    val signIn = accountSignIn(wrapped, session, repo)

    val authorizeUrl = checkNotNull(signIn.beginBangumiSignIn())
    val result = signIn.signInWithBangumiRedirect("code=$CODE&state=${stateOf(authorizeUrl)}")

    assertEquals(SignInResult.SignedIn("test-viewer"), result)
    assertEquals(NEW_ACCESS_TOKEN, tokenAtDrain)
    assertEquals(NEW_REFRESH_TOKEN, grantAtDrain?.refreshToken)
  }

  @Test
  fun refusedNewTokenIsRejectedEvenWhenAValidTokenIsStored() = runTest {
    val originalGrant = TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofDays(3)))
    tokens.save(TrackerId.BANGUMI, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.BANGUMI, originalGrant)
    endpoint.answer(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN))
    val session = session()
    // Only the stored token is accepted: the candidate the exchange returns is refused.
    val viewer =
      RecordingBangumi(
        TrackerResult.Failed(TrackerFailure.Unauthorized),
        TrackerResult.Ok(Viewer("stored-viewer")),
      )
    val signIn = accountSignIn(RefreshingTracker(viewer, session), session)

    val authorizeUrl = checkNotNull(signIn.beginBangumiSignIn())
    val result = signIn.signInWithBangumiRedirect("code=$CODE&state=${stateOf(authorizeUrl)}")

    assertEquals(SignInResult.Rejected, result)
    assertEquals(listOf(NEW_ACCESS_TOKEN), viewer.tokens)
    assertEquals(ACCESS_TOKEN, tokens.token(TrackerId.BANGUMI))
    assertEquals(originalGrant, tokens.grant(TrackerId.BANGUMI))
  }

  @Test
  fun cancellationDuringRefreshStillStoresThePair() = runBlocking {
    tokens.save(TrackerId.BANGUMI, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.BANGUMI, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    endpoint.answer(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN))
    val session = session()

    endpoint.hold()
    val job =
      launch(start = CoroutineStart.UNDISPATCHED) {
        RefreshingTracker(RecordingBangumi(), session).viewer(ACCESS_TOKEN)
      }
    endpoint.awaitFirstRequest()
    // Cancel the caller while the answer is still in flight, then let it arrive.
    val cancelTask = launch { job.cancelAndJoin() }
    endpoint.release()
    cancelTask.join()

    assertEquals(NEW_ACCESS_TOKEN, tokens.token(TrackerId.BANGUMI))
    assertEquals(
      TokenGrant(NEW_REFRESH_TOKEN, NOW.plusSeconds(EXPIRES_IN)),
      tokens.grant(TrackerId.BANGUMI),
    )
  }

  @Test
  fun newRefreshTokenReachesDiskBeforeNewAccessTokenIsUsed() = runTest {
    val originalGrant = TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1)))
    tokens.save(TrackerId.BANGUMI, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.BANGUMI, originalGrant)
    endpoint.answer(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN))

    // A grant that cannot be written (its temporary file is a directory) must stop the refresh
    // before the new access token is stored.
    val blocker = File(directory, "bangumi.grant.tmp")
    assertTrue(blocker.mkdirs())
    val failed = runCatching {
      RefreshingTracker(RecordingBangumi(), session()).viewer(ACCESS_TOKEN)
    }
    assertTrue(failed.isFailure)
    assertEquals(ACCESS_TOKEN, tokens.token(TrackerId.BANGUMI))
    assertEquals(originalGrant, tokens.grant(TrackerId.BANGUMI))
    assertTrue(blocker.delete())

    val viewer = RecordingBangumi()
    RefreshingTracker(viewer, session()).viewer(ACCESS_TOKEN)

    assertEquals(listOf(NEW_ACCESS_TOKEN), viewer.tokens)
    assertEquals(NEW_REFRESH_TOKEN, tokens.grant(TrackerId.BANGUMI)?.refreshToken)
  }

  @Test
  fun transientRefreshAfterUnauthorizedDoesNotSignOut() = runTest {
    val originalGrant = TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofDays(3)))
    tokens.save(TrackerId.BANGUMI, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.BANGUMI, originalGrant)
    endpoint.answer("", HttpStatusCode.ServiceUnavailable)
    val viewer = RecordingBangumi(TrackerResult.Failed(TrackerFailure.Unauthorized))

    val result = RefreshingTracker(viewer, session()).viewer(ACCESS_TOKEN)

    // Rule 10 signs a tracker out on Unauthorized only.
    assertEquals(TrackerResult.Failed(TrackerFailure.BadAnswer(503)), result)
    assertEquals(listOf(ACCESS_TOKEN), viewer.tokens)
    assertEquals(ACCESS_TOKEN, tokens.token(TrackerId.BANGUMI))
    assertEquals(originalGrant, tokens.grant(TrackerId.BANGUMI))
  }

  /**
   * hako#32: starts the first caller undispatched so it acquires the refresh mutex immediately,
   * waits until its HTTP request reaches the mock endpoint and parks on the gate, then starts the
   * second caller undispatched so it reads the pre-refresh state and blocks on the mutex before the
   * endpoint is released.
   */
  private suspend fun twoCalls(
    session: BangumiSession,
    first: Tracker,
    second: Tracker,
  ): List<TrackerResult<Viewer>> =
    kotlinx.coroutines.coroutineScope {
      endpoint.hold()
      val firstCall =
        async(start = CoroutineStart.UNDISPATCHED) {
          RefreshingTracker(first, session).viewer(ACCESS_TOKEN)
        }
      endpoint.awaitFirstRequest()
      val secondCall =
        async(start = CoroutineStart.UNDISPATCHED) {
          RefreshingTracker(second, session).viewer(ACCESS_TOKEN)
        }
      endpoint.release()
      awaitAll(firstCall, secondCall)
    }

  /**
   * The `state` the authorize page carries, read back out of the URL the app handed to the browser.
   */
  private fun stateOf(authorizeUrl: String): String =
    checkNotNull(android.net.Uri.parse(authorizeUrl).getQueryParameter("state")) {
      "the authorize URL carries no state: $authorizeUrl"
    }

  private fun tokenAnswer(accessToken: String, refreshToken: String): String =
    """{"access_token":"$accessToken","refresh_token":"$refreshToken","expires_in":$EXPIRES_IN,"user_id":1001}"""
}

/**
 * A `MockEngine` for Bangumi's token endpoint: it records each form it was sent and answers the one
 * reply the test queued.
 */
private class FakeTokenEndpoint {
  var status: HttpStatusCode = HttpStatusCode.OK
  var body: String = ""

  val forms = mutableListOf<String>()

  /**
   * hako#23: when set, every answer waits for [release], so a test can hold two callers at once.
   * The form is recorded before the wait: a request that reached the endpoint is one that was sent.
   */
  private var gate: CompletableDeferred<Unit>? = null
  private var firstRequestArrived: CompletableDeferred<Unit>? = null

  fun hold() {
    gate = CompletableDeferred()
    firstRequestArrived = CompletableDeferred()
  }

  suspend fun awaitFirstRequest() {
    checkNotNull(firstRequestArrived).await()
  }

  fun release() {
    gate?.complete(Unit)
  }

  fun answer(body: String, status: HttpStatusCode = HttpStatusCode.OK) {
    this.body = body
    this.status = status
  }

  private fun text(content: OutgoingContent): String =
    when (content) {
      is OutgoingContent.ByteArrayContent -> content.bytes().decodeToString()
      is TextContent -> content.text
      else -> ""
    }

  val engine = MockEngine { request ->
    forms += text(request.body)
    firstRequestArrived?.complete(Unit)
    gate?.await()
    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
  }
}

/**
 * A Bangumi client that records the token each `viewer` call carried and answers the queued
 * results, so a test can prove which token the call actually used. The other operations are not
 * part of this slice's tests.
 */
private class RecordingBangumi(vararg results: TrackerResult<Viewer>) : Tracker {
  private val queued = ArrayDeque(results.toList())

  val tokens = mutableListOf<String>()

  override val id: TrackerId = TrackerId.BANGUMI

  override suspend fun viewer(token: String): TrackerResult<Viewer> {
    tokens += token
    return queued.removeFirstOrNull() ?: TrackerResult.Ok(Viewer("test-viewer"))
  }

  override suspend fun search(
    token: String,
    kind: Kind,
    query: String,
  ): TrackerResult<List<Candidate>> = error("not used by this test")

  override suspend fun facts(token: String, remoteId: String): TrackerResult<CandidateFacts> =
    error("not used by this test")

  override suspend fun related(token: String, remoteId: String): TrackerResult<List<Relation>> =
    error("not used by this test")

  override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> =
    error("not used by this test")

  override suspend fun write(
    token: String,
    remoteId: String,
    kind: Kind,
    status: Status?,
    progress: Int?,
  ): TrackerResult<Unit> = error("not used by this test")

  override suspend fun collection(
    token: String,
    kind: Kind,
  ): TrackerResult<List<RemoteEntry>> = error("not used by this test")
}

/** Placeholders only: no registered Bangumi app, account, token or secret is involved. */
private const val CLIENT_ID = "test-client-id"

private const val CLIENT_SECRET = "test-secret"

private const val CODE = "test-code"

private const val ACCESS_TOKEN = "test-access-token"

private const val REFRESH_TOKEN = "test-refresh-token"

private const val NEW_ACCESS_TOKEN = "test-access-token-2"

private const val NEW_REFRESH_TOKEN = "test-refresh-token-2"

/** The lifetime the guide documents: one week. */
private const val EXPIRES_IN = 604800L
