package com.azusachino.hako.tracking

import android.content.Context
import androidx.compose.runtime.Composable
import com.azusachino.hako.add.ItemSetup
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.LinkSync
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.test
import java.io.File
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-64 from the sheet's side: every *enabled* plugin supporting the item's kind is listed (the
 * registry answers, never a hard list), each row carries its link's own numbers and AC-12's sync
 * state inline, and the answers go through the repository and `:core`'s engine — `Retry` clears
 * rule 10's backoff and drains now (AC-37), bind and re-match run the engine's bind path (a remote
 * ahead merges through rules 6–8, an unreadable one owes the initial write), `Unlink` is rule 11,
 * and the anime offset recomputes that link's owed write and drains it. A drain any of them leaves
 * owed schedules rule 10's next attempt (AC-17), like every other repository write's drain.
 */
@RunWith(RobolectricTestRunner::class)
class TrackingSheetPresenterTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var scheduler: FakeScheduler
  private lateinit var tokens: TokenStore
  private lateinit var bangumi: FakeTracker
  private lateinit var aniList: FakeTracker

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    scheduler = FakeScheduler()
    tokens = TokenStore(File(context.filesDir, "tokens-${UUID.randomUUID()}"))
    tokens.save(TrackerId.BANGUMI, "bangumi-token")
    tokens.save(TrackerId.ANILIST, "anilist-token")
    bangumi = FakeTracker(TrackerId.BANGUMI)
    aniList = FakeTracker(TrackerId.ANILIST)
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun trackers() = mapOf(TrackerId.BANGUMI to bangumi, TrackerId.ANILIST to aniList)

  /** The registry over the default settings, so every plugin starts enabled. */
  private fun registry(store: SettingsStore = FakeStore()) = TrackerPluginRegistry(store)

  private fun repository(): HakoRepository = newRepository(database, scheduler, trackers(), tokens)

  private fun presenter(
    repository: HakoRepository,
    store: SettingsStore = FakeStore(),
  ): Presenter<TrackingSheet.State> {
    val trackers = trackers()
    val sheet =
      TrackingSheetPresenter(
        repository,
        registry(store),
        ItemSetup(trackers, tokens, repository),
        trackers,
        tokens,
      )
    return object : Presenter<TrackingSheet.State> {
      @Composable override fun present(): TrackingSheet.State = sheet.present(ITEM_ID)
    }
  }

  /**
   * One stored anime item at 5 of 12, `current`, linked to Bangumi — born confirmed at its own
   * target, so the actions under test are the only owed writes a test sees.
   */
  private suspend fun addItem(
    repository: HakoRepository,
    links: List<Link> =
      listOf(
        Link(
          TrackerId.BANGUMI,
          REMOTE_ID,
          confirmed = RemoteEntry(REMOTE_ID, Status.CURRENT, 5, NOW, total = 12),
        ),
      ),
  ) {
    repository.addItem(
      itemId = ITEM_ID,
      title = TITLE,
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = links,
      now = NOW,
    )
    val stored = repository.state().item(ITEM_ID)!!
    // The confirmed entries are what the actions under test meet, so the add's own initial write
    // is cleared here: a test starts from a synced item, its actions' writes the only ones.
    repository.save(
      repository
        .state()
        .withItem(
          stored.copy(
            progress = 5,
            links = stored.links.map { it.copy(owed = null) },
          ),
        ),
    )
  }

  /** AC-64 and AC-72: only the enabled plugins supporting the item's kind, in registry order. */
  @Test
  fun onlyEnabledPluginsSupportingTheKindAreListed() = runTest {
    val store = FakeStore(Settings(enabledPlugins = setOf(TrackerId.BANGUMI)))
    val repository = repository()
    addItem(repository)

    presenter(repository, store).test {
      val state = awaitState { it.rows.isNotEmpty() }

      assertEquals(listOf(TrackerId.BANGUMI), state.rows.map { it.tracker })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-64: an unbound enabled plugin still has a row, offering `+ Add tracking`. */
  @Test
  fun anUnboundEnabledPluginHasARowOfItsOwn() = runTest {
    val repository = repository()
    addItem(repository, links = emptyList())

    presenter(repository).test {
      val state = awaitState { it.rows.size == 2 }

      // Both anime plugins, in registry order, neither bound yet.
      assertEquals(listOf(TrackerId.BANGUMI, TrackerId.ANILIST), state.rows.map { it.tracker })
      assertTrue(state.rows.none { it.bound })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-64: a bound row carries the link's own status, progress, total and anime offset. */
  @Test
  fun aBoundRowCarriesTheLinksOwnNumbers() = runTest {
    val repository = repository()
    addItem(repository)

    presenter(repository).test {
      val state = awaitState { it.rows.firstOrNull { it.bound } != null }
      val row = state.rows.single { it.bound }

      assertEquals(TrackerId.BANGUMI, row.tracker)
      assertTrue(row.bound)
      assertEquals(REMOTE_ID, row.remoteId)
      assertEquals(Status.CURRENT, row.status)
      assertEquals(5, row.progress)
      assertEquals(12, row.total)
      assertEquals(0, row.offset)
      assertEquals(LinkSync.Synced, row.sync)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-64: a failing owed write shows its state inline — the reason and all. */
  @Test
  fun aFailingOwedWriteShowsItsStateInline() = runTest {
    val repository = repository()
    addItem(repository)
    repository.save(
      repository
        .state()
        .withLink(
          ITEM_ID,
          Link(
            TrackerId.BANGUMI,
            REMOTE_ID,
            confirmed = RemoteEntry(REMOTE_ID, Status.CURRENT, 5, NOW),
            owed =
              OwedWrite(
                status = Status.CURRENT,
                progress = 6,
                failure = TrackerFailure.Rejected("episode out of range"),
              ),
          ),
        ),
    )

    presenter(repository).test {
      val state = awaitState { it.rows.isNotEmpty() && it.rows.first().sync is LinkSync.Failed }

      assertEquals("failed: episode out of range", state.rows.first().sync.label)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-37 and AC-64: `Retry` clears rule 10's backoff and the write drains now. */
  @Test
  fun retryClearsBackoffAndDrainsTheWriteNow() = runTest {
    val repository = repository()
    addItem(repository)
    // The drain's read-before-write answers the tracker's own entry, so the write goes out.
    bangumi.entry = RemoteEntry(REMOTE_ID, Status.CURRENT, 5, NOW)
    // A write that failed transiently and is waiting out rule 10's backoff.
    repository.save(
      repository
        .state()
        .withLink(
          ITEM_ID,
          Link(
            TrackerId.BANGUMI,
            REMOTE_ID,
            confirmed = RemoteEntry(REMOTE_ID, Status.CURRENT, 5, NOW),
            owed =
              OwedWrite(
                status = Status.CURRENT,
                progress = 6,
                attempts = 1,
                dueAt = NOW.plusSeconds(30),
                failure = TrackerFailure.Transient,
              ),
          ),
        ),
    )

    presenter(repository).test {
      val failed = awaitState { it.rows.isNotEmpty() && it.rows.first().sync is LinkSync.Failed }

      failed.eventSink(TrackingSheet.Event.Retry)

      val drained = awaitState { it.rows.isNotEmpty() && it.rows.first().sync == LinkSync.Synced }

      // The write went out: the tracker was written and nothing is owed any more. Rule 3 wrote
      // the differing progress only, so the status argument stayed null.
      assertEquals(listOf(Triple(TrackerId.BANGUMI, null, 6)), bangumi.writes)
      assertNull(repository.state().item(ITEM_ID)!!.link(TrackerId.BANGUMI)!!.owed)
      assertEquals(LinkSync.Synced, drained.rows.first().sync)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Rule 10 and AC-17: a Retry whose write fails *transiently* does not end the story — the sheet
   * reschedules the ladder's next attempt at the write's new due time, like every other repository
   * write's drain does. The seeded write waits out its backoff showing `Pending`, so the `Failed`
   * frame only the drain can produce is the settled one.
   */
  @Test
  fun aFailingDrainAfterRetryLeavesADelayedDrainScheduled() = runTest {
    val repository = repository()
    addItem(repository)
    // The drain's read-before-write answers the tracker's own entry, so the write goes out...
    bangumi.entry = RemoteEntry(REMOTE_ID, Status.CURRENT, 5, NOW)
    // ...and fails transiently, as an offline moment would.
    bangumi.writeResult = TrackerResult.Failed(TrackerFailure.Transient)
    // A write waiting out rule 10's backoff — Retry is what runs it before it is due.
    repository.save(
      repository
        .state()
        .withLink(
          ITEM_ID,
          Link(
            TrackerId.BANGUMI,
            REMOTE_ID,
            confirmed = RemoteEntry(REMOTE_ID, Status.CURRENT, 5, NOW),
            owed =
              OwedWrite(
                status = Status.CURRENT,
                progress = 6,
                attempts = 1,
                dueAt = NOW.plusSeconds(30),
              ),
          ),
        ),
    )
    scheduler.drains.clear()

    presenter(repository).test {
      val waiting = awaitState { it.rows.isNotEmpty() && it.rows.first().sync is LinkSync.Pending }

      waiting.eventSink(TrackingSheet.Event.Retry)

      // The frame only the drain can produce: the write went out and failed transiently.
      val settled = awaitState { it.rows.isNotEmpty() && it.rows.first().sync is LinkSync.Failed }

      // The write went out and failed again; the ladder's first step (30 s) is scheduled.
      assertEquals(listOf(Triple(TrackerId.BANGUMI, null, 6)), bangumi.writes)
      assertEquals(listOf(30.seconds), scheduler.drains)
      val owed = repository.state().item(ITEM_ID)!!.link(TrackerId.BANGUMI)!!.owed!!
      assertEquals(TrackerFailure.Transient, owed.failure)
      assertTrue(settled.rows.first().sync is LinkSync.Failed)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-64: binding reads the remote entry first (rule 2) and a remote *ahead* merges through rules
   * 6–8 — the local item adopts the tracker's progress and the other link is fanned out.
   */
  @Test
  fun bindingARemoteAheadMergesThroughRules6To8() = runTest {
    val repository = repository()
    // The item already tracks Bangumi; the bind adds AniList, whose remote is ahead.
    addItem(repository)
    // AniList holds the work at 9, ahead of the local 5; Bangumi answers its own read.
    aniList.entry = RemoteEntry("anilist-9", Status.CURRENT, 9, NOW)
    bangumi.entry = RemoteEntry(REMOTE_ID, Status.CURRENT, 5, NOW)
    aniList.searchResults = mapOf(TITLE to listOf(Candidate("anilist-9", TITLE)))

    presenter(repository).test {
      awaitState { it.rows.isNotEmpty() }
        .eventSink(TrackingSheet.Event.OpenSearch(TrackerId.ANILIST))
      val asking = awaitState { it.picking?.plugin == TrackerId.ANILIST }

      // US-3: the search opens prefilled with the item's own name.
      assertEquals(TITLE, asking.picking?.query)

      asking.eventSink(TrackingSheet.Event.Search(TrackerId.ANILIST, TITLE))
      val answered = awaitState { it.picking?.candidates?.isNotEmpty() == true }

      // AC-36: the best match is pre-selected and leads the list.
      assertEquals(listOf("anilist-9"), answered.picking?.candidates?.map { it.remoteId })
      assertEquals("anilist-9", answered.picking?.selected)

      answered.eventSink(TrackingSheet.Event.Bind(TrackerId.ANILIST, "anilist-9"))

      // The frame the *drain* settles into: `bound` alone arrives from the bind's transaction,
      // before the fan-out drain has written Bangumi — Bangumi's Synced frame is what proves the
      // drain's writes happened, so the reads below see them.
      val merged = awaitState { state ->
        state.rows.firstOrNull { it.tracker == TrackerId.BANGUMI }?.sync == LinkSync.Synced &&
          state.rows.firstOrNull { it.tracker == TrackerId.ANILIST }?.bound == true
      }

      // The link is bound, the local item sits at the remote's 9, and Bangumi was fanned out to.
      val item = repository.state().item(ITEM_ID)!!
      assertEquals("anilist-9", item.link(TrackerId.ANILIST)!!.remoteId)
      assertEquals(9, item.progress)
      assertEquals(
        Triple(TrackerId.BANGUMI, null, 9),
        bangumi.writes.singleOrNull(),
      )
      // The tracker that already held the merged state heard nothing (rule 9).
      assertTrue(aniList.writes.isEmpty())
      assertEquals(9, merged.rows.single { it.tracker == TrackerId.ANILIST }.progress)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-64: binding a remote the tracker does not know queues rule 2's initial write and drains it —
   * the write *creates* the entry the read could not find (rule 2): the link confirms what it wrote
   * and settles synced, not missing. The old expectations here (the write waiting, the link marked
   * missing, nothing written) encoded the pre-fix behavior that spun the drain
   * (MissingEntryDrainLoopTest).
   */
  @Test
  fun bindingARemoteTheTrackerDoesNotKnowOwesTheInitialWriteAndDrains() = runTest {
    val repository = repository()
    addItem(repository, links = emptyList())

    presenter(repository).test {
      val state = awaitState { it.rows.size == 2 }

      state.eventSink(TrackingSheet.Event.Bind(TrackerId.ANILIST, "anilist-9"))

      // The bind lands bound-and-owing, and the drain's create write settles the link synced —
      // the tracker's write created the entry its read could not find. (An unbound row reads
      // synced by default, so the frame is awaited on bound + synced together.)
      val bound = awaitState { state ->
        state.rows
          .firstOrNull { it.tracker == TrackerId.ANILIST }
          ?.let {
            it.bound && it.sync == LinkSync.Synced
          } == true
      }

      val link = repository.state().item(ITEM_ID)!!.link(TrackerId.ANILIST)!!
      assertEquals("anilist-9", link.remoteId)
      // Rule 2's initial write went out with the drain and created the missing entry: the write
      // confirms what it sent, the owed write clears, and the link is not marked missing.
      assertNull(link.owed)
      assertEquals(Status.CURRENT, link.confirmed!!.status)
      assertEquals(5, link.confirmed!!.progress)
      assertFalse(link.missing)
      assertEquals(LinkSync.Synced, bound.rows.first { it.tracker == TrackerId.ANILIST }.sync)
      assertEquals(Triple(TrackerId.ANILIST, Status.CURRENT, 5), aniList.writes.single())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Rule 10 and AC-17: a bind whose fan-out write fails *transiently* leaves the ladder's next
   * attempt scheduled — the merge's owed write stays owed and waits out its new backoff.
   */
  @Test
  fun aFailingDrainAfterBindLeavesADelayedDrainScheduled() = runTest {
    val repository = repository()
    // The item already tracks Bangumi; the bind adds AniList, whose remote is ahead.
    addItem(repository)
    // AniList holds the work at 9, ahead of the local 5; Bangumi answers its own read...
    aniList.entry = RemoteEntry("anilist-9", Status.CURRENT, 9, NOW)
    bangumi.entry = RemoteEntry(REMOTE_ID, Status.CURRENT, 5, NOW)
    // ...but the fan-out write to it fails transiently, as an offline moment would.
    bangumi.writeResult = TrackerResult.Failed(TrackerFailure.Transient)
    aniList.searchResults = mapOf(TITLE to listOf(Candidate("anilist-9", TITLE)))
    scheduler.drains.clear()

    presenter(repository).test {
      awaitState { it.rows.isNotEmpty() }
        .eventSink(TrackingSheet.Event.OpenSearch(TrackerId.ANILIST))
      val asking = awaitState { it.picking?.plugin == TrackerId.ANILIST }

      asking.eventSink(TrackingSheet.Event.Search(TrackerId.ANILIST, TITLE))
      val answered = awaitState { it.picking?.candidates?.isNotEmpty() == true }

      answered.eventSink(TrackingSheet.Event.Bind(TrackerId.ANILIST, "anilist-9"))

      // The merge adopts the 9 and fans it out; the drain runs at once and the write fails.
      val settled = awaitState { state ->
        state.rows.firstOrNull { it.tracker == TrackerId.BANGUMI }?.sync is LinkSync.Failed
      }

      assertEquals(listOf(Triple(TrackerId.BANGUMI, null, 9)), bangumi.writes)
      assertEquals(listOf(30.seconds), scheduler.drains)
      // The write waits, owed, and the tracker that already held the merged state heard nothing.
      val owed = repository.state().item(ITEM_ID)!!.link(TrackerId.BANGUMI)!!.owed!!
      assertEquals(9, owed.progress)
      assertEquals(TrackerFailure.Transient, owed.failure)
      assertTrue(aniList.writes.isEmpty())
      assertTrue(settled.rows.first { it.tracker == TrackerId.ANILIST }.bound)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-64: re-matching binds the same plugin to a different remote id — the link is replaced. */
  @Test
  fun reMatchReplacesTheLinkForThatTracker() = runTest {
    val repository = repository()
    addItem(repository)
    bangumi.searchResults = mapOf(TITLE to listOf(Candidate("bangumi-2", TITLE)))
    bangumi.entry = RemoteEntry("bangumi-2", Status.CURRENT, 5, NOW)

    presenter(repository).test {
      val state = awaitState { it.rows.firstOrNull { it.bound } != null }

      state.eventSink(TrackingSheet.Event.OpenSearch(TrackerId.BANGUMI))
      state.eventSink(TrackingSheet.Event.Search(TrackerId.BANGUMI, TITLE))

      val answered = awaitState { it.picking?.candidates?.isNotEmpty() == true }

      answered.eventSink(TrackingSheet.Event.Bind(TrackerId.BANGUMI, "bangumi-2"))

      awaitState { it.rows.single { it.bound }.remoteId == "bangumi-2" }

      assertEquals(
        "bangumi-2",
        repository.state().item(ITEM_ID)!!.link(TrackerId.BANGUMI)!!.remoteId,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** Rule 11 and AC-64: `Unlink` removes the link and no tracker hears about it. */
  @Test
  fun unlinkRemovesTheLinkAndWritesNothing() = runTest {
    val repository = repository()
    addItem(repository)

    presenter(repository).test {
      val state = awaitState { it.rows.firstOrNull { it.bound } != null }

      state.eventSink(TrackingSheet.Event.Unlink(TrackerId.BANGUMI))

      awaitState { it.rows.none { it.bound } }

      assertNull(repository.state().item(ITEM_ID)!!.link(TrackerId.BANGUMI))
      assertTrue(bangumi.writes.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-64 and rule 2: the anime offset recomputes that link's owed write and drains it. */
  @Test
  fun anOffsetChangeRecomputesTheOwedWriteAndDrainsIt() = runTest {
    val repository = repository()
    addItem(repository)
    bangumi.entry = RemoteEntry(REMOTE_ID, Status.CURRENT, 5, NOW)

    presenter(repository).test {
      val state = awaitState { it.rows.firstOrNull { it.bound } != null }

      state.eventSink(TrackingSheet.Event.SetOffset(TrackerId.BANGUMI, 3))

      awaitState { it.rows.first().progress == 8 }

      // Local episode 5 maps to Bangumi episode 8 with the offset; the drain wrote exactly that.
      assertEquals(listOf(Triple(TrackerId.BANGUMI, null, 8)), bangumi.writes)
      val link = repository.state().item(ITEM_ID)!!.link(TrackerId.BANGUMI)!!
      assertEquals(3, link.offset)
      assertNull(link.owed)
      assertEquals(8, link.confirmed?.progress)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Rule 10 and AC-17: an offset change whose recomputed write fails *transiently* leaves the
   * ladder's next attempt scheduled — the write waits owed at its new due time.
   */
  @Test
  fun aFailingDrainAfterAnOffsetChangeLeavesADelayedDrainScheduled() = runTest {
    val repository = repository()
    addItem(repository)
    bangumi.entry = RemoteEntry(REMOTE_ID, Status.CURRENT, 5, NOW)
    bangumi.writeResult = TrackerResult.Failed(TrackerFailure.Transient)
    scheduler.drains.clear()

    presenter(repository).test {
      val state = awaitState { it.rows.firstOrNull { it.bound } != null }

      state.eventSink(TrackingSheet.Event.SetOffset(TrackerId.BANGUMI, 3))

      // The recomputed write (5 + 3) drained at once and failed; the ladder's first step (30 s)
      // is scheduled and the write waits owed.
      val settled = awaitState { it.rows.first().sync is LinkSync.Failed }

      assertEquals(listOf(Triple(TrackerId.BANGUMI, null, 8)), bangumi.writes)
      assertEquals(listOf(30.seconds), scheduler.drains)
      // The owed write carries the local progress (rule 2); the offset maps it to remote 8 at
      // write time — which the recorded write above is the proof of.
      val link = repository.state().item(ITEM_ID)!!.link(TrackerId.BANGUMI)!!
      assertEquals(3, link.offset)
      assertEquals(5, link.owed!!.progress)
      assertEquals(TrackerFailure.Transient, link.owed!!.failure)
      assertTrue(settled.rows.first().sync is LinkSync.Failed)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** US-3: the query text can be changed before the search is asked, and the row answers alone. */
  @Test
  fun changeQueryEditsTheQueryBeforeTheSearch() = runTest {
    val repository = repository()
    addItem(repository)
    aniList.searchResults = mapOf("Frieren" to listOf(Candidate("a1", "Frieren")))

    presenter(repository).test {
      val state = awaitState { it.rows.firstOrNull { it.bound } != null }

      state.eventSink(TrackingSheet.Event.OpenSearch(TrackerId.ANILIST))
      val asking = awaitState { it.picking?.plugin == TrackerId.ANILIST }

      asking.eventSink(TrackingSheet.Event.ChangeQuery(TrackerId.ANILIST, "Frieren"))
      val edited = awaitState { it.picking?.query == "Frieren" }

      assertEquals("Frieren", edited.picking?.query)
      assertTrue(aniList.searches.isEmpty())
      edited.eventSink(TrackingSheet.Event.Search(TrackerId.ANILIST, "Frieren"))

      awaitState { it.picking?.candidates?.isNotEmpty() == true }

      assertEquals(listOf(TrackerId.ANILIST to "Frieren"), aniList.searches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** A failed bind search is that row's message; nothing is bound by it. */
  @Test
  fun aFailedSearchLeavesItsMessageAndBindsNothing() = runTest {
    val repository = repository()
    addItem(repository, links = emptyList())

    presenter(repository).test {
      val state = awaitState { it.rows.size == 2 }

      state.eventSink(TrackingSheet.Event.OpenSearch(TrackerId.BANGUMI))
      state.eventSink(TrackingSheet.Event.Search(TrackerId.BANGUMI, "  "))

      val failed = awaitState { it.picking?.message != null }

      // ItemSetup's own answer to an empty query — the sheet shows it, nothing is bound.
      assertEquals("Type a name or an ISBN to search for.", failed.picking?.message)
      assertTrue(repository.state().item(ITEM_ID)!!.links.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  private suspend fun CircuitReceiveTurbine<TrackingSheet.State>.awaitState(
    predicate: (TrackingSheet.State) -> Boolean,
  ): TrackingSheet.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  private class FakeStore(initial: Settings = Settings()) : SettingsStore {
    private val state = MutableStateFlow(initial)

    override val settings: Flow<Settings> = state

    override suspend fun update(transform: (Settings) -> Settings) {
      state.value = transform(state.value)
    }
  }

  private companion object {
    const val ITEM_ID = "item-1"
    const val TITLE = "First Title"
    const val REMOTE_ID = "remote-bangumi"
  }
}
