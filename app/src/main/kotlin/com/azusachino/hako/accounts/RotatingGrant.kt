package com.azusachino.hako.accounts

import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.TokenGrant
import com.azusachino.hako.data.TokenStore
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What a tracker's token endpoint answers, in the terms [RotatingGrant] stores. */
data class IssuedTokens(val accessToken: String, val refreshToken: String, val expiresIn: Long)

/**
 * The half of an OAuth session every renewing tracker shares (AC-39, AC-83,
 * `docs/decisions/0006-hardcover-oauth.md`): [tracker]'s stored pair and its serialized refresh.
 *
 * Invariants:
 * 1. One refresh at a time across every caller (UI, pull, drain) behind [refreshGate].
 * 2. The new refresh token reaches disk (`store.saveGrant`) before the new access token is saved
 *    and used for any API request.
 * 3. Receiving and storing the refresh response runs under [NonCancellable], so cancelling a worker
 *    mid-refresh never drops a rotated token the tracker already issued.
 * 4. A transient failure (offline, 5xx, 429) changes nothing, keeps using the current access token
 *    while it lasts, and retries later; a rejected refresh deletes the grant and surfaces
 *    [TrackerFailure.Unauthorized] so rule 10 signs the tracker out while keeping owed writes.
 * 5. A sign-in or sign-out during a refresh wins: the refresh's answer is dropped.
 *
 * [refreshCall] is the tracker's own request for a new pair; [onDropped] receives the rotated
 * refresh token of an answer that was not stored.
 */
class RotatingGrant(
  private val tracker: TrackerId,
  private val store: TokenStore,
  private val clock: () -> Instant,
  private val configured: Boolean,
  private val refreshCall: suspend (refreshToken: String) -> TrackerResult<IssuedTokens>,
  private val onDropped: suspend (refreshToken: String) -> Unit = {},
) {
  private val refreshGate: Mutex = Mutex()

  /**
   * Short-lived lock around [tracker]'s files in [TokenStore], never held across network I/O.
   * [generation] increments on every sign-in or sign-out so an in-flight refresh that finishes
   * afterwards drops its stale answer instead of restoring a signed-out or replaced account.
   */
  private val storeLock = Any()

  private var generation: Long = 0L

  /**
   * Atomically replaces the stored access token and grant (or clears any older grant when [tokens]
   * is `null`, as for a pasted token) and invalidates any refresh already in flight.
   */
  fun replace(accessToken: String, tokens: IssuedTokens? = null) {
    synchronized(storeLock) {
      generation += 1
      if (tokens != null && tokens.refreshToken.isNotBlank()) {
        store.saveGrant(tracker, grant(tokens, previous = null))
      } else {
        store.deleteGrant(tracker)
      }
      store.save(tracker, accessToken)
    }
  }

  /**
   * Atomically deletes the local access token and grant, invalidating any refresh already in
   * flight, and returns the deleted grant's refresh token (if any) for best-effort revocation.
   */
  fun clearLocal(): String? =
    synchronized(storeLock) {
      generation += 1
      val refreshToken = store.grant(tracker)?.refreshToken
      store.delete(tracker)
      refreshToken
    }

  /**
   * One API call with the token the app should use for it. [requested] is the token the caller read
   * from [TokenStore]; any other token is used as it is. The stored one is renewed when it is
   * within [REFRESH_MARGIN] of expiring and once more when the call comes back Unauthorized.
   */
  suspend fun <T> withToken(
    requested: String,
    call: suspend (String) -> TrackerResult<T>,
  ): TrackerResult<T> {
    val token = tokenFor(requested) ?: return TrackerResult.Failed(TrackerFailure.Unauthorized)
    val first = call(token)
    val unauthorized = (first as? TrackerResult.Failed)?.failure == TrackerFailure.Unauthorized
    if (!unauthorized) return first
    return when (val renewed = renew(token)) {
      is RenewOutcome.Token -> call(renewed.accessToken)
      is RenewOutcome.Failure -> TrackerResult.Failed(renewed.failure)
      RenewOutcome.None -> first
    }
  }

  private suspend fun tokenFor(requested: String): String? {
    val stored = store.token(tracker) ?: return requested
    if (requested != stored) return requested
    val grant = store.grant(tracker) ?: return stored
    if (clock().isBefore(grant.expiresAt.minus(REFRESH_MARGIN))) return stored
    return refreshGate.withLock {
      // Another call may have refreshed while this one waited, so both are read again.
      val current = store.grant(tracker)
      val settled = store.token(tracker) ?: return@withLock null
      if (current == null || current != grant) return@withLock settled
      if (clock().isBefore(current.expiresAt.minus(REFRESH_MARGIN))) return@withLock settled
      when (val renewal = refresh(current)) {
        is TrackerResult.Ok -> renewal.value
        is TrackerResult.Failed ->
          if (renewal.failure.rejectsGrant()) null else store.token(tracker)
      }
    }
  }

  /** The one retry after a 401, on the stored token that 401 was about. */
  private suspend fun renew(used: String): RenewOutcome = refreshGate.withLock {
    val stored = store.token(tracker) ?: return@withLock RenewOutcome.None
    if (stored != used) return@withLock RenewOutcome.Token(stored)
    val grant = store.grant(tracker) ?: return@withLock RenewOutcome.None
    when (val renewal = refresh(grant)) {
      is TrackerResult.Ok -> RenewOutcome.Token(renewal.value)
      is TrackerResult.Failed ->
        if (renewal.failure.rejectsGrant() || store.token(tracker) == null) {
          RenewOutcome.None
        } else {
          RenewOutcome.Failure(renewal.failure)
        }
    }
  }

  private suspend fun refresh(grant: TokenGrant): TrackerResult<String> {
    // Without the client there is nothing to renew with; the token itself is left alone.
    if (!configured) return TrackerResult.Failed(TrackerFailure.Transient)
    val startedGeneration =
      synchronized(storeLock) {
        if (store.grant(tracker) != grant) return storedToken()
        generation
      }
    // NonCancellable: once a rotating refresh request is sent, receiving the answer and persisting
    // the new refresh token (or dropping it if sign-out / a newer sign-in won the race) must finish
    // even if the caller (e.g. a WorkManager worker) cancels.
    return withContext(NonCancellable) {
      val answer = refreshCall(grant.refreshToken)
      var stale = false
      var replacement: TrackerResult<String>? = null
      synchronized(storeLock) {
        if (generation != startedGeneration || store.grant(tracker) != grant) {
          stale = true
          replacement = storedToken()
        } else if (answer is TrackerResult.Ok) {
          // Persist the rotated refresh token BEFORE saving/using the new access token.
          store.saveGrant(tracker, grant(answer.value, previous = grant))
          store.save(tracker, answer.value.accessToken)
        } else if (answer is TrackerResult.Failed && answer.failure.rejectsGrant()) {
          // The access token stays, so the sync driver's own 401 still marks the account.
          store.deleteGrant(tracker)
        }
      }
      if (stale && answer is TrackerResult.Ok) onDropped(answer.value.refreshToken)
      replacement
        ?: when (answer) {
          is TrackerResult.Ok -> TrackerResult.Ok(answer.value.accessToken)
          is TrackerResult.Failed -> answer
        }
    }
  }

  /** What a caller whose refresh lost the race goes on with. */
  private fun storedToken(): TrackerResult<String> =
    store.token(tracker)?.let { TrackerResult.Ok(it) }
      ?: TrackerResult.Failed(TrackerFailure.Unauthorized)

  /**
   * The grant a token answer implies. An answer without a refresh token keeps the one it replaced,
   * and one that says nothing about the lifetime keeps the expiry it replaced, because a zero would
   * otherwise renew on every call.
   */
  private fun grant(tokens: IssuedTokens, previous: TokenGrant?): TokenGrant =
    TokenGrant(
      refreshToken = tokens.refreshToken.ifBlank { previous?.refreshToken.orEmpty() },
      expiresAt =
        if (tokens.expiresIn > 0L) clock().plusSeconds(tokens.expiresIn)
        else previous?.expiresAt ?: clock(),
    )

  private fun TrackerFailure.rejectsGrant(): Boolean =
    this == TrackerFailure.Unauthorized || this is TrackerFailure.Rejected

  private sealed interface RenewOutcome {
    data class Token(val accessToken: String) : RenewOutcome

    data class Failure(val failure: TrackerFailure) : RenewOutcome

    data object None : RenewOutcome
  }

  companion object {
    /** A token this close to expiring is renewed before the call that reads it. */
    val REFRESH_MARGIN: Duration = Duration.ofDays(1)
  }
}
