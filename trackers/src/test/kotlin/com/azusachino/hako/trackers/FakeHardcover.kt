package com.azusachino.hako.trackers

import com.azusachino.hako.core.model.TrackerFailure
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlin.time.Duration.Companion.seconds

/**
 * Hardcover's answers, queued and recorded, on the same [Reply], [Recorded] and [TOKEN] the other
 * two fakes use: all three clients speak HTTP, so all three are checked for the wire format they
 * send.
 */
internal class FakeHardcover(vararg replies: Reply) {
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

  val tracker = HardcoverTracker(engine)
}

/**
 * `docs/spec.md` rule 10, one reply per case: signed out (the documented 401 body, and a GraphQL
 * answer carrying `invalid-jwt`), rate limited with and without `Retry-After`, retryable, and
 * rejected (its documented plain `error` body, a 403 for a missing scope, and a GraphQL error on a
 * `200`, which the getting-started page warns can still happen).
 */
internal val hardcoverFailures: List<Pair<Reply, TrackerFailure>> =
  listOf(
    Reply.Http(HttpStatusCode.Unauthorized) to TrackerFailure.Unauthorized,
    Reply.Http(HttpStatusCode.Unauthorized, fixtureHardcover("error-invalid-token.json")) to
      TrackerFailure.Unauthorized,
    Reply.Http(HttpStatusCode.OK, fixtureHardcover("error-jwt.json")) to
      TrackerFailure.Unauthorized,
    Reply.Http(HttpStatusCode.TooManyRequests, headers = headersOf(HttpHeaders.RetryAfter, "30")) to
      TrackerFailure.RateLimited(30.seconds),
    Reply.Http(HttpStatusCode.TooManyRequests) to TrackerFailure.RateLimited(60.seconds),
    Reply.Http(HttpStatusCode.InternalServerError) to TrackerFailure.BadAnswer(500),
    Reply.Http(HttpStatusCode.ServiceUnavailable) to TrackerFailure.BadAnswer(503),
    Reply.NetworkDown() to TrackerFailure.Transient,
    Reply.Http(HttpStatusCode.BadRequest, fixtureHardcover("error-malformed.json")) to
      TrackerFailure.Rejected("Malformed request body"),
    Reply.Http(HttpStatusCode.Forbidden, fixtureHardcover("error-scope.json")) to
      TrackerFailure.Rejected("insufficient_scope: This token needs the write:library scope"),
    Reply.Http(HttpStatusCode.OK, fixtureHardcover("error-validation.json")) to
      TrackerFailure.Rejected("field 'nope' not found in type: 'query_root'"),
  )

internal fun fixtureHardcover(name: String): String =
  checkNotNull(HardcoverTracker::class.java.getResourceAsStream("/hardcover/$name")) {
      "missing test fixture $name"
    }
    .use { it.readBytes().toString(Charsets.UTF_8) }
