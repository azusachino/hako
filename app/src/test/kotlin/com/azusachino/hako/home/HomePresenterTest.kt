package com.azusachino.hako.home

import android.content.Context
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.ItemEntity
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.data.newTokenStore
import com.azusachino.hako.duplicates.DuplicatesScreen
import com.azusachino.hako.explore.ExploreCalendar
import com.azusachino.hako.explore.ExploreScreen
import com.azusachino.hako.explore.ExploreSessionCache
import com.azusachino.hako.explore.TrendingSource
import com.azusachino.hako.finished.FinishedScreen
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.azusachino.hako.search.SearchScreen
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.shell.CollectionScreen
import com.azusachino.hako.shell.StatsScreen
import com.azusachino.hako.stats.StatsPresenter
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-62 from the desk's side: the cards are the works to continue, newest edit first; the keypad's
 * page logs through the repository with no tracker reachable; the snackbar's `Undo` restores the
 * prior state; a pull runs on app start and on pull-to-refresh; and the triage banner answers the
 * open inbox count. AC-69's half: the banner is there at an open count of one and gone at zero.
 */
@RunWith(RobolectricTestRunner::class)
class HomePresenterTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var scheduler: FakeScheduler

  /**
   * A [SettingsStore] in memory: the desk's reads, with no DataStore file. A test that writes to it
   * writes the same way a section does, so a change is the `Flow` emit a restart would replay.
   */
  private class FakeStore(initial: Settings = Settings()) : SettingsStore {
    val state = MutableStateFlow(initial)

    override val settings: Flow<Settings> = state

    override suspend fun update(transform: (Settings) -> Settings) {
      state.value = transform(state.value)
    }
  }

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    scheduler = FakeScheduler()
  }

  @After
  fun tearDown() {
    database.close()
  }

  /** No tracker is wired and no token is stored: every test here runs without a network. */
  private fun repository(): HakoRepository = newRepository(database, scheduler)

  /**
   * The pullstall report of 2026-12-20: the screens' read waited behind the pull's write lock, and
   * Home drew zero — "Nothing in progress" over a load that had not landed. Before the library's
   * first emission the desk is unknown, never the empty state, exactly the gate Collection's
   * `loaded` holds.
   */
  @Test
  fun theDeskIsNotAnEmptyLibraryBeforeItsFirstLoad() = runTest {
    val repository = repository()
    seed(repository, "a1", "Alpha", Status.CURRENT)

    presenter(repository).test {
      val first = awaitItem()

      assertTrue(
        "a pre-load frame must not read as the empty desk",
        !first.loaded || first.cards.isNotEmpty(),
      )
      awaitState { it.loaded && it.cards.isNotEmpty() }
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-62: the desk holds the `CURRENT` items only, ordered by `updatedAt` descending, and an empty
   * inbox — the banner's zero.
   */
  @Test
  fun theDeskListsOnlyCurrentItemsNewestEditFirst() = runTest {
    val repository = repository()
    seed(repository, "a1", "Alpha", Status.CURRENT, updatedAt = NOW.plusSeconds(1))
    seed(repository, "b1", "Beta", Status.CURRENT, updatedAt = NOW.plusSeconds(3))
    seed(repository, "c1", "Gamma", Status.PAUSED)
    seed(repository, "d1", "Delta", Status.COMPLETED)

    presenter(repository).test {
      val state = awaitState { it.cards.size == 2 }

      assertEquals(listOf("b1", "a1"), state.cards.map { it.id })
      assertEquals(listOf("Beta", "Alpha"), state.cards.map { it.title })
      assertFalse(state.cards.any { it.id == "c1" || it.id == "d1" })
      // AC-69: an open inbox count of zero is no banner.
      assertEquals(0, state.inboxCount)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-62 and AC-88: a current work with no progress is not on the desk, one at its known total is
   * counted as finished instead, and an unknown total never ends a work.
   */
  @Test
  fun theDeskHoldsOnlyWorksStartedAndNotFinished() = runTest {
    val repository = repository()
    seed(repository, "unstarted", "Alpha", Status.CURRENT, total = 12, progress = 0)
    seed(repository, "midway", "Beta", Status.CURRENT, total = 12, progress = 11)
    seed(repository, "open", "Gamma", Status.CURRENT, total = null, progress = 40)
    seed(repository, "ended", "Delta", Status.CURRENT, total = 12, progress = 12)
    seed(repository, "past", "Echo", Status.CURRENT, total = 12, progress = 13)
    seed(repository, "done", "Foxtrot", Status.COMPLETED, total = 12, progress = 12)

    presenter(repository).test {
      val state = awaitState { it.loaded }

      assertEquals(listOf("midway", "open"), state.cards.map { it.id })
      assertEquals(2, state.finishedCount)
      assertEquals(1, state.unstartedCount)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-9's fallback: an item whose names never arrived still shows the stored title, never
   * (untitled).
   */
  @Test
  fun theDeskShowsTheStoredTitleWhenTheItemCarriesNoNames() = runTest {
    val repository = repository()
    repository.addItem(
      itemId = "s1",
      // The add learned no names, so `setItemDisplayData` wrote a NULL titles column and the
      // item holds only its stored title.
      title = "中文标题",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = emptyList(),
      progress = 1,
      now = NOW,
    )

    presenter(repository).test {
      val state = awaitState { it.cards.size == 1 }
      assertEquals("中文标题", state.cards.single().title)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The owner's title preference: a desk card reads `titles` native-first, the stored title falling
   * back.
   */
  @Test
  fun theDeskShowsTheNativeNameFirstWithTheStoredTitleFallingBack() = runTest {
    val repository = repository()
    repository.addItem(
      itemId = "s1",
      // The stored title an older add picked localized-first, the item's own names beside it.
      title = "中文标题",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = emptyList(),
      progress = 1,
      titles = Titles(original = "原作タイトル", localized = "中文标题"),
      now = NOW,
    )

    presenter(repository).test {
      val state = awaitState { it.cards.size == 1 }
      assertEquals("原作タイトル", state.cards.single().title)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-58 and AC-62: a set page stamps its own edit time on `updatedAt`, so the card the owner just
   * logged jumps first — the desk is ordered by the edit, not by the status move.
   */
  @Test
  fun aSetPageBumpsUpdatedAtAndReordersTheDesk() = runTest {
    val repository = repository()
    seed(
      repository,
      "a1",
      "Alpha",
      Status.CURRENT,
      total = 12,
      progress = 6,
      updatedAt = NOW.minusSeconds(2),
    )
    seed(repository, "b1", "Beta", Status.CURRENT, total = 12, updatedAt = NOW.minusSeconds(1))

    presenter(repository).test {
      val before = awaitState { it.cards.size == 2 }

      assertEquals(listOf("b1", "a1"), before.cards.map { it.id })

      before.eventSink(HomeScreen.Event.SetPage("a1", 7))

      val after = awaitState { it.cards.firstOrNull()?.id == "a1" }

      assertEquals(listOf("a1", "b1"), after.cards.map { it.id })
      assertEquals("7 / 12", after.cards.first().progressLabel)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-62: the keypad sheet's set logs the exact page — one log action, like a page edit. */
  @Test
  fun keypadSetLogsThePageThroughTheRepository() = runTest {
    val repository = repository()
    seed(repository, "a1", "Alpha", Status.CURRENT, total = 100, progress = 5)

    presenter(repository).test {
      awaitState { it.cards.isNotEmpty() }.eventSink(HomeScreen.Event.SetPage("a1", 42))

      val after = awaitState { it.cards.single().progress == 42 }

      assertEquals("42 / 100", after.cards.single().progressLabel)
      assertEquals(42, repository.state().item("a1")!!.progress)
      assertTrue(scheduler.drains.isNotEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Rule 13: `Undo` after a set page calls `undoLastLog` — the item reads its prior progress again
   * and the desk shows the prior state.
   */
  @Test
  fun undoAfterASetPageRestoresThePriorState() = runTest {
    val repository = repository()
    seed(repository, "a1", "Alpha", Status.CURRENT, total = 12, progress = 5)

    presenter(repository).test {
      awaitState { it.cards.size == 1 && it.cards[0].progress == 5 }
        .eventSink(HomeScreen.Event.SetPage("a1", 6))

      awaitState { it.cards.size == 1 && it.cards[0].progress == 6 }
        .eventSink(HomeScreen.Event.Undo("a1"))

      val undone = awaitState { it.cards.size == 1 && it.cards[0].progress == 5 }

      assertEquals("5 / 12", undone.cards[0].progressLabel)
      assertEquals(5, repository.state().item("a1")!!.progress)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Rule 13: `Undo` after the last unit (rule 5) un-completes — the item returns to the desk where
   * it was.
   */
  @Test
  fun undoAfterReachingTheTotalRestoresThePriorStatus() = runTest {
    val repository = repository()
    seed(repository, "a1", "Alpha", Status.CURRENT, total = 12, progress = 3)

    presenter(repository).test {
      awaitState { it.cards.isNotEmpty() }.eventSink(HomeScreen.Event.SetPage("a1", 12))

      awaitState { it.cards.isEmpty() }.eventSink(HomeScreen.Event.Undo("a1"))

      val undone = awaitState { it.cards.size == 1 }

      assertEquals("3 / 12", undone.cards.single().progressLabel)
      val item = repository.state().item("a1")!!
      assertEquals(Status.CURRENT, item.status)
      assertEquals(3, item.progress)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-12 and AC-37: a card says so while a link still owes its write, and stops once it is synced.
   */
  @Test
  fun aCardWarnsWhileALinkOwesAWrite() = runTest {
    val repository = repository()
    seed(
      repository,
      "a1",
      "Alpha",
      Status.CURRENT,
      total = 12,
      links =
        listOf(
          // Born confirmed at the target, so the baseline is a synced card; the increment's write
          // is the one that warns.
          Link(TrackerId.BANGUMI, "remote-bangumi", confirmed = entry(TrackerId.BANGUMI)),
        ),
    )

    presenter(repository).test {
      val synced = awaitState { it.cards.isNotEmpty() }
      assertEquals(false, synced.cards.single().needsAttention)

      synced.eventSink(HomeScreen.Event.SetPage("a1", 6))

      val owed = awaitState { it.cards.single().needsAttention }

      assertTrue(owed.cards.single().needsAttention)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-9 to AC-12: a card opens the item's own screen. */
  @Test
  fun openItemNavigatesToTheItemScreen() = runTest {
    val repository = repository()
    seed(repository, "a1", "Alpha", Status.CURRENT, total = 12)
    val navigator = FakeNavigator(HomeScreen)
    presenter(repository, navigator = navigator).test {
      awaitState { it.cards.isNotEmpty() }.eventSink(HomeScreen.Event.OpenItem("a1"))

      assertEquals(ItemScreen("a1"), navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * US-1 and AC-57: the empty desk's *Search to Add* switches to the Explore tab and opens Global
   * Search on it — the same push the tab's top-bar search glyph makes — and nothing is pushed above
   * Home itself.
   */
  @Test
  fun openSearchSwitchesToTheExploreTabAndOpensSearchOnIt() = runTest {
    val navigator = FakeNavigator(HomeScreen)
    presenter(repository(), navigator = navigator).test {
      awaitItem().eventSink(HomeScreen.Event.OpenSearch)

      val switch = navigator.awaitResetRoot()
      assertEquals(ExploreScreen, switch.newRoot)
      assertEquals(Navigator.StateOptions.Default, switch.options)
      assertEquals(SearchScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-87: the banner's `Review` opens the duplicates list. */
  @Test
  fun openDuplicatesNavigatesToTheList() = runTest {
    val navigator = FakeNavigator(HomeScreen)
    presenter(repository(), navigator = navigator).test {
      awaitItem().eventSink(HomeScreen.Event.OpenDuplicates)

      assertEquals(DuplicatesScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-88: the banner's `Review` opens the finished list. */
  @Test
  fun openFinishedNavigatesToTheList() = runTest {
    val navigator = FakeNavigator(HomeScreen)
    presenter(repository(), navigator = navigator).test {
      awaitItem().eventSink(HomeScreen.Event.OpenFinished)

      assertEquals(FinishedScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** US-1 and AC-57: the empty desk's *Browse Collection* switches to the Collection tab. */
  @Test
  fun openCollectionSwitchesToTheCollectionTab() = runTest {
    val navigator = FakeNavigator(HomeScreen)
    presenter(repository(), navigator = navigator).test {
      awaitItem().eventSink(HomeScreen.Event.OpenCollection)

      val switch = navigator.awaitResetRoot()
      assertEquals(CollectionScreen, switch.newRoot)
      assertEquals(Navigator.StateOptions.Default, switch.options)
      navigator.assertGoToIsEmpty()
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-14 and AC-38: pull-to-refresh asks for a one-shot pull, through the scheduler. */
  @Test
  fun pullToRefreshEnqueuesOnePull() = runTest {
    presenter(repository()).test {
      val events = awaitItem().eventSink
      assertEquals(0, scheduler.pullsNow)

      events(HomeScreen.Event.Refresh)

      assertEquals(1, pullsAfter(1))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-69: the banner's count is the open inbox's. One pulled entry no rule 14 guard can place —
   * two shelf items already carry its name, so guard 5 finds no unique target and the owner's
   * auto-import leaves it to triage — puts the banner on the desk; with none pulled, zero.
   */
  @Test
  fun theBannerAppearsAtAnOpenCountOfOne() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "anilist-token")
    val aniList =
      FakeTracker(
        TrackerId.ANILIST,
        collectionEntries =
          listOf(
            RemoteEntry("2002", Status.PLANNING, 0, NOW, title = "Stray Entry"),
          ),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.ANILIST to aniList), tokens)
    // Two items the entry matches — the ambiguity that still asks for review.
    database
      .hakoDao()
      .insertItems(
        listOf(
          ItemEntity(
            id = "twin-1",
            title = "Stray Entry",
            kind = Kind.ANIME,
            status = Status.PLANNING,
            progress = 0,
            total = null,
            statusChangedAt = NOW,
            titles = Titles(original = "Stray Entry"),
          ),
          ItemEntity(
            id = "twin-2",
            title = "Stray Entry",
            kind = Kind.ANIME,
            status = Status.PLANNING,
            progress = 0,
            total = null,
            statusChangedAt = NOW,
            titles = Titles(original = "Stray Entry"),
          ),
        ),
      )
    // The pull reads the tracker's collection and rule 14 inboxes the entry no guard could place.
    repository.pull()

    presenter(repository).test {
      awaitState { it.inboxCount == 1 }

      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-58's import rule read off the desk: items the auto-import founded carry their entries' own
   * times, so the desk — `updatedAt` descending — reads newest tracker update first, not the
   * alphabetical order the shared import instant fell back to (the owner's phone: 575 items, three
   * distinct stamps).
   */
  @Test
  fun theDeskReadsNewestFirstByTheTrackersOwnTimeForImportedItems() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.BANGUMI, "token-bangumi")
    fun entry(name: String, remoteId: String, updatedAt: Instant) =
      RemoteEntry(
        remoteId = remoteId,
        status = Status.CURRENT,
        progress = 1,
        updatedAt = updatedAt,
        title = name,
        titles = Titles(original = name),
      )
    val bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        collectionEntries =
          listOf(
            // Alphabetical order is the *wrong* answer: the titles read Alpha, Echo, Zulu. Each
            // title carries guard 6's four-ASCII-character signal, so all three found items.
            entry("Zulu", "z1", NOW.plusSeconds(300)),
            entry("Alpha", "a1", NOW.plusSeconds(200)),
            entry("Echo", "e1", NOW.plusSeconds(100)),
          ),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.BANGUMI to bangumi), tokens)

    // One pull imports all three, each born at its own entry's time.
    repository.pull(NOW.plusSeconds(600))

    val state = repository.state()
    assertEquals(3, repository.state().items.size)

    presenter(repository).test {
      val state = awaitState { it.cards.size == 3 }

      assertEquals(listOf("Zulu", "Alpha", "Echo"), state.cards.map { it.title })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** The refresh runs off the composition, so the count is awaited, not assumed. */
  private suspend fun pullsAfter(count: Int): Int {
    withTimeoutOrNull(1.seconds) {
      while (scheduler.pullsNow < count) delay(1)
    }
    return scheduler.pullsNow
  }

  /**
   * One stored item with everything app-owned under the test's control, straight into Room — so the
   * only log action in the test is the one under it, and `updatedAt` is whatever the case needs.
   */
  private suspend fun seed(
    repository: HakoRepository,
    id: String,
    title: String,
    status: Status,
    kind: Kind = Kind.ANIME,
    total: Int? = null,
    progress: Int = 1,
    links: List<Link> = emptyList(),
    updatedAt: Instant = NOW,
  ) {
    database
      .hakoDao()
      .insertItems(
        listOf(
          ItemEntity(
            id = id,
            title = title,
            kind = kind,
            status = status,
            progress = progress,
            total = total,
            statusChangedAt = NOW,
            updatedAt = updatedAt,
          ),
        ),
      )
    repository.update { it.withItem((it.item(id) ?: error("seed lost")).copy(links = links)) }
  }

  /** One tracker's own answer for a link, which is where a card's confirmed baseline comes from. */
  private fun entry(tracker: TrackerId): RemoteEntry =
    RemoteEntry(
      remoteId = "remote-${tracker.name.lowercase()}",
      status = Status.CURRENT,
      progress = 0,
      updatedAt = NOW,
      title = "Alpha",
    )

  /**
   * AC-93 with AC-62 and AC-88: Stats' In progress counts the same works Home's desk lists — one
   * unstarted current work and one already at its known total stay out, and one with no known total
   * counts once started.
   */
  @Test
  fun statsAndHomeCountTheSameInProgressWorks() = runTest {
    val repository = repository()
    seed(repository, "unstarted", "Alpha", Status.CURRENT, total = 12, progress = 0)
    seed(repository, "atTotal", "Beta", Status.CURRENT, total = 12, progress = 12)
    seed(repository, "open", "Gamma", Status.CURRENT, total = null, progress = 3)
    seed(repository, "started", "Delta", Status.CURRENT, total = 12, progress = 5)
    seed(repository, "done", "Echo", Status.COMPLETED, total = 12, progress = 12)

    var homeCardCount = -1
    presenter(repository).test {
      val state = awaitState { it.loaded }

      assertEquals(listOf("open", "started"), state.cards.map { it.id }.sorted())
      homeCardCount = state.cards.size
      cancelAndIgnoreRemainingEvents()
    }

    StatsPresenter(
        FakeNavigator(StatsScreen),
        repository,
        TrackerPluginRegistry(FakeStore()),
      )
      .apply {
        clock = { NOW }
        zone = { ZoneOffset.UTC }
      }
      .test {
        var state: StatsScreen.State? = null
        for (i in 0 until 20) {
          val next = awaitItem()
          if (next.inProgressByKind[Kind.ANIME] == homeCardCount) {
            state = next
            break
          }
        }
        val loaded = state ?: throw AssertionError("No emitted state matched after 20 items")

        assertEquals(homeCardCount, loaded.inProgressByKind.values.sum())
        assertEquals(
          mapOf(Kind.ANIME to 2, Kind.MANGA to 0, Kind.BOOK to 0),
          loaded.inProgressByKind,
        )
        cancelAndIgnoreRemainingEvents()
      }
  }

  private fun presenter(
    repository: HakoRepository,
    store: SettingsStore = FakeStore(),
    navigator: Navigator = FakeNavigator(HomeScreen),
  ): HomePresenter =
    HomePresenter(
      navigator = navigator,
      repository = repository,
      scheduler = scheduler,
      store = store,
      calendar = ExploreCalendar(EMPTY_TRENDING, ExploreSessionCache()),
      clock = Clock.fixed(NOW, ZoneOffset.UTC),
    )

  private companion object {
    val EMPTY_TRENDING =
      object : TrendingSource {
        override suspend fun trending(limit: Int, offset: Int) =
          TrackerResult.Ok(emptyList<Candidate>())

        override suspend fun trendingAniList(
          page: Int,
          perPage: Int,
          season: String?,
          seasonYear: Int?,
        ) = TrackerResult.Ok(emptyList<Candidate>())

        override suspend fun tagged(
          tag: String?,
          limit: Int,
          offset: Int,
          airDateFrom: String?,
          airDateTo: String?,
        ) = TrackerResult.Ok(emptyList<Candidate>())

        override suspend fun calendar() = TrackerResult.Ok(emptyMap<Int, List<Candidate>>())
      }
  }

  private suspend fun CircuitReceiveTurbine<HomeScreen.State>.awaitState(
    predicate: (HomeScreen.State) -> Boolean,
  ): HomeScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }
}
