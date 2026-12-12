package com.azusachino.hako.settings

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.model.Viewer
import com.azusachino.hako.data.NOW
import com.azusachino.hako.importer.ImportSource
import com.azusachino.hako.trackers.Collected
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * AC-50 and AC-51: the fakes the Trackers screen's offer is tested with. A tracker's collection is
 * answered per kind, because the AniList sign-in's N counts its anime and its manga lists together,
 * and Bangumi's comes from the import's own read ([FakeCollectionSource]).
 */
internal class RecordingSettingsStore(initial: Settings = Settings()) : SettingsStore {
  private val state = MutableStateFlow(initial)

  override val settings: Flow<Settings> = state

  override suspend fun update(transform: (Settings) -> Settings) {
    state.value = transform(state.value)
  }

  /** What the store holds now, which is the answer a later sign-in reads. */
  val stored: Settings
    get() = state.value
}

/**
 * A tracker whose collection is the given entries per kind, and whose `viewer` names an account, so
 * a signed-in row exists without a network. The write and search paths answer nothing: the offer
 * reads only the collection, and [failure] is the read that did not arrive.
 */
internal class CountingTracker(
  override val id: TrackerId,
  private val collections: Map<Kind, List<RemoteEntry>>,
  private val name: String = "test-owner",
  private val failure: TrackerFailure? = null,
) : Tracker {
  override suspend fun viewer(token: String): TrackerResult<Viewer> = TrackerResult.Ok(Viewer(name))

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
  ): TrackerResult<List<RemoteEntry>> =
    failure?.let { TrackerResult.Failed(it) } ?: TrackerResult.Ok(collections[kind].orEmpty())
}

/** AC-19: Bangumi's collection read, answered from memory, with no platform to ask. */
internal class FakeCollectionSource(private val collected: List<Collected> = emptyList()) :
  ImportSource {
  var reads: Int = 0
    private set

  override suspend fun collected(token: String): TrackerResult<List<Collected>> {
    reads++
    return TrackerResult.Ok(collected)
  }

  override suspend fun platform(token: String, remoteId: String): TrackerResult<String> =
    TrackerResult.Ok("漫画")
}

/** [count] entries of one kind, numbered so no two share an id. */
internal fun entries(count: Int, prefix: String = "a"): List<RemoteEntry> =
  (1..count).map { index ->
    RemoteEntry("$prefix$index", Status.CURRENT, 0, NOW)
  }

/** [count] Bangumi entries, which is what the import's own read would bring in. */
internal fun collected(count: Int): List<Collected> =
  (1..count).map { index ->
    Collected(
      entry = RemoteEntry("$index", Status.CURRENT, 0, NOW),
      name = "Entry $index",
      nameCn = "条目 $index",
      subjectType = 2,
    )
  }
