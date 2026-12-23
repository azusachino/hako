package com.azusachino.hako.accounts

import android.net.Uri
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.CandidateFacts
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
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
import com.azusachino.hako.trackers.HardcoverAuth
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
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
 * AC-83 at the seam where Hardcover's OAuth grant is exchanged, stored, refreshed, and revoked.
 * Every HTTP call runs against a `MockEngine` with invented placeholder values.
 */
@RunWith(RobolectricTestRunner::class)
class HardcoverSignInTest {
  private lateinit var database: HakoDatabase
  private lateinit var tokens: TokenStore
  private lateinit var endpoint: FakeHardcoverEndpoint

  @Before
  fun setUp() {
    val context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    tokens = TokenStore(File(context.filesDir, "tokens-${UUID.randomUUID()}"))
    endpoint = FakeHardcoverEndpoint()
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun session(clock: () -> Instant = { NOW }): HardcoverSession =
    HardcoverSession(
      auth = HardcoverAuth(endpoint.engine),
      store = tokens,
      clientId = CLIENT_ID,
      clock = clock,
    )

  private fun repository(hardcover: Tracker): HakoRepository =
    newRepository(
      database = database,
      scheduler = FakeScheduler(),
      trackers = mapOf(TrackerId.HARDCOVER to hardcover),
      tokens = tokens,
    )

  private fun accountSignIn(
    hardcover: Tracker,
    session: HardcoverSession = session(),
    repo: HakoRepository = repository(hardcover),
  ): AccountSignIn =
    AccountSignIn(
      trackers = mapOf(TrackerId.HARDCOVER to hardcover),
      tokenStore = tokens,
      repository = repo,
      aniListClientId = null,
      hardcover = session,
    )

  @Test
  fun exchangeStoresAccessTokenRefreshTokenAndExpiryAfterViewerAccepts() = runTest {
    endpoint.enqueue(HardcoverReply.Http(tokenAnswer(ACCESS_TOKEN, REFRESH_TOKEN)))
    val viewer = RecordingHardcover(TrackerResult.Ok(Viewer("test-reader")))
    val signIn = accountSignIn(viewer)

    val authorizeUrl = checkNotNull(signIn.beginHardcoverSignIn())
    val state = queryParam(authorizeUrl, "state")
    val challenge = queryParam(authorizeUrl, "code_challenge")
    val result =
      signIn.signInWithHardcoverRedirect(
        "code=$CODE&state=$state&iss=${urlEncode(HardcoverAuth.ISSUER)}",
      )

    assertEquals(SignInResult.SignedIn("test-reader"), result)
    assertEquals(ACCESS_TOKEN, tokens.token(TrackerId.HARDCOVER))
    assertEquals(
      TokenGrant(refreshToken = REFRESH_TOKEN, expiresAt = NOW.plusSeconds(EXPIRES_IN)),
      tokens.grant(TrackerId.HARDCOVER),
    )
    assertEquals(listOf(ACCESS_TOKEN), viewer.tokens)
    val sentForm = endpoint.requests.single().body
    val sentVerifier = formParam(sentForm, "code_verifier")
    assertEquals(challenge, HardcoverAuth.codeChallenge(sentVerifier))
    assertFalse(sentForm.contains("client_secret"))
  }

  @Test
  fun rejectedViewerStoresNothing() = runTest {
    endpoint.enqueue(HardcoverReply.Http(tokenAnswer(ACCESS_TOKEN, REFRESH_TOKEN)))
    val viewer = RecordingHardcover(TrackerResult.Failed(TrackerFailure.Unauthorized))
    val signIn = accountSignIn(viewer)

    val authorizeUrl = checkNotNull(signIn.beginHardcoverSignIn())
    val state = queryParam(authorizeUrl, "state")
    val result =
      signIn.signInWithHardcoverRedirect(
        "code=$CODE&state=$state&iss=${urlEncode(HardcoverAuth.ISSUER)}",
      )

    assertEquals(SignInResult.Rejected, result)
    assertNull(tokens.token(TrackerId.HARDCOVER))
    assertNull(tokens.grant(TrackerId.HARDCOVER))
  }

  @Test
  fun wrongStateStoresNothingAndExchangesNothing() = runTest {
    endpoint.enqueue(HardcoverReply.Http(tokenAnswer(ACCESS_TOKEN, REFRESH_TOKEN)))
    val signIn = accountSignIn(RecordingHardcover(TrackerResult.Ok(Viewer("test-reader"))))
    checkNotNull(signIn.beginHardcoverSignIn())

    val result =
      signIn.signInWithHardcoverRedirect(
        "code=$CODE&state=wrong-state&iss=${urlEncode(HardcoverAuth.ISSUER)}",
      )

    assertEquals(SignInResult.Mismatched, result)
    assertNull(tokens.token(TrackerId.HARDCOVER))
    assertNull(tokens.grant(TrackerId.HARDCOVER))
    assertTrue(endpoint.requests.isEmpty())
  }

  @Test
  fun wrongOrMissingIssStoresNothingAndExchangesNothing() = runTest {
    endpoint.enqueue(HardcoverReply.Http(tokenAnswer(ACCESS_TOKEN, REFRESH_TOKEN)))
    val signIn = accountSignIn(RecordingHardcover(TrackerResult.Ok(Viewer("test-reader"))))

    val firstUrl = checkNotNull(signIn.beginHardcoverSignIn())
    val wrongIss =
      signIn.signInWithHardcoverRedirect(
        "code=$CODE&state=${queryParam(firstUrl, "state")}&iss=${urlEncode("https://evil.example")}",
      )
    assertEquals(SignInResult.Mismatched, wrongIss)

    val secondUrl = checkNotNull(signIn.beginHardcoverSignIn())
    val missingIss =
      signIn.signInWithHardcoverRedirect("code=$CODE&state=${queryParam(secondUrl, "state")}")
    assertEquals(SignInResult.Mismatched, missingIss)

    assertNull(tokens.token(TrackerId.HARDCOVER))
    assertNull(tokens.grant(TrackerId.HARDCOVER))
    assertTrue(endpoint.requests.isEmpty())
  }

  @Test
  fun replayedRedirectAndNoPendingAttemptStoreNothingAndExchangeNothing() = runTest {
    endpoint.enqueue(HardcoverReply.Http(tokenAnswer(ACCESS_TOKEN, REFRESH_TOKEN)))
    val signIn = accountSignIn(RecordingHardcover(TrackerResult.Ok(Viewer("test-reader"))))

    // No pending attempt
    assertEquals(
      SignInResult.Mismatched,
      signIn.signInWithHardcoverRedirect(
        "code=$CODE&state=unused&iss=${urlEncode(HardcoverAuth.ISSUER)}",
      ),
    )
    assertTrue(endpoint.requests.isEmpty())

    // One valid redirect consumes the attempt; replaying it exchanges nothing.
    val authorizeUrl = checkNotNull(signIn.beginHardcoverSignIn())
    val query =
      "code=$CODE&state=${queryParam(authorizeUrl, "state")}&iss=${urlEncode(HardcoverAuth.ISSUER)}"
    assertEquals(SignInResult.SignedIn("test-reader"), signIn.signInWithHardcoverRedirect(query))
    assertEquals(1, endpoint.requests.size)

    assertEquals(SignInResult.Mismatched, signIn.signInWithHardcoverRedirect(query))
    assertEquals(1, endpoint.requests.size)
  }

  @Test
  fun twoCallsInTheRefreshWindowMakeOneRefresh() = runBlocking {
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    endpoint.enqueue(HardcoverReply.Http(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN)))
    val session = session()
    val first = RecordingHardcover(TrackerResult.Ok(Viewer("test-reader")))
    val second = RecordingHardcover(TrackerResult.Ok(Viewer("test-reader")))

    endpoint.hold()
    val firstCall =
      async(start = CoroutineStart.UNDISPATCHED) {
        RefreshingHardcover(first, session).viewer(ACCESS_TOKEN)
      }
    endpoint.awaitFirstRequest()
    val secondCall =
      async(start = CoroutineStart.UNDISPATCHED) {
        RefreshingHardcover(second, session).viewer(ACCESS_TOKEN)
      }
    endpoint.release()

    val results = awaitAll(firstCall, secondCall)
    assertEquals(List(2) { TrackerResult.Ok(Viewer("test-reader")) }, results)
    assertEquals(1, endpoint.requests.size)
    assertEquals(listOf(NEW_ACCESS_TOKEN), first.tokens)
    assertEquals(listOf(NEW_ACCESS_TOKEN), second.tokens)
    assertEquals(NEW_ACCESS_TOKEN, tokens.token(TrackerId.HARDCOVER))
    assertEquals(NEW_REFRESH_TOKEN, tokens.grant(TrackerId.HARDCOVER)?.refreshToken)
  }

  @Test
  fun twoUnauthorizedCallsMakeOneRefresh() = runBlocking {
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofDays(3))))
    endpoint.enqueue(HardcoverReply.Http(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN)))
    val session = session()
    val first = RecordingHardcover(TrackerResult.Failed(TrackerFailure.Unauthorized))
    val second = RecordingHardcover(TrackerResult.Failed(TrackerFailure.Unauthorized))

    endpoint.hold()
    val firstCall =
      async(start = CoroutineStart.UNDISPATCHED) {
        RefreshingHardcover(first, session).viewer(ACCESS_TOKEN)
      }
    endpoint.awaitFirstRequest()
    val secondCall =
      async(start = CoroutineStart.UNDISPATCHED) {
        RefreshingHardcover(second, session).viewer(ACCESS_TOKEN)
      }
    endpoint.release()

    val results = awaitAll(firstCall, secondCall)
    assertEquals(List(2) { TrackerResult.Ok(Viewer("test-reader")) }, results)
    assertEquals(1, endpoint.requests.size)
    assertEquals(listOf(ACCESS_TOKEN, NEW_ACCESS_TOKEN), first.tokens)
    assertEquals(listOf(ACCESS_TOKEN, NEW_ACCESS_TOKEN), second.tokens)
  }

  @Test
  fun rejectedRefreshSignsOutUnderRule10AndKeepsOwedWrites() = runTest {
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    endpoint.enqueue(
      HardcoverReply.Http("""{"error":"invalid_grant"}""", HttpStatusCode.BadRequest),
    )
    val hardcover = RefreshingHardcover(RecordingHardcover(), session())
    val repo = repository(hardcover)
    val owed = OwedWrite(status = Status.CURRENT, progress = 42)
    repo.save(
      SyncState(
        items =
          listOf(
            Item(
              id = "book-1",
              kind = Kind.BOOK,
              status = Status.CURRENT,
              progress = 42,
              statusChangedAt = NOW,
              updatedAt = NOW,
              links =
                listOf(
                  Link(
                    tracker = TrackerId.HARDCOVER,
                    remoteId = "hc-1",
                    owed = owed,
                  ),
                ),
            ),
          ),
      ),
    )

    repo.drain()

    val after = repo.state()
    assertTrue(TrackerId.HARDCOVER in after.signedOut)
    assertEquals(
      owed.copy(attempts = 1, failure = TrackerFailure.Unauthorized),
      after.item("book-1")?.link(TrackerId.HARDCOVER)?.owed,
    )
    assertNull(tokens.grant(TrackerId.HARDCOVER))
  }

  @Test
  fun transientRefreshChangesNothingKeepsUsingAccessTokenAndRetriesLater() = runTest {
    val originalGrant = TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1)))
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, originalGrant)
    endpoint.enqueue(
      HardcoverReply.NetworkDown(),
      HardcoverReply.Http("", HttpStatusCode.ServiceUnavailable),
      HardcoverReply.Http(
        "",
        HttpStatusCode.TooManyRequests,
        headersOf(HttpHeaders.RetryAfter, "30"),
      ),
      HardcoverReply.Http(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN)),
    )
    val viewer = RecordingHardcover()
    val wrapped = RefreshingHardcover(viewer, session())

    // Offline, 503, 429: each leaves grant and token untouched and still uses the current token.
    repeat(3) {
      assertEquals(TrackerResult.Ok(Viewer("test-reader")), wrapped.viewer(ACCESS_TOKEN))
      assertEquals(ACCESS_TOKEN, tokens.token(TrackerId.HARDCOVER))
      assertEquals(originalGrant, tokens.grant(TrackerId.HARDCOVER))
    }
    assertEquals(listOf(ACCESS_TOKEN, ACCESS_TOKEN, ACCESS_TOKEN), viewer.tokens)

    // Next attempt succeeds and rotates the stored pair.
    assertEquals(TrackerResult.Ok(Viewer("test-reader")), wrapped.viewer(ACCESS_TOKEN))
    assertEquals(NEW_ACCESS_TOKEN, tokens.token(TrackerId.HARDCOVER))
    assertEquals(NEW_REFRESH_TOKEN, tokens.grant(TrackerId.HARDCOVER)?.refreshToken)
    assertEquals(NEW_ACCESS_TOKEN, viewer.tokens.last())
    assertEquals(4, endpoint.requests.size)
  }

  @Test
  fun cancellationDuringRefreshStillStoresTheRotatedPair() = runBlocking {
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    endpoint.enqueue(HardcoverReply.Http(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN)))
    val session = session()
    val viewer = RecordingHardcover(TrackerResult.Ok(Viewer("test-reader")))

    endpoint.hold()
    val job =
      launch(start = CoroutineStart.UNDISPATCHED) {
        RefreshingHardcover(viewer, session).viewer(ACCESS_TOKEN)
      }
    endpoint.awaitFirstRequest()
    // Cancel the caller while Hardcover's response is still in flight, then let the response
    // arrive.
    val cancelTask = launch { job.cancelAndJoin() }
    endpoint.release()
    cancelTask.join()

    assertEquals(NEW_ACCESS_TOKEN, tokens.token(TrackerId.HARDCOVER))
    assertEquals(
      TokenGrant(NEW_REFRESH_TOKEN, NOW.plusSeconds(EXPIRES_IN)),
      tokens.grant(TrackerId.HARDCOVER),
    )
  }

  @Test
  fun newRefreshTokenReachesDiskBeforeNewAccessTokenIsUsed() = runTest {
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    endpoint.enqueue(HardcoverReply.Http(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN)))
    var grantOnDiskAtRequestTime: TokenGrant? = null
    val viewer =
      RecordingHardcover(
        onCall = { token ->
          if (token == NEW_ACCESS_TOKEN) {
            grantOnDiskAtRequestTime = tokens.grant(TrackerId.HARDCOVER)
          }
        },
      )

    val result = RefreshingHardcover(viewer, session()).viewer(ACCESS_TOKEN)

    assertEquals(TrackerResult.Ok(Viewer("test-reader")), result)
    assertEquals(listOf(NEW_ACCESS_TOKEN), viewer.tokens)
    assertNotNull(grantOnDiskAtRequestTime)
    assertEquals(NEW_REFRESH_TOKEN, grantOnDiskAtRequestTime?.refreshToken)
  }

  @Test
  fun signOutRevokesBestEffortAndDeletesLocalTokensEvenWhenOffline() = runBlocking {
    // Online sign-out sends revoke and deletes local tokens.
    endpoint.enqueue(HardcoverReply.Http("", HttpStatusCode.OK))
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, TokenGrant(REFRESH_TOKEN, NOW.plusSeconds(EXPIRES_IN)))
    val signIn = accountSignIn(RecordingHardcover())

    signIn.signOut(TrackerId.HARDCOVER)

    assertEquals(1, endpoint.requests.size)
    assertEquals(HardcoverAuth.REVOKE_URL, endpoint.requests.single().url)
    assertTrue(endpoint.requests.single().body.contains("token=$REFRESH_TOKEN"))
    assertNull(tokens.token(TrackerId.HARDCOVER))
    assertNull(tokens.grant(TrackerId.HARDCOVER))

    // Offline sign-out still deletes local tokens without throwing.
    endpoint.enqueue(HardcoverReply.NetworkDown())
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, TokenGrant(REFRESH_TOKEN, NOW.plusSeconds(EXPIRES_IN)))

    signIn.signOut(TrackerId.HARDCOVER)

    assertEquals(2, endpoint.requests.size)
    assertNull(tokens.token(TrackerId.HARDCOVER))
    assertNull(tokens.grant(TrackerId.HARDCOVER))
  }

  @Test
  fun alreadyPastedTokenHasNoGrantAndNeverRefreshes() = runTest {
    tokens.save(TrackerId.HARDCOVER, "pasted-pat-token")
    val viewer =
      RecordingHardcover(
        TrackerResult.Ok(Viewer("test-reader")),
        TrackerResult.Failed(TrackerFailure.Unauthorized),
      )
    val wrapped = RefreshingHardcover(viewer, session())

    assertEquals(TrackerResult.Ok(Viewer("test-reader")), wrapped.viewer("pasted-pat-token"))
    assertEquals(
      TrackerResult.Failed(TrackerFailure.Unauthorized),
      wrapped.viewer("pasted-pat-token"),
    )
    assertEquals(listOf("pasted-pat-token", "pasted-pat-token"), viewer.tokens)
    assertTrue(endpoint.requests.isEmpty())
    assertNull(tokens.grant(TrackerId.HARDCOVER))
  }

  @Test
  fun signOutDuringInFlightRefreshLeavesNothingStoredAndRevokesRotatedToken() = runBlocking {
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    endpoint.enqueue(
      HardcoverReply.Http(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN)),
      HardcoverReply.Http("", HttpStatusCode.OK),
      HardcoverReply.Http("", HttpStatusCode.OK),
    )
    val session = session()
    val viewer = RecordingHardcover(TrackerResult.Ok(Viewer("test-reader")))
    val signIn = accountSignIn(RefreshingHardcover(viewer, session), session = session)

    endpoint.hold(HardcoverAuth.TOKEN_URL)
    val refreshCall =
      async(start = CoroutineStart.UNDISPATCHED) {
        RefreshingHardcover(viewer, session).viewer(ACCESS_TOKEN)
      }
    endpoint.awaitFirstRequest()

    // Sign-out completes immediately without waiting for the held refresh endpoint.
    signIn.signOut(TrackerId.HARDCOVER)
    assertNull(tokens.token(TrackerId.HARDCOVER))
    assertNull(tokens.grant(TrackerId.HARDCOVER))

    // Releasing the in-flight refresh must NOT restore the account and must revoke the rotated
    // token.
    endpoint.release()
    refreshCall.await()

    assertNull(tokens.token(TrackerId.HARDCOVER))
    assertNull(tokens.grant(TrackerId.HARDCOVER))
    assertTrue(
      "expected rotated refresh token to be revoked",
      endpoint.requests.any {
        it.url == HardcoverAuth.REVOKE_URL && it.body.contains("token=$NEW_REFRESH_TOKEN")
      },
    )
  }

  @Test
  fun cancellingSignOutWhileRevokeIsHeldStillDeletesLocalFiles() = runBlocking {
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofDays(3))))
    endpoint.enqueue(HardcoverReply.Http("", HttpStatusCode.OK))
    val session = session()
    val signIn = accountSignIn(RecordingHardcover(), session = session)

    endpoint.hold(HardcoverAuth.REVOKE_URL)
    val signOutJob =
      launch(start = CoroutineStart.UNDISPATCHED) { signIn.signOut(TrackerId.HARDCOVER) }
    endpoint.awaitFirstRequest()

    signOutJob.cancel()
    endpoint.release()
    signOutJob.join()

    assertNull(tokens.token(TrackerId.HARDCOVER))
    assertNull(tokens.grant(TrackerId.HARDCOVER))
  }

  @Test
  fun pastingOverAnExpiringGrantDeletesTheGrantAndNeverRefreshes() = runTest {
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    val session = session()
    val viewer =
      RecordingHardcover(
        TrackerResult.Ok(Viewer("pasted-reader")),
        TrackerResult.Ok(Viewer("pasted-reader")),
      )
    val wrapped = RefreshingHardcover(viewer, session)
    val signIn = accountSignIn(wrapped, session = session)

    assertEquals(
      SignInResult.SignedIn("pasted-reader"),
      signIn.signIn(TrackerId.HARDCOVER, "pasted-new-token"),
    )
    assertEquals("pasted-new-token", tokens.token(TrackerId.HARDCOVER))
    assertNull(tokens.grant(TrackerId.HARDCOVER))

    assertEquals(TrackerResult.Ok(Viewer("pasted-reader")), wrapped.viewer("pasted-new-token"))
    assertTrue(endpoint.requests.isEmpty())
    assertEquals("pasted-new-token", tokens.token(TrackerId.HARDCOVER))
  }

  @Test
  fun browserSignInOverAnOldGrantReplacesThePairBeforeDrainStarts() = runTest {
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    endpoint.enqueue(HardcoverReply.Http(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN)))

    var tokenAtDrain: String? = null
    var grantAtDrain: TokenGrant? = null
    val observingScheduler =
      object : SyncScheduler {
        override fun enqueueDrain() {
          tokenAtDrain = tokens.token(TrackerId.HARDCOVER)
          grantAtDrain = tokens.grant(TrackerId.HARDCOVER)
        }

        override fun enqueueDrain(delay: kotlin.time.Duration) = Unit

        override fun enqueuePullNow() = Unit

        override fun ensurePeriodicPull() = Unit
      }
    val session = session()
    val viewer = RecordingHardcover(TrackerResult.Ok(Viewer("new-reader")))
    val wrapped = RefreshingHardcover(viewer, session)
    val repo =
      newRepository(
        database = database,
        scheduler = observingScheduler,
        trackers = mapOf(TrackerId.HARDCOVER to wrapped),
        tokens = tokens,
      )
    repo.save(SyncState(signedOut = setOf(TrackerId.HARDCOVER)))
    val signIn = accountSignIn(wrapped, session = session, repo = repo)

    val authorizeUrl = checkNotNull(signIn.beginHardcoverSignIn())
    val result =
      signIn.signInWithHardcoverRedirect(
        "code=$CODE&state=${queryParam(authorizeUrl, "state")}&iss=${urlEncode(HardcoverAuth.ISSUER)}",
      )

    assertEquals(SignInResult.SignedIn("new-reader"), result)
    assertEquals(NEW_ACCESS_TOKEN, tokenAtDrain)
    assertEquals(NEW_REFRESH_TOKEN, grantAtDrain?.refreshToken)
  }

  @Test
  fun refusedNewTokenIsRejectedEvenWhenAValidTokenIsStored() = runTest {
    val originalGrant = TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofDays(3)))
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, originalGrant)
    val session = session()
    val seenTokens = mutableListOf<String>()
    val viewer =
      object : Tracker {
        override val id: TrackerId = TrackerId.HARDCOVER

        override suspend fun viewer(token: String): TrackerResult<Viewer> {
          seenTokens += token
          return if (token == ACCESS_TOKEN) TrackerResult.Ok(Viewer("valid-reader"))
          else TrackerResult.Failed(TrackerFailure.Unauthorized)
        }

        override suspend fun search(token: String, kind: Kind, query: String) = error("not used")

        override suspend fun facts(token: String, remoteId: String) = error("not used")

        override suspend fun related(token: String, remoteId: String) = error("not used")

        override suspend fun read(token: String, remoteId: String) = error("not used")

        override suspend fun write(
          token: String,
          remoteId: String,
          kind: Kind,
          status: Status?,
          progress: Int?,
        ) = error("not used")

        override suspend fun collection(token: String, kind: Kind) = error("not used")
      }
    val signIn = accountSignIn(RefreshingHardcover(viewer, session), session = session)

    val result = signIn.signIn(TrackerId.HARDCOVER, "bad-new-token")

    assertEquals(SignInResult.Rejected, result)
    assertEquals(listOf("bad-new-token"), seenTokens)
    assertEquals(ACCESS_TOKEN, tokens.token(TrackerId.HARDCOVER))
    assertEquals(originalGrant, tokens.grant(TrackerId.HARDCOVER))
  }

  @Test
  fun newerSignInDuringInFlightRefreshUsesTheNewTokenAndDoesNotSignOut() = runBlocking {
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    endpoint.enqueue(
      HardcoverReply.Http(tokenAnswer(NEW_ACCESS_TOKEN, NEW_REFRESH_TOKEN)),
      HardcoverReply.Http("", HttpStatusCode.OK),
    )
    val session = session()
    val collectionTokens = mutableListOf<String>()
    val tracker =
      object : Tracker {
        override val id: TrackerId = TrackerId.HARDCOVER

        override suspend fun viewer(token: String) = TrackerResult.Ok(Viewer("newer-reader"))

        override suspend fun search(token: String, kind: Kind, query: String) = error("not used")

        override suspend fun facts(token: String, remoteId: String) = error("not used")

        override suspend fun related(token: String, remoteId: String) = error("not used")

        override suspend fun read(token: String, remoteId: String) = TrackerResult.Ok(null)

        override suspend fun write(
          token: String,
          remoteId: String,
          kind: Kind,
          status: Status?,
          progress: Int?,
        ) = TrackerResult.Ok(Unit)

        override suspend fun collection(
          token: String,
          kind: Kind,
        ): TrackerResult<List<RemoteEntry>> {
          collectionTokens += token
          return TrackerResult.Ok(
            listOf(
              RemoteEntry(
                remoteId = "hc-1",
                status = Status.CURRENT,
                progress = 10,
                updatedAt = NOW,
              ),
            ),
          )
        }
      }
    val wrapped = RefreshingHardcover(tracker, session)
    val repo = repository(wrapped)
    repo.save(
      SyncState(
        items =
          listOf(
            Item(
              id = "book-1",
              kind = Kind.BOOK,
              status = Status.CURRENT,
              progress = 10,
              statusChangedAt = NOW,
              updatedAt = NOW,
              links = listOf(Link(tracker = TrackerId.HARDCOVER, remoteId = "hc-1")),
            ),
          ),
      ),
    )
    val signIn = accountSignIn(wrapped, session = session, repo = repo)

    endpoint.hold(HardcoverAuth.TOKEN_URL)
    val pullJob = async(start = CoroutineStart.UNDISPATCHED) { repo.pull(NOW) }
    endpoint.awaitFirstRequest()

    // Newer sign-in replaces the stored pair while the old refresh is in flight.
    assertEquals(
      SignInResult.SignedIn("newer-reader"),
      signIn.signIn(TrackerId.HARDCOVER, "newer-access-token"),
    )

    endpoint.release()
    pullJob.await()

    assertFalse(
      "newer sign-in must not be marked signed out",
      TrackerId.HARDCOVER in repo.state().signedOut,
    )
    assertEquals(listOf("newer-access-token"), collectionTokens)
    assertEquals("newer-access-token", tokens.token(TrackerId.HARDCOVER))
    assertTrue(
      "expected dropped rotated refresh token to be revoked",
      endpoint.requests.any {
        it.url == HardcoverAuth.REVOKE_URL && it.body.contains("token=$NEW_REFRESH_TOKEN")
      },
    )
  }

  @Test
  fun drainAndPullEndingAfterSignOutDoNotRaiseSignedOutFlag() = runBlocking {
    // Part 1: drain ending with Unauthorized after sign-out.
    val drainGate = CompletableDeferred<Unit>()
    val drainStarted = CompletableDeferred<Unit>()
    val pullGate = CompletableDeferred<Unit>()
    val pullStarted = CompletableDeferred<Unit>()
    val gatedTracker =
      object : Tracker {
        override val id: TrackerId = TrackerId.HARDCOVER

        override suspend fun viewer(token: String) = TrackerResult.Ok(Viewer("test-reader"))

        override suspend fun search(token: String, kind: Kind, query: String) = error("not used")

        override suspend fun facts(token: String, remoteId: String) = error("not used")

        override suspend fun related(token: String, remoteId: String) = error("not used")

        override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> {
          drainStarted.complete(Unit)
          drainGate.await()
          return TrackerResult.Failed(TrackerFailure.Unauthorized)
        }

        override suspend fun write(
          token: String,
          remoteId: String,
          kind: Kind,
          status: Status?,
          progress: Int?,
        ) = error("not used")

        override suspend fun collection(
          token: String,
          kind: Kind,
        ): TrackerResult<List<RemoteEntry>> {
          pullStarted.complete(Unit)
          pullGate.await()
          return TrackerResult.Failed(TrackerFailure.Unauthorized)
        }
      }
    val session = session()
    val repo = repository(gatedTracker)
    val signIn = accountSignIn(gatedTracker, session = session, repo = repo)

    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    repo.save(
      SyncState(
        items =
          listOf(
            Item(
              id = "book-1",
              kind = Kind.BOOK,
              status = Status.CURRENT,
              progress = 5,
              statusChangedAt = NOW,
              updatedAt = NOW,
              links =
                listOf(
                  Link(
                    tracker = TrackerId.HARDCOVER,
                    remoteId = "hc-1",
                    owed = OwedWrite(status = Status.CURRENT, progress = 5),
                  ),
                ),
            ),
          ),
      ),
    )

    val drainJob = async(start = CoroutineStart.UNDISPATCHED) { repo.drain(NOW) }
    drainStarted.await()
    signIn.signOut(TrackerId.HARDCOVER)
    drainGate.complete(Unit)
    drainJob.await()

    assertFalse(
      "drain ending after sign-out must not raise signedOut flag",
      TrackerId.HARDCOVER in repo.state().signedOut,
    )
    assertNull(tokens.token(TrackerId.HARDCOVER))

    // Part 2: pull ending with Unauthorized after sign-out.
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    val pullJob = async(start = CoroutineStart.UNDISPATCHED) { repo.pull(NOW) }
    pullStarted.await()
    signIn.signOut(TrackerId.HARDCOVER)
    pullGate.complete(Unit)
    pullJob.await()

    assertFalse(
      "pull ending after sign-out must not raise signedOut flag",
      TrackerId.HARDCOVER in repo.state().signedOut,
    )
    assertNull(tokens.token(TrackerId.HARDCOVER))
  }

  @Test
  fun staleFailedRefreshAfterSignOutReturnsUnauthorizedAndSendsNoCall() = runBlocking {
    // Part 1: expiring-grant refresh fails transiently after sign-out -> Unauthorized, no API call.
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    endpoint.enqueue(
      HardcoverReply.Http("", HttpStatusCode.ServiceUnavailable),
      HardcoverReply.Http("", HttpStatusCode.OK),
    )
    val session = session()
    val viewer = RecordingHardcover(TrackerResult.Ok(Viewer("test-reader")))
    val signIn = accountSignIn(RefreshingHardcover(viewer, session), session = session)

    endpoint.hold(HardcoverAuth.TOKEN_URL)
    val preRefreshCall =
      async(start = CoroutineStart.UNDISPATCHED) {
        RefreshingHardcover(viewer, session).viewer(ACCESS_TOKEN)
      }
    endpoint.awaitFirstRequest()
    signIn.signOut(TrackerId.HARDCOVER)
    endpoint.release()

    assertEquals(TrackerResult.Failed(TrackerFailure.Unauthorized), preRefreshCall.await())
    assertTrue("deleted token must not be sent", viewer.tokens.isEmpty())
    assertNull(tokens.token(TrackerId.HARDCOVER))

    // Part 2: 401-triggered renew fails with 429 after sign-out -> Unauthorized, no retry call.
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofDays(3))))
    endpoint.enqueue(
      HardcoverReply.Http(
        "",
        HttpStatusCode.TooManyRequests,
        headersOf(HttpHeaders.RetryAfter, "30"),
      ),
      HardcoverReply.Http("", HttpStatusCode.OK),
    )
    val renewViewer = RecordingHardcover(TrackerResult.Failed(TrackerFailure.Unauthorized))
    endpoint.hold(HardcoverAuth.TOKEN_URL)
    val renewCall =
      async(start = CoroutineStart.UNDISPATCHED) {
        RefreshingHardcover(renewViewer, session).viewer(ACCESS_TOKEN)
      }
    endpoint.awaitFirstRequest()
    signIn.signOut(TrackerId.HARDCOVER)
    endpoint.release()

    assertEquals(TrackerResult.Failed(TrackerFailure.Unauthorized), renewCall.await())
    assertEquals(listOf(ACCESS_TOKEN), renewViewer.tokens)
    assertNull(tokens.token(TrackerId.HARDCOVER))

    // Part 3: newer sign-in during a failed refresh proceeds with the newer stored token.
    tokens.save(TrackerId.HARDCOVER, ACCESS_TOKEN)
    tokens.saveGrant(TrackerId.HARDCOVER, TokenGrant(REFRESH_TOKEN, NOW.plus(Duration.ofHours(1))))
    endpoint.enqueue(HardcoverReply.Http("", HttpStatusCode.ServiceUnavailable))
    val newerViewer =
      RecordingHardcover(
        TrackerResult.Ok(Viewer("newer-reader")),
        TrackerResult.Ok(Viewer("newer-reader")),
      )
    val newerSignIn = accountSignIn(RefreshingHardcover(newerViewer, session), session = session)
    endpoint.hold(HardcoverAuth.TOKEN_URL)
    val replacedCall =
      async(start = CoroutineStart.UNDISPATCHED) {
        RefreshingHardcover(newerViewer, session).viewer(ACCESS_TOKEN)
      }
    endpoint.awaitFirstRequest()
    assertEquals(
      SignInResult.SignedIn("newer-reader"),
      newerSignIn.signIn(TrackerId.HARDCOVER, "newer-access-token"),
    )
    endpoint.release()

    assertEquals(TrackerResult.Ok(Viewer("newer-reader")), replacedCall.await())
    assertEquals(listOf("newer-access-token", "newer-access-token"), newerViewer.tokens)
  }

  private fun queryParam(url: String, name: String): String =
    checkNotNull(Uri.parse(url).getQueryParameter(name)) { "missing query param $name in $url" }

  private fun formParam(form: String, name: String): String =
    form
      .split('&')
      .mapNotNull { part ->
        val sep = part.indexOf('=')
        if (sep <= 0) null
        else
          URLDecoder.decode(part.substring(0, sep), "UTF-8") to
            URLDecoder.decode(part.substring(sep + 1), "UTF-8")
      }
      .toMap()[name] ?: error("missing form param $name in $form")

  private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8")

  private fun tokenAnswer(accessToken: String, refreshToken: String): String =
    """{"access_token":"$accessToken","refresh_token":"$refreshToken","expires_in":$EXPIRES_IN,"token_type":"Bearer"}"""
}

private sealed interface HardcoverReply {
  data class Http(
    val body: String,
    val status: HttpStatusCode = HttpStatusCode.OK,
    val headers: io.ktor.http.Headers = headersOf(HttpHeaders.ContentType, "application/json"),
  ) : HardcoverReply

  data class NetworkDown(val error: IOException = IOException("offline")) : HardcoverReply
}

private data class RecordedEndpointRequest(val url: String, val body: String)

private class FakeHardcoverEndpoint {
  private val queue = ArrayDeque<HardcoverReply>()
  val requests = mutableListOf<RecordedEndpointRequest>()

  private var gate: CompletableDeferred<Unit>? = null
  private var firstRequestArrived: CompletableDeferred<Unit>? = null
  private var heldUrl: String? = null

  fun enqueue(vararg replies: HardcoverReply) {
    queue.addAll(replies)
  }

  fun hold(url: String? = null) {
    heldUrl = url
    gate = CompletableDeferred()
    firstRequestArrived = CompletableDeferred()
  }

  suspend fun awaitFirstRequest() {
    checkNotNull(firstRequestArrived).await()
  }

  fun release() {
    gate?.complete(Unit)
  }

  private fun text(content: OutgoingContent): String =
    when (content) {
      is OutgoingContent.ByteArrayContent -> content.bytes().decodeToString()
      is TextContent -> content.text
      else -> ""
    }

  val engine = MockEngine { request ->
    val url = request.url.toString()
    requests += RecordedEndpointRequest(url, text(request.body))
    val reply = queue.removeFirstOrNull()
    if (heldUrl == null || heldUrl == url) {
      firstRequestArrived?.complete(Unit)
      gate?.await()
    }
    when (reply) {
      is HardcoverReply.Http -> respond(reply.body, reply.status, reply.headers)
      is HardcoverReply.NetworkDown -> throw reply.error
      null -> error("unexpected request to $url")
    }
  }
}

private class RecordingHardcover(
  vararg results: TrackerResult<Viewer>,
  private val onCall: (String) -> Unit = {},
) : Tracker {
  private val queued = ArrayDeque(results.toList())
  val tokens = mutableListOf<String>()

  override val id: TrackerId = TrackerId.HARDCOVER

  override suspend fun viewer(token: String): TrackerResult<Viewer> {
    tokens += token
    onCall(token)
    return queued.removeFirstOrNull() ?: TrackerResult.Ok(Viewer("test-reader"))
  }

  override suspend fun search(
    token: String,
    kind: Kind,
    query: String,
  ): TrackerResult<List<Candidate>> = error("not used")

  override suspend fun facts(token: String, remoteId: String): TrackerResult<CandidateFacts> =
    error("not used")

  override suspend fun related(token: String, remoteId: String): TrackerResult<List<Relation>> =
    error("not used")

  override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> =
    TrackerResult.Ok(null)

  override suspend fun write(
    token: String,
    remoteId: String,
    kind: Kind,
    status: Status?,
    progress: Int?,
  ): TrackerResult<Unit> = error("not used")

  override suspend fun collection(
    token: String,
    kind: Kind,
  ): TrackerResult<List<RemoteEntry>> = error("not used")
}

private const val CLIENT_ID = "test-hardcover-client-id"
private const val CODE = "test-hardcover-code"
private const val ACCESS_TOKEN = "hc_at_test_1"
private const val REFRESH_TOKEN = "hc_rt_test_1"
private const val NEW_ACCESS_TOKEN = "hc_at_test_2"
private const val NEW_REFRESH_TOKEN = "hc_rt_test_2"
private const val EXPIRES_IN = 604800L
