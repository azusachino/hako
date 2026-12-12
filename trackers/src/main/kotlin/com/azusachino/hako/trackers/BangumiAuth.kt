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
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Bangumi's sign-in: the OAuth 2.0 authorization code grant AC-39 names. Source: Bangumi's
 * [How to Auth](https://github.com/bangumi/api/blob/master/docs-raw/How-to-Auth.md). The guide's
 * own note that the *user* base URL differs from the API's matters here, so every host and path
 * below is the guide's, not [BangumiTracker]'s `api.bgm.tv`:
 * - `GET https://bgm.tv/oauth/authorize` with `client_id`, `response_type=code`, `redirect_uri` and
 *   `state`;
 * - `POST https://bgm.tv/oauth/access_token` with `grant_type=authorization_code`, `client_id`,
 *   `client_secret`, `code` and `redirect_uri`, answering `access_token`, `refresh_token`,
 *   `expires_in` and `user_id`;
 * - the same token endpoint with `grant_type=refresh_token` and the refresh token, answering a new
 *   access token and a new refresh token.
 *
 * The guide documents no public-client or PKCE variant, so the exchange needs the client secret
 * that hako reads from untracked build properties (`docs/decisions/0003`). The secret travels in
 * the form body, never in the URL, so it cannot reach a log, a proxy or a browser history.
 *
 * This class only speaks the protocol: opening the browser, keeping the redirect and storing the
 * refresh token are the app's (slice 20). It is stateless, and its HTTP engine arrives as a
 * constructor argument, so this module still needs no Android.
 */
class BangumiAuth(
  engine: HttpClientEngine,
  private val appVersion: String = HakoClient.VERSION,
) {
  private val http = HttpClient(engine) { expectSuccess = false }
  private val json = Json { ignoreUnknownKeys = true }

  /**
   * The page the owner's browser opens. `response_type` is fixed to `code`, the only value the
   * guide documents, and `scope` is left out because the guide says Bangumi has not implemented it.
   * Every value is percent-encoded, so the registered redirect `hako://bangumi-auth` travels as one
   * query value.
   */
  fun authorizeUrl(clientId: String, redirectUri: String, state: String): String = buildString {
    append(AUTHORIZE_URL)
    append("?client_id=").append(clientId.encodeURLParameter())
    append("&response_type=").append(RESPONSE_TYPE_CODE)
    append("&redirect_uri=").append(redirectUri.encodeURLParameter())
    append("&state=").append(state.encodeURLParameter())
  }

  /**
   * Step 3 of the guide: trades the `code` Bangumi put on the redirect for the two tokens. The
   * answer is the only place `user_id` is documented, so [BangumiTokens.userId] is known after it.
   */
  suspend fun exchange(
    clientId: String,
    clientSecret: String,
    code: String,
    redirectUri: String,
  ): TrackerResult<BangumiTokens> =
    token(
      Parameters.build {
        append("grant_type", GRANT_AUTHORIZATION_CODE)
        append("client_id", clientId)
        append("client_secret", clientSecret)
        append("code", code)
        append("redirect_uri", redirectUri)
      },
    )

  /**
   * Renews the pair before the access token's `expires_in` runs out. The guide documents no
   * `user_id` in this answer, so the caller keeps the one its exchange stored.
   */
  suspend fun refresh(
    clientId: String,
    clientSecret: String,
    refreshToken: String,
    redirectUri: String,
  ): TrackerResult<BangumiTokens> =
    token(
      Parameters.build {
        append("grant_type", GRANT_REFRESH_TOKEN)
        append("client_id", clientId)
        append("client_secret", clientSecret)
        append("refresh_token", refreshToken)
        append("redirect_uri", redirectUri)
      },
    )

  /**
   * One call to the token endpoint, whichever grant it carries. The failure mapping is every other
   * client's (`docs/spec.md` rule 10, in [HttpFailures]): 401 signs the tracker out, 5xx and an
   * unreachable host are retried, and any other 4xx is a rejection carrying the reason.
   */
  private suspend fun token(form: Parameters): TrackerResult<BangumiTokens> =
    try {
      val response =
        http.request(TOKEN_URL) {
          method = HttpMethod.Post
          header(HttpHeaders.UserAgent, HakoClient.userAgent(appVersion))
          // `FormDataContent` is `application/x-www-form-urlencoded`, the encoding the guide's
          // parameter tables describe, and it keeps the secret out of the URL.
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

  /** A body this client cannot read is retried like a timeout, as every other client does. */
  private fun readable(body: String): TrackerResult<BangumiTokens> =
    try {
      TrackerResult.Ok(tokens(body))
    } catch (e: SerializationException) {
      TrackerResult.Failed(TrackerFailure.Transient)
    } catch (e: MalformedBody) {
      TrackerResult.Failed(TrackerFailure.Transient)
    }

  /** The guide's answer fields, and an answer with no access token is no answer at all. */
  private fun tokens(body: String): BangumiTokens {
    val answer = json.decodeFromString<BangumiAuthResponse>(body)
    if (answer.accessToken.isBlank()) malformed("Bangumi's token answer holds no access token")
    return BangumiTokens(
      accessToken = answer.accessToken,
      refreshToken = answer.refreshToken,
      expiresIn = answer.expiresIn,
      userId = answer.userId,
    )
  }

  companion object {
    /** The guide's authorize page. */
    const val AUTHORIZE_URL: String = "https://bgm.tv/oauth/authorize"

    /** The guide's token endpoint, shared by the code exchange and the refresh. */
    const val TOKEN_URL: String = "https://bgm.tv/oauth/access_token"

    /** `response_type`: the guide documents `code` only. */
    private const val RESPONSE_TYPE_CODE = "code"

    private const val GRANT_AUTHORIZATION_CODE = "authorization_code"

    private const val GRANT_REFRESH_TOKEN = "refresh_token"

    private const val REASON_LIMIT = 200

    /**
     * The error answer is read by its own instance, so a field this client does not know — the
     * `status_code` Bangumi sends beside it — is not a reason to lose the reason.
     */
    private val ERROR_JSON = Json { ignoreUnknownKeys = true }

    /**
     * Why a 4xx was rejected. The shape is RFC 6749 §5.2's error answer, the RFC the guide links to
     * for the grant type: a rejected exchange names the reason and never echoes the request back,
     * so a secret cannot leave in a reason this client shows. A body that is not that shape is used
     * as it came.
     */
    private fun reason(body: String, status: HttpStatusCode): String {
      val detail =
        try {
          ERROR_JSON.decodeFromString<BangumiAuthError>(body)
        } catch (e: SerializationException) {
          null
        }
      val described =
        listOfNotNull(
            detail?.error?.takeIf { it.isNotBlank() },
            detail?.description?.takeIf { it.isNotBlank() },
          )
          .joinToString(": ")
      return described.ifBlank { body.trim().take(REASON_LIMIT).ifBlank { status.description } }
    }
  }
}

/**
 * What sign-in yields (AC-39): the access token, the refresh token that renews it, its lifetime in
 * seconds and the Bangumi account it belongs to.
 */
data class BangumiTokens(
  val accessToken: String,
  val refreshToken: String,
  /** `expires_in`; the guide documents a week (604800 seconds). */
  val expiresIn: Long,
  /** `user_id`, which only the exchange's answer documents, so a refresh leaves it `null`. */
  val userId: Long? = null,
)

/**
 * The token endpoint's answer, named as the guide's field table names it: `access_token`,
 * `refresh_token`, `expires_in` and `user_id`. The `token_type` and `scope` beside them are read by
 * nothing here — hako sends `Bearer` because the guide says so and asks for no scope — so they are
 * left to `ignoreUnknownKeys` rather than declared and unused.
 */
@Serializable
private data class BangumiAuthResponse(
  @SerialName("access_token") val accessToken: String = "",
  @SerialName("refresh_token") val refreshToken: String = "",
  @SerialName("expires_in") val expiresIn: Long = 0,
  @SerialName("user_id") val userId: Long? = null,
)

/** RFC 6749 §5.2's rejected answer: an `error` code and its `error_description`. */
@Serializable
private data class BangumiAuthError(
  val error: String = "",
  @SerialName("error_description") val description: String = "",
)
