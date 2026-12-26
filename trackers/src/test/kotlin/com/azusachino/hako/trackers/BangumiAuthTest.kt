package com.azusachino.hako.trackers

import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerResult
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bangumi's OAuth authorization code grant, on a `MockEngine`: the URL the browser opens, the form
 * the exchange and the refresh send, and the tokens and failures they map back. Every expected
 * value is written from Bangumi's
 * [How to Auth](https://github.com/bangumi/api/blob/master/docs-raw/How-to-Auth.md), not recorded
 * from a registered app; the client id and secret are placeholders.
 */
class BangumiAuthTest {
  /**
   * The authorize page: the guide's `GET https://bgm.tv/oauth/authorize` with the client, the code
   * response type, the redirect and the state. The redirect is a custom scheme with a colon and two
   * slashes, so it has to arrive percent-encoded inside the single `redirect_uri` value.
   */
  @Test
  fun authorizeUrlCarriesTheClientTheRedirectAndTheState() {
    val fake = FakeBangumiAuth()

    assertEquals(
      "https://bgm.tv/oauth/authorize?client_id=test-client-id&response_type=code" +
        "&redirect_uri=hako%3A%2F%2Fbangumi-auth&state=test-state",
      fake.auth.authorizeUrl(CLIENT_ID, REDIRECT_URI, STATE),
    )
    // Building the URL is not a request: the app hands it to the browser.
    assertTrue(fake.requests.isEmpty())
  }

  /** Step 3 of the guide: the code, its client and the redirect become the tokens. */
  @Test
  fun exchangePostsTheCodeAsAFormAndReturnsTheTokens() {
    val fake = FakeBangumiAuth(Reply.Http(HttpStatusCode.OK, fixtureAuth("tokens.json")))
    val result = runBlocking { fake.auth.exchange(CLIENT_ID, CLIENT_SECRET, CODE, REDIRECT_URI) }

    assertEquals(
      TrackerResult.Ok(
        BangumiTokens(
          accessToken = "test-access-token",
          refreshToken = "test-refresh-token",
          expiresIn = 604800,
          userId = 1001,
        ),
      ),
      result,
    )
    val request = fake.requests.single()
    assertEquals("POST", request.method)
    assertEquals("https://bgm.tv/oauth/access_token", request.url)
    assertEquals("hako-android/0.1.0", request.userAgent)
    assertTrue(request.isForm)
    assertEquals(
      "grant_type=authorization_code&client_id=test-client-id&client_secret=test-secret" +
        "&code=test-code&redirect_uri=hako%3A%2F%2Fbangumi-auth",
      request.body,
    )
  }

  /**
   * The guide's refresh: the same endpoint with `grant_type=refresh_token` and the stored token.
   */
  @Test
  fun refreshPostsTheRefreshTokenAndReturnsTheNewPair() {
    val fake = FakeBangumiAuth(Reply.Http(HttpStatusCode.OK, fixtureAuth("tokens-refreshed.json")))
    val result = runBlocking {
      fake.auth.refresh(CLIENT_ID, CLIENT_SECRET, REFRESH_TOKEN, REDIRECT_URI)
    }

    assertEquals(
      TrackerResult.Ok(
        BangumiTokens(
          accessToken = "test-access-token-2",
          refreshToken = "test-refresh-token-2",
          expiresIn = 604800,
          // The guide documents no `user_id` in the refresh answer.
          userId = null,
        ),
      ),
      result,
    )
    val request = fake.requests.single()
    assertEquals("POST", request.method)
    assertEquals("https://bgm.tv/oauth/access_token", request.url)
    assertEquals("hako-android/0.1.0", request.userAgent)
    assertTrue(request.isForm)
    assertEquals(
      "grant_type=refresh_token&client_id=test-client-id&client_secret=test-secret" +
        "&refresh_token=test-refresh-token&redirect_uri=hako%3A%2F%2Fbangumi-auth",
      request.body,
    )
  }

  /**
   * AC-39 and ADR 0003: the secret is in the form body and never in the URL, so it reaches nothing
   * that records a URL — a log, a proxy or a browser history.
   */
  @Test
  fun theClientSecretTravelsInTheFormOnly() {
    val fake = FakeBangumiAuth(Reply.Http(HttpStatusCode.OK, fixtureAuth("tokens.json")))
    runBlocking { fake.auth.exchange(CLIENT_ID, CLIENT_SECRET, CODE, REDIRECT_URI) }

    val request = fake.requests.single()
    assertFalse(request.url.contains("client_secret"))
    assertFalse(request.url.contains(CLIENT_SECRET))
    assertTrue(request.body.contains("client_secret=$CLIENT_SECRET"))
  }

  /** A code Bangumi refuses is a rejection carrying its reason, not a retry. */
  @Test
  fun aRejectedCodeIsARejectionWithTheReasonBangumiGave() {
    val fake =
      FakeBangumiAuth(
        Reply.Http(HttpStatusCode.BadRequest, fixtureAuth("error-invalid-grant.json")),
      )

    assertEquals(
      TrackerResult.Failed(
        TrackerFailure.Rejected("invalid_grant: the authorization code is invalid"),
      ),
      runBlocking { fake.auth.exchange(CLIENT_ID, CLIENT_SECRET, CODE, REDIRECT_URI) },
    )
  }

  /** A rejected refresh (an expired, revoked or rotated token) reads the same way. */
  @Test
  fun aRejectedRefreshIsARejection() {
    val fake =
      FakeBangumiAuth(
        Reply.Http(HttpStatusCode.BadRequest, fixtureAuth("error-invalid-token.json")),
      )

    assertEquals(
      TrackerResult.Failed(
        TrackerFailure.Rejected("invalid_grant: the refresh token is invalid"),
      ),
      runBlocking { fake.auth.refresh(CLIENT_ID, CLIENT_SECRET, REFRESH_TOKEN, REDIRECT_URI) },
    )
  }

  /** A 5xx is rule 10's retryable case, on either grant. */
  @Test
  fun aServerErrorIsRetryable() {
    val fake =
      FakeBangumiAuth(
        Reply.Http(HttpStatusCode.InternalServerError),
        Reply.Http(HttpStatusCode.BadGateway),
      )

    assertEquals(
      TrackerResult.Failed(TrackerFailure.BadAnswer(500)),
      runBlocking { fake.auth.exchange(CLIENT_ID, CLIENT_SECRET, CODE, REDIRECT_URI) },
    )
    assertEquals(
      TrackerResult.Failed(TrackerFailure.BadAnswer(502)),
      runBlocking { fake.auth.refresh(CLIENT_ID, CLIENT_SECRET, REFRESH_TOKEN, REDIRECT_URI) },
    )
  }

  /** An engine that got no answer at all is retried, as every other client's read is. */
  @Test
  fun anUnreachableHostIsRetryable() {
    val fake = FakeBangumiAuth(Reply.NetworkDown())

    assertEquals(
      TrackerResult.Failed(TrackerFailure.Transient),
      runBlocking { fake.auth.exchange(CLIENT_ID, CLIENT_SECRET, CODE, REDIRECT_URI) },
    )
  }

  /** RFC 6749's invalid-client answer arrives as a 401, which marks Bangumi signed out. */
  @Test
  fun aRefusedClientIsSignedOut() {
    val fake = FakeBangumiAuth(Reply.Http(HttpStatusCode.Unauthorized))

    assertEquals(
      TrackerResult.Failed(TrackerFailure.Unauthorized),
      runBlocking { fake.auth.refresh(CLIENT_ID, CLIENT_SECRET, REFRESH_TOKEN, REDIRECT_URI) },
    )
  }

  /** A 200 that carries no token is retried rather than stored as an empty sign-in. */
  @Test
  fun anAnswerWithoutAnAccessTokenIsRetryable() {
    val fake =
      FakeBangumiAuth(
        Reply.Http(HttpStatusCode.OK, """{"refresh_token": "test-refresh-token"}"""),
      )

    assertEquals(
      TrackerResult.Failed(TrackerFailure.Transient),
      runBlocking { fake.auth.exchange(CLIENT_ID, CLIENT_SECRET, CODE, REDIRECT_URI) },
    )
  }

  private fun fixtureAuth(name: String): String =
    checkNotNull(BangumiAuth::class.java.getResourceAsStream("/bangumi-auth/$name")) {
        "missing test fixture $name"
      }
      .use { it.readBytes().toString(Charsets.UTF_8) }
}

/** The guide's placeholders: no registered app, account, token or secret is involved. */
private const val CLIENT_ID = "test-client-id"

private const val CLIENT_SECRET = "test-secret"

private const val CODE = "test-code"

private const val REFRESH_TOKEN = "test-refresh-token"

private const val REDIRECT_URI = "hako://bangumi-auth"

private const val STATE = "test-state"

/** One request as the client sent it, its body read whole so a form can be asserted. */
private data class AuthRequest(
  val method: String,
  val url: String,
  val userAgent: String?,
  val contentType: String?,
  val body: String,
) {
  val isForm: Boolean
    get() = contentType?.startsWith("application/x-www-form-urlencoded") == true
}

/**
 * A `MockEngine` that answers the queued replies in order and records every request. A request with
 * no reply left is a bug in the client, so it fails the test instead of inventing an answer.
 */
private class FakeBangumiAuth(vararg replies: Reply) {
  private val queue = ArrayDeque(replies.toList())
  val requests = mutableListOf<AuthRequest>()

  private fun text(content: OutgoingContent): String =
    when (content) {
      is OutgoingContent.ByteArrayContent -> content.bytes().decodeToString()
      is TextContent -> content.text
      else -> ""
    }

  private val engine = MockEngine { request ->
    requests +=
      AuthRequest(
        method = request.method.value,
        url = request.url.toString(),
        userAgent = request.headers[HttpHeaders.UserAgent],
        contentType = request.body.contentType?.toString(),
        body = text(request.body),
      )
    when (val reply = queue.removeFirstOrNull()) {
      is Reply.Http -> respond(reply.body, reply.status, reply.headers)
      is Reply.NetworkDown -> throw reply.error
      null -> error("unexpected ${request.method.value} ${request.url}")
    }
  }

  val auth = BangumiAuth(engine)
}
