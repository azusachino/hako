package com.azusachino.hako.item

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Relation
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.model.Viewer

/**
 * AC-32's fake: answers [answer] for every `related` call and records the token and remote id it
 * was asked with, so a test can read back both what the section shows and whether a tracker was
 * asked at all. Every other operation is one the section never performs and answers emptily.
 */
class FakeRelatedTracker(
  override val id: TrackerId,
  /** The relations every call answers; a test can replace it to make a retry answer differently. */
  var answer: () -> TrackerResult<List<Relation>> = { TrackerResult.Ok(emptyList()) },
) : Tracker {
  /** `token to remoteId`, in call order — the token is the one the app stores for this tracker. */
  val relatedCalls = mutableListOf<Pair<String, String>>()

  override suspend fun related(token: String, remoteId: String): TrackerResult<List<Relation>> {
    relatedCalls += token to remoteId
    return answer()
  }

  override suspend fun viewer(token: String): TrackerResult<Viewer> =
    TrackerResult.Ok(Viewer("fake"))

  override suspend fun search(
    token: String,
    kind: Kind,
    query: String,
  ): TrackerResult<List<Candidate>> = TrackerResult.Ok(emptyList())

  override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> =
    TrackerResult.Ok(null)

  override suspend fun write(
    token: String,
    remoteId: String,
    kind: Kind,
    status: Status?,
    progress: Int?,
  ): TrackerResult<Unit> = TrackerResult.Ok(Unit)

  override suspend fun collection(
    token: String,
    kind: Kind,
  ): TrackerResult<List<RemoteEntry>> = TrackerResult.Ok(emptyList())
}

/** AC-32: a failure that a retry may answer differently from, as rule 10's transient one is. */
val RELATED_FAILURE: TrackerFailure = TrackerFailure.Transient
