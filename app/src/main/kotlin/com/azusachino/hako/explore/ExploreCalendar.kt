package com.azusachino.hako.explore

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.search.SearchScreen
import com.azusachino.hako.search.row
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Shared Bangumi weekly calendar read for Explore and Home (AC-85): reads `/p1/calendar` once per
 * session into [ExploreSessionCache] and coalesces concurrent callers onto the same in-flight
 * request. Only [force] = true (Explore's Retry or automatic rate-limit retry) bypasses the cached
 * snapshot to ask the network again.
 */
@SingleIn(AppScope::class)
@Inject
class ExploreCalendar(
  private val trending: TrendingSource,
  private val session: ExploreSessionCache,
) {
  private val lock = Any()
  private var inFlight: CompletableDeferred<TrackerResult<Map<Int, List<SearchScreen.Row>>>>? = null

  /**
   * Returns the cached week's calendar if already loaded in this session, without asking the
   * network.
   */
  fun cached(): Map<Int, List<SearchScreen.Row>>? = session.calendar()?.days

  /**
   * Returns the week's calendar keyed by Bangumi day (`1` = Monday .. `7` = Sunday), reading from
   * [ExploreSessionCache] unless [force] is true. Two concurrent non-forced callers share one
   * network request; if the owning caller is cancelled while another awaits the same request, the
   * awaiting caller retries cleanly.
   */
  suspend fun read(force: Boolean = false): TrackerResult<Map<Int, List<SearchScreen.Row>>> {
    while (true) {
      if (!force) {
        session.calendar()?.let {
          return TrackerResult.Ok(it.days)
        }
      }
      var owner = false
      val deferred =
        synchronized(lock) {
          if (!force) {
            session.calendar()?.let {
              return TrackerResult.Ok(it.days)
            }
          }
          val current = inFlight
          if (current != null && !force) {
            current
          } else {
            owner = true
            CompletableDeferred<TrackerResult<Map<Int, List<SearchScreen.Row>>>>().also {
              inFlight = it
            }
          }
        }
      if (!owner) {
        try {
          return deferred.await()
        } catch (e: CancellationException) {
          currentCoroutineContext().ensureActive()
          continue
        }
      }
      return try {
        val result =
          when (val days = trending.calendar()) {
            is TrackerResult.Ok -> {
              val mapped =
                days.value.mapValues { (_, subjects) ->
                  subjects.map { it.row(Kind.ANIME, TrackerId.BANGUMI) }
                }
              session.putCalendar(mapped)
              TrackerResult.Ok(mapped)
            }
            is TrackerResult.Failed -> days
          }
        deferred.complete(result)
        result
      } catch (e: CancellationException) {
        synchronized(lock) { if (inFlight === deferred) inFlight = null }
        deferred.cancel(e)
        throw e
      } catch (t: Throwable) {
        synchronized(lock) { if (inFlight === deferred) inFlight = null }
        deferred.completeExceptionally(t)
        throw t
      } finally {
        synchronized(lock) { if (inFlight === deferred) inFlight = null }
      }
    }
  }
}
