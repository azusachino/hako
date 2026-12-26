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
 * AniList's answers, queued and recorded, on the same [Reply], [Recorded] and [TOKEN] the Bangumi
 * fake uses: both clients speak HTTP and both are checked for the wire format they send.
 */
internal class FakeAniList(vararg replies: Reply) {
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
    when (val reply = queue.firstOrNull()) {
      is Reply.Http -> {
        queue.removeFirst()
        respond(reply.body, reply.status, reply.headers)
      }
      is Reply.NetworkDown -> {
        queue.removeFirst()
        throw reply.error
      }
      null -> error("unexpected ${request.method.value} ${request.url}")
    }
  }

  val tracker = AniListTracker(engine)
}

/**
 * `docs/spec.md` rule 10, one reply per case, plus the two ways AniList says a token is no longer
 * good: an HTTP 401, and the `400` "Invalid token" error it sends for a token it will not accept
 * (measured against the live endpoint, 2026-12-11).
 */
internal val anilistFailures: List<Pair<Reply, TrackerFailure>> =
  listOf(
    Reply.Http(HttpStatusCode.Unauthorized) to TrackerFailure.Unauthorized,
    Reply.Http(HttpStatusCode.Unauthorized, fixtureAniList("error-unauthorized.json")) to
      TrackerFailure.Unauthorized,
    Reply.Http(HttpStatusCode.BadRequest, fixtureAniList("error-invalid-token.json")) to
      TrackerFailure.Unauthorized,
    Reply.Http(HttpStatusCode.TooManyRequests, headers = headersOf(HttpHeaders.RetryAfter, "30")) to
      TrackerFailure.RateLimited(30.seconds),
    Reply.Http(HttpStatusCode.TooManyRequests) to TrackerFailure.RateLimited(60.seconds),
    Reply.Http(HttpStatusCode.InternalServerError) to TrackerFailure.BadAnswer(500),
    Reply.Http(HttpStatusCode.BadGateway) to TrackerFailure.BadAnswer(502),
    Reply.NetworkDown() to TrackerFailure.Transient,
    Reply.Http(HttpStatusCode.BadRequest, fixtureAniList("error-validation.json")) to
      TrackerFailure.Rejected("Validation failed"),
    // The errors page warns that a 200 can still carry GraphQL errors.
    Reply.Http(HttpStatusCode.OK, fixtureAniList("error-validation.json")) to
      TrackerFailure.Rejected("Validation failed"),
    Reply.Http(HttpStatusCode.Forbidden) to TrackerFailure.Rejected("Forbidden"),
  )

internal fun fixtureAniList(name: String): String =
  checkNotNull(AniListTracker::class.java.getResourceAsStream("/anilist/$name")) {
      "missing test fixture $name"
    }
    .use { it.readBytes().toString(Charsets.UTF_8) }
