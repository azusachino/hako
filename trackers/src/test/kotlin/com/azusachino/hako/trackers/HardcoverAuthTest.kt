package com.azusachino.hako.trackers

import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerResult
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AC-83: Hardcover's OAuth 2.1 authorization code + PKCE S256 grant on a `MockEngine`. Source:
 * <https://github.com/hardcoverapp/hardcover-docs/blob/HEAD/src/content/docs/api/OAuth.mdx>.
 */
class HardcoverAuthTest {
  @Test
  fun authorizeUrlCarriesAllRequiredPkceAndScopeParameters() {
    val fake = FakeHardcoverAuth()

    val url =
      fake.auth.authorizeUrl(
        clientId = CLIENT_ID,
        redirectUri = REDIRECT_URI,
        state = STATE,
        codeChallenge = CODE_CHALLENGE,
      )
    val parsed = Url(url)

    assertEquals("https", parsed.protocol.name)
    assertEquals("hardcover.app", parsed.host)
    assertEquals("/oauth2/authorize", parsed.encodedPath)
    assertEquals("code", parsed.parameters["response_type"])
    assertEquals(CLIENT_ID, parsed.parameters["client_id"])
    assertEquals(REDIRECT_URI, parsed.parameters["redirect_uri"])
    assertEquals(STATE, parsed.parameters["state"])
    assertEquals(CODE_CHALLENGE, parsed.parameters["code_challenge"])
    assertEquals("S256", parsed.parameters["code_challenge_method"])
    assertEquals(
      "read:me:content read:catalog read:library write:library offline_access",
      parsed.parameters["scope"],
    )
    assertEquals(
      setOf(
        "response_type",
        "client_id",
        "redirect_uri",
        "state",
        "code_challenge",
        "code_challenge_method",
        "scope",
      ),
      parsed.parameters.names(),
    )
    assertTrue(fake.requests.isEmpty())
  }

  /** RFC 7636 Appendix B published S256 test vector. */
  @Test
  fun codeChallengeMatchesRfc7636AppendixBVector() {
    assertEquals(
      "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
      HardcoverAuth.codeChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
    )
  }

  @Test
  fun generatedCodeVerifierMeetsRfc7636LengthAndCharset() {
    val verifier = HardcoverAuth.generateCodeVerifier()
    assertTrue("verifier length ${verifier.length} must be in 43..128", verifier.length in 43..128)
    assertTrue(verifier.matches(Regex("^[A-Za-z0-9._~-]+$")))
  }

  @Test
  fun exchangePostsCodeAndVerifierWithoutClientSecret() {
    val fake = FakeHardcoverAuth(Reply.Http(HttpStatusCode.OK, fixtureAuth("tokens.json")))

    val result = runBlocking {
      fake.auth.exchange(CLIENT_ID, CODE, CODE_VERIFIER, REDIRECT_URI)
    }

    assertEquals(
      TrackerResult.Ok(
        HardcoverTokens(
          accessToken = "hc_at_test_token_1",
          refreshToken = "hc_rt_test_token_1",
          expiresIn = 604800,
        ),
      ),
      result,
    )
    val request = fake.requests.single()
    assertEquals("POST", request.method)
    assertEquals("https://api.hardcover.app/oauth2/token", request.url)
    assertEquals("hako-android/0.1.0", request.userAgent)
    assertTrue(request.isForm)
    assertFalse(request.body.contains("client_secret"))
    assertEquals(
      "grant_type=authorization_code&client_id=$CLIENT_ID&code=$CODE" +
        "&code_verifier=$CODE_VERIFIER&redirect_uri=hako%3A%2F%2Fhardcover-auth",
      request.body,
    )
  }

  @Test
  fun refreshPostsRefreshTokenWithoutClientSecret() {
    val fake =
      FakeHardcoverAuth(Reply.Http(HttpStatusCode.OK, fixtureAuth("tokens-refreshed.json")))

    val result = runBlocking { fake.auth.refresh(CLIENT_ID, REFRESH_TOKEN) }

    assertEquals(
      TrackerResult.Ok(
        HardcoverTokens(
          accessToken = "hc_at_test_token_2",
          refreshToken = "hc_rt_test_token_2",
          expiresIn = 604800,
        ),
      ),
      result,
    )
    val request = fake.requests.single()
    assertEquals("POST", request.method)
    assertEquals("https://api.hardcover.app/oauth2/token", request.url)
    assertTrue(request.isForm)
    assertFalse(request.body.contains("client_secret"))
    assertEquals(
      "grant_type=refresh_token&client_id=$CLIENT_ID&refresh_token=$REFRESH_TOKEN",
      request.body,
    )
  }

  @Test
  fun revokePostsTokenToTheRevokeEndpoint() {
    val fake = FakeHardcoverAuth(Reply.Http(HttpStatusCode.OK, ""))

    val result = runBlocking { fake.auth.revoke(CLIENT_ID, REFRESH_TOKEN) }

    assertEquals(TrackerResult.Ok(Unit), result)
    val request = fake.requests.single()
    assertEquals("POST", request.method)
    assertEquals("https://api.hardcover.app/oauth2/revoke", request.url)
    assertTrue(request.isForm)
    assertEquals(
      "token=$REFRESH_TOKEN&token_type_hint=refresh_token&client_id=$CLIENT_ID",
      request.body,
    )
  }

  @Test
  fun rejectedExchangeAndRefreshReturnRejectedWithReason() {
    val fake =
      FakeHardcoverAuth(
        Reply.Http(HttpStatusCode.BadRequest, fixtureAuth("error-invalid-grant.json")),
        Reply.Http(HttpStatusCode.BadRequest, fixtureAuth("error-invalid-grant.json")),
      )

    assertEquals(
      TrackerResult.Failed(
        TrackerFailure.Rejected("invalid_grant: the authorization code is invalid or expired"),
      ),
      runBlocking { fake.auth.exchange(CLIENT_ID, CODE, CODE_VERIFIER, REDIRECT_URI) },
    )
    assertEquals(
      TrackerResult.Failed(
        TrackerFailure.Rejected("invalid_grant: the authorization code is invalid or expired"),
      ),
      runBlocking { fake.auth.refresh(CLIENT_ID, REFRESH_TOKEN) },
    )
  }

  @Test
  fun serverErrorRateLimitUnauthorizedAndNetworkFailureMapThroughHttpFailures() {
    val fake =
      FakeHardcoverAuth(
        Reply.Http(HttpStatusCode.InternalServerError),
        Reply.Http(
          HttpStatusCode.TooManyRequests,
          headers = headersOf(HttpHeaders.RetryAfter, "45"),
        ),
        Reply.Http(HttpStatusCode.Unauthorized),
        Reply.NetworkDown(),
        Reply.Http(HttpStatusCode.OK, """{"refresh_token":"hc_rt_only"}"""),
      )

    assertEquals(
      TrackerResult.Failed(TrackerFailure.BadAnswer(500)),
      runBlocking { fake.auth.refresh(CLIENT_ID, REFRESH_TOKEN) },
    )
    assertEquals(
      TrackerResult.Failed(TrackerFailure.RateLimited(45.seconds)),
      runBlocking { fake.auth.refresh(CLIENT_ID, REFRESH_TOKEN) },
    )
    assertEquals(
      TrackerResult.Failed(TrackerFailure.Unauthorized),
      runBlocking { fake.auth.refresh(CLIENT_ID, REFRESH_TOKEN) },
    )
    assertEquals(
      TrackerResult.Failed(TrackerFailure.Transient),
      runBlocking { fake.auth.exchange(CLIENT_ID, CODE, CODE_VERIFIER, REDIRECT_URI) },
    )
    assertEquals(
      TrackerResult.Failed(TrackerFailure.Transient),
      runBlocking { fake.auth.exchange(CLIENT_ID, CODE, CODE_VERIFIER, REDIRECT_URI) },
    )
  }

  @Test
  fun nonJsonErrorBodyDoesNotLeakIntoRejectionReason() {
    val fake =
      FakeHardcoverAuth(
        Reply.Http(
          HttpStatusCode.BadRequest,
          "bad request with echoed $CODE_VERIFIER and $CLIENT_ID",
        ),
      )

    val result = runBlocking { fake.auth.exchange(CLIENT_ID, CODE, CODE_VERIFIER, REDIRECT_URI) }

    assertEquals(TrackerResult.Failed(TrackerFailure.Rejected("Bad Request")), result)
  }

  private fun fixtureAuth(name: String): String =
    checkNotNull(HardcoverAuth::class.java.getResourceAsStream("/hardcover-auth/$name")) {
        "missing test fixture $name"
      }
      .use { it.readBytes().toString(Charsets.UTF_8) }
}

private const val CLIENT_ID = "test-hardcover-client-id"
private const val CODE = "test-auth-code"
private const val CODE_VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
private const val CODE_CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
private const val REFRESH_TOKEN = "hc_rt_test_token_1"
private const val REDIRECT_URI = "hako://hardcover-auth"
private const val STATE = "test-state-value"

private data class HardcoverAuthRequest(
  val method: String,
  val url: String,
  val userAgent: String?,
  val contentType: String?,
  val body: String,
) {
  val isForm: Boolean
    get() = contentType?.startsWith("application/x-www-form-urlencoded") == true
}

private class FakeHardcoverAuth(vararg replies: Reply) {
  private val queue = ArrayDeque(replies.toList())
  val requests = mutableListOf<HardcoverAuthRequest>()

  private fun text(content: OutgoingContent): String =
    when (content) {
      is OutgoingContent.ByteArrayContent -> content.bytes().decodeToString()
      is TextContent -> content.text
      else -> ""
    }

  private val engine = MockEngine { request ->
    requests +=
      HardcoverAuthRequest(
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

  val auth = HardcoverAuth(engine)
}
