package com.azusachino.hako.trackers

import com.azusachino.hako.core.model.TrackerFailure
import io.ktor.http.HttpStatusCode
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * `docs/spec.md` rule 10's HTTP cases, shared by the tracker clients so one code path decides what
 * a status means. The body is parsed only when the answer is a rejection, and only the tracker that
 * sent the request knows how to read its own error shape.
 */
internal object HttpFailures {
  /** A 429 without a usable `Retry-After` waits this long; AniList times out for a minute. */
  val DEFAULT_RETRY_AFTER: Duration = 60.seconds

  /**
   * Rule 10's cases, in the spec's order: signed out, rate limited, retryable, rejected. A tracker
   * whose 4xx can also mean *signed out* — AniList answers an invalid token that way — passes
   * [signedOut] after reading its own body.
   */
  fun of(
    status: HttpStatusCode,
    retryAfter: String?,
    signedOut: Boolean = false,
    reason: () -> String,
  ): TrackerFailure =
    when {
      status == HttpStatusCode.Unauthorized -> TrackerFailure.Unauthorized
      signedOut -> TrackerFailure.Unauthorized
      status == HttpStatusCode.TooManyRequests -> TrackerFailure.RateLimited(retryAfter(retryAfter))
      status.value >= 500 -> TrackerFailure.BadAnswer(status.value)
      else -> TrackerFailure.Rejected(reason())
    }

  /** `Retry-After` is in seconds; a date-form header or none at all takes the default. */
  fun retryAfter(header: String?): Duration =
    header?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.let { it.seconds } ?: DEFAULT_RETRY_AFTER
}
