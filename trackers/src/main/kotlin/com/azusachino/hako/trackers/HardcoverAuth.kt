package com.azusachino.hako.trackers

import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * AC-83: Hardcover's OAuth 2.1 authorization code grant with PKCE S256 for public native clients
 * (no client secret). Source:
 * <https://github.com/hardcoverapp/hardcover-docs/blob/HEAD/src/content/docs/api/OAuth.mdx>.
 */
class HardcoverAuth(
  engine: HttpClientEngine,
  private val appVersion: String = HakoClient.VERSION,
) {
  private val http = HttpClient(engine) { expectSuccess = false }
  private val json = Json { ignoreUnknownKeys = true }

  /**
   * The authorize page opened in the browser. `response_type=code` and `code_challenge_method=S256`
   * are required for every Hardcover client.
   */
  fun authorizeUrl(
    clientId: String,
    redirectUri: String,
    state: String,
    codeChallenge: String,
    scope: String = SCOPES,
  ): String = buildString {
    append(AUTHORIZE_URL)
    append("?response_type=").append(RESPONSE_TYPE_CODE)
    append("&client_id=").append(clientId.encodeURLParameter())
    append("&redirect_uri=").append(redirectUri.encodeURLParameter())
    append("&state=").append(state.encodeURLParameter())
    append("&code_challenge=").append(codeChallenge.encodeURLParameter())
    append("&code_challenge_method=").append(CODE_CHALLENGE_METHOD_S256)
    append("&scope=").append(scope.encodeURLParameter())
  }

  /** Exchanges the redirect's authorization `code` and the attempt's `code_verifier` for tokens. */
  suspend fun exchange(
    clientId: String,
    code: String,
    codeVerifier: String,
    redirectUri: String,
  ): TrackerResult<HardcoverTokens> =
    token(
      Parameters.build {
        append("grant_type", GRANT_AUTHORIZATION_CODE)
        append("client_id", clientId)
        append("code", code)
        append("code_verifier", codeVerifier)
        append("redirect_uri", redirectUri)
      },
    )

  /**
   * Exchanges a rotating `refresh_token` for a fresh access and refresh token pair. Scopes are
   * omitted so Hardcover issues the same consented scopes as the previous token.
   */
  suspend fun refresh(
    clientId: String,
    refreshToken: String,
  ): TrackerResult<HardcoverTokens> =
    token(
      Parameters.build {
        append("grant_type", GRANT_REFRESH_TOKEN)
        append("client_id", clientId)
        append("refresh_token", refreshToken)
      },
    )

  /** Best-effort RFC 7009 token revocation so signing out clears the session on Hardcover. */
  suspend fun revoke(
    clientId: String,
    token: String,
    tokenTypeHint: String = TOKEN_TYPE_HINT_REFRESH,
  ): TrackerResult<Unit> =
    try {
      val response =
        http.request(REVOKE_URL) {
          method = HttpMethod.Post
          header(HttpHeaders.UserAgent, HakoClient.userAgent(appVersion))
          setBody(
            FormDataContent(
              Parameters.build {
                append("token", token)
                append("token_type_hint", tokenTypeHint)
                append("client_id", clientId)
              },
            ),
          )
        }
      val body = response.bodyAsText()
      if (response.status.isSuccess()) TrackerResult.Ok(Unit)
      else
        TrackerResult.Failed(
          HttpFailures.of(response.status, response.headers[HttpHeaders.RetryAfter]) {
            reason(body, response.status)
          },
        )
    } catch (e: IOException) {
      TrackerResult.Failed(TrackerFailure.Transient)
    }

  private suspend fun token(form: Parameters): TrackerResult<HardcoverTokens> =
    try {
      val response =
        http.request(TOKEN_URL) {
          method = HttpMethod.Post
          header(HttpHeaders.UserAgent, HakoClient.userAgent(appVersion))
          setBody(FormDataContent(form))
        }
      val body = response.bodyAsText()
      if (response.status.isSuccess()) readable(body)
      else
        TrackerResult.Failed(
          HttpFailures.of(response.status, response.headers[HttpHeaders.RetryAfter]) {
            reason(body, response.status)
          },
        )
    } catch (e: IOException) {
      TrackerResult.Failed(TrackerFailure.Transient)
    }

  private fun readable(body: String): TrackerResult<HardcoverTokens> =
    try {
      TrackerResult.Ok(tokens(body))
    } catch (e: SerializationException) {
      TrackerResult.Failed(TrackerFailure.Transient)
    } catch (e: MalformedBody) {
      TrackerResult.Failed(TrackerFailure.Transient)
    }

  private fun tokens(body: String): HardcoverTokens {
    val answer = json.decodeFromString<HardcoverAuthResponse>(body)
    if (answer.accessToken.isBlank()) malformed("Hardcover's token answer holds no access token")
    return HardcoverTokens(
      accessToken = answer.accessToken,
      refreshToken = answer.refreshToken,
      expiresIn = answer.expiresIn,
    )
  }

  companion object {
    const val AUTHORIZE_URL: String = "https://hardcover.app/oauth2/authorize"

    const val TOKEN_URL: String = "https://api.hardcover.app/oauth2/token"

    const val REVOKE_URL: String = "https://api.hardcover.app/oauth2/revoke"

    /** RFC 9207 issuer returned in the redirect's `iss` parameter. */
    const val ISSUER: String = "https://api.hardcover.app"

    /** Exact scopes hako requests from Hardcover, nothing more (v0.5 D3). */
    const val SCOPES: String =
      "read:me:content read:catalog read:library write:library offline_access"

    private const val RESPONSE_TYPE_CODE = "code"
    private const val CODE_CHALLENGE_METHOD_S256 = "S256"
    private const val GRANT_AUTHORIZATION_CODE = "authorization_code"
    private const val GRANT_REFRESH_TOKEN = "refresh_token"
    private const val TOKEN_TYPE_HINT_REFRESH = "refresh_token"

    private val ERROR_JSON = Json { ignoreUnknownKeys = true }

    /**
     * Generates a fresh RFC 7636 PKCE `code_verifier` with 256 bits of entropy (43 base64url
     * characters, within the 43–128 character range).
     */
    fun generateCodeVerifier(random: SecureRandom = SecureRandom()): String {
      val bytes = ByteArray(32).also(random::nextBytes)
      return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** Computes the RFC 7636 S256 `code_challenge` for [verifier]. */
    fun codeChallenge(verifier: String): String {
      val digest =
        MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
      return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    /**
     * Extracts RFC 6749 §5.2 `error` and `error_description` without echoing raw response bodies
     * that could carry reflected request parameters or credentials.
     */
    private fun reason(body: String, status: HttpStatusCode): String {
      val detail =
        try {
          ERROR_JSON.decodeFromString<HardcoverAuthError>(body)
        } catch (e: SerializationException) {
          null
        }
      val described =
        listOfNotNull(
            detail?.error?.takeIf { it.isNotBlank() },
            detail?.description?.takeIf { it.isNotBlank() },
          )
          .joinToString(": ")
      return described.ifBlank { status.description }
    }
  }
}

/** AC-83: the OAuth token pair returned by Hardcover's token endpoint. */
data class HardcoverTokens(
  val accessToken: String,
  val refreshToken: String,
  /** `expires_in`; Hardcover access tokens last one week (604800 seconds). */
  val expiresIn: Long,
)

@Serializable
private data class HardcoverAuthResponse(
  @SerialName("access_token") val accessToken: String = "",
  @SerialName("refresh_token") val refreshToken: String = "",
  @SerialName("expires_in") val expiresIn: Long = 0,
)

@Serializable
private data class HardcoverAuthError(
  val error: String = "",
  @SerialName("error_description") val description: String = "",
)
