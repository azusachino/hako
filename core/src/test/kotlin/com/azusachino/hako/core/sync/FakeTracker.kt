package com.azusachino.hako.core.sync

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.model.Viewer

/** A tracker that answers from memory and records every call, so tests can check the order. */
class FakeTracker(
  override val id: TrackerId,
  var entries: Map<String, RemoteEntry> = emptyMap(),
) : Tracker {
  data class Write(
    val remoteId: String,
    val kind: Kind,
    val status: Status?,
    val progress: Int?,
  )

  val calls = mutableListOf<String>()
  val writes = mutableListOf<Write>()
  val readFailures = ArrayDeque<TrackerFailure>()
  val writeResults = ArrayDeque<TrackerResult<Unit>>()
  val collectionFailures = mutableMapOf<Kind, TrackerFailure>()
  var collectionByKind: Map<Kind, List<RemoteEntry>>? = null

  fun callsTo(remoteId: String): List<String> = calls.filter { it.endsWith(remoteId) }

  override suspend fun viewer(token: String): TrackerResult<Viewer> =
    TrackerResult.Ok(Viewer("fake"))

  override suspend fun search(
    token: String,
    kind: Kind,
    query: String,
  ): TrackerResult<List<Candidate>> = TrackerResult.Ok(emptyList())

  override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> {
    calls += "read $remoteId"
    readFailures.removeFirstOrNull()?.let {
      return TrackerResult.Failed(it)
    }
    return TrackerResult.Ok(entries[remoteId])
  }

  override suspend fun write(
    token: String,
    remoteId: String,
    kind: Kind,
    status: Status?,
    progress: Int?,
  ): TrackerResult<Unit> {
    calls += "write $remoteId"
    writes += Write(remoteId, kind, status, progress)
    return writeResults.removeFirstOrNull() ?: TrackerResult.Ok(Unit)
  }

  override suspend fun collection(
    token: String,
    kind: Kind,
  ): TrackerResult<List<RemoteEntry>> {
    calls += "collection $kind"
    collectionFailures[kind]?.let {
      return TrackerResult.Failed(it)
    }
    val list = collectionByKind?.get(kind) ?: entries.values.toList()
    return TrackerResult.Ok(list)
  }
}
