package com.azusachino.hako.trackers

import com.azusachino.hako.core.model.TrackerFailure
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

internal const val TOKEN = "test-token"

/** AC-59's signed-out account: a blank token, whose requests carry no `Authorization` header. */
internal const val BLANK_TOKEN = ""

/** A hand-written reply shaped from the OpenAPI document, not a recording of a real account. */
internal sealed interface Reply {
  data class Http(
    val status: HttpStatusCode,
    val body: String = "",
    val headers: Headers = jsonHeaders(),
  ) : Reply

  /** The engine got no answer at all, which [java.io.IOException] is what Ktor reports. */
  data class NetworkDown(val error: IOException = IOException("network down")) : Reply
}

internal fun jsonHeaders(): Headers = headersOf(HttpHeaders.ContentType, "application/json")

/** Everything the client put on the wire, so a test can assert the exact request it sends. */
internal data class Recorded(
  val method: String,
  val url: String,
  val authorization: String?,
  val userAgent: String?,
  val contentType: String?,
  val body: String,
) {
  val isJson: Boolean
    get() = contentType?.startsWith("application/json") == true
}

/**
 * A `MockEngine` that answers the queued replies in order and records every request. A request with
 * no reply left is a bug in the client, so it fails the test instead of inventing an answer.
 */
internal class FakeBangumi(vararg replies: Reply) {
  private val queue = ArrayDeque(replies.toList())
  val requests = mutableListOf<Recorded>()

  private val engine = MockEngine { request ->
    requests +=
      Recorded(
        method = request.method.value,
        url = request.url.toString(),
        authorization = request.headers[HttpHeaders.Authorization],
        userAgent = request.headers[HttpHeaders.UserAgent],
        contentType = request.body.contentType?.toString(),
        body = (request.body as? TextContent)?.text.orEmpty(),
      )
    when (val reply = queue.removeFirstOrNull()) {
      is Reply.Http -> respond(reply.body, reply.status, reply.headers)
      is Reply.NetworkDown -> throw reply.error
      null -> error("unexpected ${request.method.value} ${request.url}")
    }
  }

  val tracker = BangumiTracker(engine)
}

/** `docs/spec.md` rule 10, one reply per case, in the order the spec names them. */
internal val failures: List<Pair<Reply, TrackerFailure>> =
  listOf(
    Reply.Http(HttpStatusCode.Unauthorized) to TrackerFailure.Unauthorized,
    Reply.Http(HttpStatusCode.TooManyRequests, headers = headersOf(HttpHeaders.RetryAfter, "30")) to
      TrackerFailure.RateLimited(30.seconds),
    Reply.Http(HttpStatusCode.TooManyRequests) to TrackerFailure.RateLimited(60.seconds),
    Reply.Http(HttpStatusCode.InternalServerError) to TrackerFailure.BadAnswer(500),
    Reply.Http(HttpStatusCode.BadGateway) to TrackerFailure.BadAnswer(502),
    Reply.NetworkDown() to TrackerFailure.Transient,
    Reply.Http(HttpStatusCode.BadRequest, fixture("error-400.json")) to
      TrackerFailure.Rejected("Bad Request: keyword is required"),
    Reply.Http(HttpStatusCode.Forbidden) to TrackerFailure.Rejected("Forbidden"),
  )

internal fun fixture(name: String): String =
  checkNotNull(BangumiTracker::class.java.getResourceAsStream("/bangumi/$name")) {
      "missing test fixture $name"
    }
    .use { it.readBytes().toString(Charsets.UTF_8) }
