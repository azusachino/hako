package com.azusachino.hako.data

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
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
import com.azusachino.hako.core.sync.SyncDriver
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.sync.PullNow
import com.azusachino.hako.sync.SyncScheduler
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** The test clock's zero; no test reads the real clock. */
val NOW: Instant = Instant.parse("2026-12-12T00:00:00Z")

/**
 * A tracker that answers from memory and records its calls. The app module cannot see `:core`'s
 * test fake, so the slice keeps its own small one.
 */
class FakeTracker(
  override val id: TrackerId,
  var entry: RemoteEntry? = null,
  var writeResult: TrackerResult<Unit> = TrackerResult.Ok(Unit),
  var viewerResult: TrackerResult<Viewer> = TrackerResult.Ok(Viewer("fake")),
  var searchResults: Map<String, List<Candidate>> = emptyMap(),
  /** Failures queued for the next searches, so a test can make one call rate-limited. */
  val searchFailures: ArrayDeque<TrackerFailure> = ArrayDeque(),
  /** The whole collection a pull reads (AC-22); empty means just [entry]. */
  var collectionEntries: List<RemoteEntry> = emptyList(),
  var collectionByKind: Map<Kind, List<RemoteEntry>>? = null,
  val collectionFailures: MutableMap<Kind, TrackerFailure> = mutableMapOf(),
  val readFailures: ArrayDeque<TrackerFailure> = ArrayDeque(),
  var factsResults: Map<String, CandidateFacts> = emptyMap(),
) : Tracker {
  val calls = mutableListOf<String>()
  val collectionKinds = mutableListOf<Kind>()
  val writes = mutableListOf<Triple<TrackerId, Status?, Int?>>()
  val searches = mutableListOf<Pair<TrackerId, String>>()
  val factsRead = mutableListOf<Pair<TrackerId, String>>()

  /** While set, `viewer` answers only once this completes: a tracker that is slow to reply. */
  var viewerGate: CompletableDeferred<Unit>? = null

  override suspend fun viewer(token: String): TrackerResult<Viewer> {
    calls += "viewer"
    viewerGate?.await()
    return viewerResult
  }

  override suspend fun search(
    token: String,
    kind: Kind,
    query: String,
  ): TrackerResult<List<Candidate>> {
    searches += id to query
    searchFailures.removeFirstOrNull()?.let { failure ->
      return TrackerResult.Failed(failure)
    }
    return TrackerResult.Ok(searchResults[query].orEmpty())
  }

  override suspend fun facts(token: String, remoteId: String): TrackerResult<CandidateFacts> {
    factsRead += id to remoteId
    return TrackerResult.Ok(factsResults[remoteId] ?: CandidateFacts())
  }

  override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> {
    calls += "read"
    readFailures.removeFirstOrNull()?.let {
      return TrackerResult.Failed(it)
    }
    return TrackerResult.Ok(entry)
  }

  override suspend fun write(
    token: String,
    remoteId: String,
    kind: Kind,
    status: Status?,
    progress: Int?,
  ): TrackerResult<Unit> {
    calls += "write"
    writes += Triple(id, status, progress)
    return writeResult
  }

  /** The whole collection a pull reads (AC-22); [entry] alone is the one-entry default. */
  override suspend fun collection(
    token: String,
    kind: Kind,
  ): TrackerResult<List<RemoteEntry>> {
    calls += "collection"
    collectionKinds += kind
    collectionFailures[kind]?.let {
      return TrackerResult.Failed(it)
    }
    val entries =
      collectionByKind?.get(kind)
        ?: if (collectionEntries.isEmpty()) listOfNotNull(entry) else collectionEntries
    return TrackerResult.Ok(entries)
  }
}

/** Records what would have been enqueued, so a worker test can read the delay back. */
class FakeScheduler : SyncScheduler {
  val drains = mutableListOf<Duration>()
  var pullsNow = 0
  var periodicRegistrations = 0

  override fun enqueueDrain() {
    drains += Duration.ZERO
  }

  override fun enqueueDrain(delay: Duration) {
    drains += delay
  }

  override val pullNow = MutableStateFlow(PullNow.IDLE)

  override fun enqueuePullNow() {
    pullsNow++
  }

  override fun ensurePeriodicPull() {
    periodicRegistrations++
  }
}

/** A real Room database in the Robolectric app's files directory, with the framework driver. */
fun newDatabase(context: Context): HakoDatabase =
  Room.databaseBuilder<HakoDatabase>(context, "test-${UUID.randomUUID()}.db")
    .setDriver(AndroidSQLiteDriver())
    .build()

fun newTokenStore(context: Context): TokenStore =
  TokenStore(File(context.filesDir, TokenStore.DIR_NAME))

fun newRepository(
  database: HakoDatabase,
  scheduler: SyncScheduler,
  // Any Tracker, so a test can wire a wrapper around a fake (MidPullChangeTest's gated read).
  trackers: Map<TrackerId, Tracker> = emptyMap(),
  tokens: TokenStore = TokenStore(File("/nonexistent-hako-tokens")),
  now: Instant = NOW,
  store: SettingsStore = FakeSettingsStore(),
): HakoRepository =
  HakoRepository(
    database = database,
    driver = SyncDriver(trackers),
    tokenStore = tokens,
    scheduler = scheduler,
    plugins = TrackerPluginRegistry(store),
    trackers = trackers,
    clock = { now },
  )

/** An in-memory [SettingsStore], so a test can pause a plugin mid-test (AC-72). */
class FakeSettingsStore(initial: Settings = Settings()) : SettingsStore {
  val state = MutableStateFlow(initial)

  override val settings: Flow<Settings> = state

  override suspend fun update(transform: (Settings) -> Settings) {
    state.value = transform(state.value)
  }
}

/** A failure that the driver retries, used by rule 10's tests. */
val TRANSIENT: TrackerFailure = TrackerFailure.Transient
