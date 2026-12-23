package com.azusachino.hako.debug

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.CandidateFacts
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.model.Viewer
import java.time.Instant

/** One call the journey made on a fake, so a test can assert what a tracker received. */
data class FakeWrite(
  val tracker: TrackerId,
  val remoteId: String,
  val status: Status?,
  val progress: Int?,
)

/**
 * AC-24's fake trackers: Bangumi, AniList and Hardcover in memory, driven through the real
 * [Tracker] interface the app's sync layer uses. Debug-only — this file lives in `app/src/debug/`,
 * which no release variant compiles, so a release APK holds none of it.
 *
 * [offline] makes every call fail as a network error (rule 10's transient case), which is how the
 * journey stands in for airplane mode; [editRemote] changes an entry the way the owner would on the
 * tracker's website, which is what a pull has to notice.
 */
class FakeTrackers {
  private val lock = Any()

  /** The whole fake network, switched at once: `true` means every call fails transiently. */
  @Volatile var offline: Boolean = false

  private val entries = mutableMapOf<Pair<TrackerId, String>, RemoteEntry>()
  private val kinds = mutableMapOf<Pair<TrackerId, String>, Kind>()
  private val searches = mutableMapOf<Pair<TrackerId, String>, List<Candidate>>()

  /** Every write a tracker was asked for, in the order it arrived. */
  val writes: MutableList<FakeWrite> = mutableListOf()

  private var searchAsks: Int = 0

  /** Total `search` calls made to any fake tracker so far. */
  val searchCount: Int
    get() = synchronized(lock) { searchAsks }

  /** AC-1: the account name each tracker's `viewer` answers. */
  val viewerNames: Map<TrackerId, String> =
    mapOf(
      TrackerId.BANGUMI to "bangumi-owner",
      TrackerId.ANILIST to "anilist-owner",
      TrackerId.HARDCOVER to "hardcover-owner",
    )

  /** The tracker map the graph is built with, one fake per tracker. */
  val map: Map<TrackerId, Tracker> =
    TrackerId.entries.associateWith { tracker -> FakeTracker(tracker, this) }

  fun seed(tracker: TrackerId, remoteId: String, kind: Kind, entry: RemoteEntry) {
    synchronized(lock) {
      entries[tracker to remoteId] = entry
      kinds[tracker to remoteId] = kind
    }
  }

  fun answerSearch(tracker: TrackerId, query: String, candidates: List<Candidate>) {
    synchronized(lock) { searches[tracker to query] = candidates }
  }

  /** What the owner would do on the tracker's own website: change the entry there, not in hako. */
  fun editRemote(
    tracker: TrackerId,
    remoteId: String,
    status: Status? = null,
    progress: Int? = null,
    at: Instant = Instant.now(),
  ) {
    synchronized(lock) {
      val key = tracker to remoteId
      val current =
        entries[key]
          ?: RemoteEntry(remoteId, status ?: Status.CURRENT, progress, at, title = remoteId)
      entries[key] =
        current.copy(
          status = status ?: current.status,
          progress = progress ?: current.progress,
          updatedAt = at,
        )
    }
  }

  fun writesTo(tracker: TrackerId, remoteId: String): List<FakeWrite> =
    synchronized(lock) { writes.filter { it.tracker == tracker && it.remoteId == remoteId } }

  internal fun readEntry(tracker: TrackerId, remoteId: String): RemoteEntry? =
    synchronized(lock) { entries[tracker to remoteId] }

  internal fun entriesOf(tracker: TrackerId, kind: Kind): List<RemoteEntry> =
    synchronized(lock) {
      entries.entries
        .filter { (key, _) -> key.first == tracker && kinds[key] == kind }
        .map { it.value }
    }

  internal fun candidatesFor(tracker: TrackerId, query: String): List<Candidate> =
    synchronized(lock) { searches[tracker to query].orEmpty() }

  internal fun recordSearch() {
    synchronized(lock) { searchAsks += 1 }
  }

  internal fun record(write: FakeWrite, kind: Kind, status: Status?, progress: Int?) {
    synchronized(lock) {
      writes += write
      val key = write.tracker to write.remoteId
      val current =
        entries[key]
          ?: RemoteEntry(write.remoteId, status ?: Status.CURRENT, progress, Instant.now())
      entries[key] =
        current.copy(
          status = status ?: current.status,
          progress = progress ?: current.progress,
          updatedAt = Instant.now(),
        )
      kinds[key] = kind
    }
  }

  internal fun name(tracker: TrackerId): String = viewerNames.getValue(tracker)
}

/** One tracker's face over the shared [FakeTrackers] network. */
private class FakeTracker(
  override val id: TrackerId,
  private val network: FakeTrackers,
) : Tracker {
  private fun <T> call(block: () -> T): TrackerResult<T> =
    if (network.offline) TrackerResult.Failed(TrackerFailure.Transient)
    else TrackerResult.Ok(block())

  override suspend fun viewer(token: String): TrackerResult<Viewer> =
    if (network.offline) {
      TrackerResult.Failed(TrackerFailure.Transient)
    } else if (token.isBlank()) {
      TrackerResult.Failed(TrackerFailure.Unauthorized)
    } else {
      TrackerResult.Ok(Viewer(network.name(id)))
    }

  override suspend fun search(
    token: String,
    kind: Kind,
    query: String,
  ): TrackerResult<List<Candidate>> {
    network.recordSearch()
    return call { network.candidatesFor(id, query) }
  }

  override suspend fun facts(token: String, remoteId: String): TrackerResult<CandidateFacts> =
    call {
      CandidateFacts()
    }

  override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> = call {
    network.readEntry(id, remoteId)
  }

  override suspend fun write(
    token: String,
    remoteId: String,
    kind: Kind,
    status: Status?,
    progress: Int?,
  ): TrackerResult<Unit> {
    if (network.offline) return TrackerResult.Failed(TrackerFailure.Transient)
    network.record(FakeWrite(id, remoteId, status, progress), kind, status, progress)
    return TrackerResult.Ok(Unit)
  }

  override suspend fun collection(token: String, kind: Kind): TrackerResult<List<RemoteEntry>> =
    call {
      network.entriesOf(id, kind)
    }
}
