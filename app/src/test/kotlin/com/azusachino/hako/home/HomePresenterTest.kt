package com.azusachino.hako.home

import android.content.Context
import com.azusachino.hako.accounts.AccountsScreen
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.data.newTokenStore
import com.azusachino.hako.inbox.InboxScreen
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.settings.GridSize
import com.azusachino.hako.settings.LibraryTab
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.settings.SortOrder
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-29, AC-30 and AC-38 from the grid's side: which cards the selected tab shows, what the kind
 * filter and the tab counts say, where a card's cover and title come from, what a long-press and a
 * tap do, and that a pull runs on app start and on pull-to-refresh. AC-47 adds the four display
 * options the grid reads, and AC-48 the stored answer that skips the app-start pull.
 */
@RunWith(RobolectricTestRunner::class)
class HomePresenterTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var scheduler: FakeScheduler

  /**
   * A [SettingsStore] in memory: the grid's reads, with no DataStore file. A test that writes to it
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

  /** AC-30: the grid opens on *Current*, unfiltered, with every tab counting nothing. */
  @Test
  fun theGridOpensOnCurrentWithNothingToShow() = runTest {
    presenter(repository()).test {
      val state = awaitItem()

      assertEquals(Status.CURRENT, state.status)
      assertNull(state.kind)
      assertEquals(Status.entries.toSet(), state.counts.keys)
      assertTrue(state.counts.values.all { it == 0 })
      assertTrue(state.cards.isEmpty())
      assertTrue(state.emptyLibrary)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-30: each tab's count is how many of its status the library holds, whatever the tabs' order.
   */
  @Test
  fun everyTabCountsWhatItHolds() = runTest {
    val repository = repository()
    add(repository, "a1", "First Title", Status.CURRENT, total = 12, progress = 5)
    add(repository, "b1", "Second Title", Status.CURRENT, total = null, progress = 7)
    add(repository, "c1", "Third Title", Status.PAUSED, total = 30, progress = 3)

    presenter(repository).test {
      val state = awaitState { it.cards.size == 2 }

      assertEquals(2, state.counts[Status.CURRENT])
      assertEquals(1, state.counts[Status.PAUSED])
      assertEquals(0, state.counts[Status.PLANNING])
      assertEquals(0, state.counts[Status.COMPLETED])
      assertEquals(0, state.counts[Status.DROPPED])
      // AC-9: the card's progress is `n / total` when the total is known, else `n`.
      assertEquals(listOf("5 / 12", "7"), state.cards.map { it.progressLabel })
      assertEquals(false, state.emptyLibrary)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-30: a tab shows its own status's items, and only those. */
  @Test
  fun switchingStatusShowsThatStatusItems() = runTest {
    val repository = repository()
    add(repository, "a1", "First Title", Status.CURRENT, total = 12, progress = 5)
    add(repository, "c1", "Third Title", Status.PAUSED, total = 30, progress = 3)
    add(repository, "d1", "Fourth Title", Status.PLANNING, total = 8)

    presenter(repository).test {
      awaitState { it.cards.size == 1 }.eventSink(HomeScreen.Event.SelectStatus(Status.PLANNING))

      val planning = awaitState { it.status == Status.PLANNING }

      assertEquals(listOf("Fourth Title"), planning.cards.map { it.title })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-30: the kind chips narrow the grid, and the counts narrow with it. */
  @Test
  fun theKindFilterNarrowsTheTabAndItsCounts() = runTest {
    val repository = repository()
    add(repository, "a1", "First Title", Status.CURRENT, total = 12, progress = 5)
    add(repository, "m1", "Manga Title", Status.CURRENT, total = 24, kind = Kind.MANGA)
    add(repository, "c1", "Third Title", Status.PAUSED, total = 30, progress = 3)

    presenter(repository).test {
      awaitState { it.cards.size == 2 }.eventSink(HomeScreen.Event.SelectKind(Kind.MANGA))

      val manga = awaitState { it.cards.size == 1 }

      assertEquals(Kind.MANGA, manga.kind)
      assertEquals(listOf("Manga Title"), manga.cards.map { it.title })
      assertEquals(1, manga.counts[Status.CURRENT])
      assertEquals(0, manga.counts[Status.PAUSED])
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-30: *All* is the filter with no kind, and it brings the other kinds back. */
  @Test
  fun choosingAllRemovesTheKindFilter() = runTest {
    val repository = repository()
    add(repository, "a1", "First Title", Status.CURRENT, total = 12)
    add(repository, "m1", "Manga Title", Status.CURRENT, total = 24, kind = Kind.MANGA)

    presenter(repository).test {
      awaitState { it.cards.size == 2 }.eventSink(HomeScreen.Event.SelectKind(Kind.MANGA))
      awaitState { it.cards.size == 1 }.eventSink(HomeScreen.Event.SelectKind(null))

      val all = awaitState { it.cards.size == 2 }

      assertNull(all.kind)
      assertEquals(2, all.counts[Status.CURRENT])
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-29: the card's cover is the one a link confirmed, read through the library's display order.
   */
  @Test
  fun theCoverComesFromTheLinkTheTrackerConfirmed() = runTest {
    val repository = repository()
    add(
      repository,
      "a1",
      "First Title",
      Status.CURRENT,
      total = 12,
      links =
        listOf(
          Link(
            TrackerId.BANGUMI,
            "remote-bangumi",
            confirmed = entry(TrackerId.BANGUMI, coverUrl = "https://example.test/bangumi.jpg"),
          ),
          Link(
            TrackerId.ANILIST,
            "remote-anilist",
            confirmed = entry(TrackerId.ANILIST, coverUrl = "https://example.test/anilist.jpg"),
          ),
        ),
    )

    presenter(repository).test {
      val card = awaitState { it.cards.isNotEmpty() }.cards.single()

      assertEquals("https://example.test/bangumi.jpg", card.coverUrl)
      assertEquals("First Title", card.title)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-29: an item whose trackers sent no cover still has a card; it draws its placeholder. */
  @Test
  fun anItemWithNoConfirmedCoverHasNoCoverUrl() = runTest {
    val repository = repository()
    add(repository, "a1", "First Title", Status.CURRENT, total = 12)

    presenter(repository).test {
      val card = awaitState { it.cards.isNotEmpty() }.cards.single()

      assertNull(card.coverUrl)
      assertEquals(Kind.ANIME, card.kind)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-9 and rule 1: a card's long-press lands at once, with no tracker reachable and no network.
   */
  @Test
  fun incrementUpdatesTheCardAtOnceWithNoTrackerReachable() = runTest {
    val repository = repository()
    add(repository, "a1", "First Title", Status.CURRENT, total = 12, progress = 5)

    presenter(repository).test {
      awaitState { it.cards.isNotEmpty() }.eventSink(HomeScreen.Event.Increment("a1"))

      val after = awaitState { it.cards.single().progress == 6 }

      assertEquals("6 / 12", after.cards.single().progressLabel)
      assertEquals(6, repository.state().item("a1")!!.progress)
      assertEquals(listOf(kotlin.time.Duration.ZERO), scheduler.drains)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-11 and rule 5: the +1 that reaches the total completes the item, so it leaves this tab. */
  @Test
  fun reachingTheKnownTotalLeavesTheTab() = runTest {
    val repository = repository()
    add(
      repository,
      "a1",
      "First Title",
      Status.CURRENT,
      total = 12,
      progress = 11,
      links = listOf(Link(TrackerId.BANGUMI, "remote-bangumi")),
    )

    presenter(repository).test {
      awaitState { it.cards.isNotEmpty() }.eventSink(HomeScreen.Event.Increment("a1"))

      val after = awaitState { it.cards.isEmpty() }

      assertTrue(after.cards.isEmpty())
      assertEquals(1, after.counts[Status.COMPLETED])
      assertEquals(0, after.counts[Status.CURRENT])
      assertEquals(Status.COMPLETED, repository.state().item("a1")!!.status)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-12 and AC-37: a card says so while a link still owes its write, and stops once it is synced.
   */
  @Test
  fun aCardWarnsWhileALinkOwesAWrite() = runTest {
    val repository = repository()
    add(
      repository,
      "a1",
      "First Title",
      Status.CURRENT,
      total = 12,
      // Born confirmed at the target, so the add itself owes nothing (rule 2) and the baseline
      // is a synced card; the increment's write is the one that warns.
      links =
        listOf(
          Link(TrackerId.BANGUMI, "remote-bangumi", confirmed = entry(TrackerId.BANGUMI)),
        ),
    )

    presenter(repository).test {
      val synced = awaitState { it.cards.isNotEmpty() }
      assertEquals(false, synced.cards.single().needsAttention)

      synced.eventSink(HomeScreen.Event.Increment("a1"))

      val owed = awaitState { it.cards.single().needsAttention }

      assertTrue(owed.cards.single().needsAttention)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-9 to AC-12: a card opens the item's own screen. */
  @Test
  fun openItemNavigatesToTheItemScreen() = runTest {
    val repository = repository()
    add(repository, "a1", "First Title", Status.CURRENT, total = 12)
    val navigator = FakeNavigator(HomeScreen)
    HomePresenter(navigator, repository, scheduler, FakeStore()).test {
      awaitState { it.cards.isNotEmpty() }.eventSink(HomeScreen.Event.OpenItem("a1"))

      assertEquals(ItemScreen("a1"), navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** Settings → Accounts goes through Circuit's [com.slack.circuit.runtime.Navigator]. */
  @Test
  fun openAccountsNavigatesToTheAccountsScreen() = runTest {
    val navigator = FakeNavigator(HomeScreen)
    HomePresenter(navigator, repository(), scheduler, FakeStore()).test {
      awaitItem().eventSink(HomeScreen.Event.OpenAccounts)

      assertEquals(AccountsScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-5 to AC-8: the app bar's Add opens the add journey, through the same navigator. */
  @Test
  fun openAddNavigatesToTheAddScreen() = runTest {
    val navigator = FakeNavigator(HomeScreen)
    HomePresenter(navigator, repository(), scheduler, FakeStore()).test {
      awaitItem().eventSink(HomeScreen.Event.OpenAdd)

      assertEquals(AddScreen(), navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-22: the app bar reaches the inbox, one event away. */
  @Test
  fun homeOpensTheInbox() = runTest {
    val repository = repository()
    val navigator = FakeNavigator(HomeScreen)
    HomePresenter(navigator, repository, scheduler, FakeStore()).test {
      awaitItem().eventSink(HomeScreen.Event.OpenInbox)

      assertEquals(InboxScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-14: the app opens on this screen, so opening it asks for one pull. */
  @Test
  fun appStartEnqueuesOnePull() = runTest {
    presenter(repository()).test {
      awaitItem()

      assertEquals(1, pullsAfter(1))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-48: *sync on app open* off, stored, means the app's opening pull never runs — the trigger
   * reads the store's answer rather than the composition's copy of it.
   */
  @Test
  fun syncOnOpenOffSkipsTheAppStartPull() = runTest {
    presenter(repository(), FakeStore(Settings(syncOnOpen = false))).test {
      awaitItem()

      assertEquals(0, pullsAfter(1))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-14 and AC-38: pull-to-refresh asks for a second one-shot pull, through the same scheduler.
   */
  @Test
  fun pullToRefreshEnqueuesOnePull() = runTest {
    presenter(repository()).test {
      val events = awaitItem().eventSink
      assertEquals(1, pullsAfter(1))

      events(HomeScreen.Event.Refresh)

      assertEquals(2, pullsAfter(2))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-22: the inbox's count is on the state, so the shell's badge can show it. */
  @Test
  fun homeCountsTheInbox() = runTest {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "anilist-token")
    val aniList =
      FakeTracker(
        TrackerId.ANILIST,
        collectionEntries = listOf(RemoteEntry("2002", Status.PLANNING, 0, NOW)),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.ANILIST to aniList), tokens)
    repository.pull()

    presenter(repository).test {
      awaitState { it.inboxCount == 1 }

      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The start effect and the refresh run off the composition, so the count is awaited, not assumed.
   */
  private suspend fun pullsAfter(count: Int): Int {
    withTimeoutOrNull(1.seconds) {
      while (scheduler.pullsNow < count) delay(1)
    }
    return scheduler.pullsNow
  }

  /** AC-47: the grid opens on the stored tab, not on a build-time default. */
  @Test
  fun theGridOpensOnTheStoredTab() = runTest {
    val repository = repository()
    add(repository, "d1", "Fourth Title", Status.PLANNING, total = 8)

    presenter(repository, FakeStore(Settings(libraryTab = LibraryTab.PLANNING))).test {
      val state = awaitState { it.status == Status.PLANNING && it.cards.isNotEmpty() }

      assertEquals(Status.PLANNING, state.status)
      assertEquals(listOf("Fourth Title"), state.cards.map { it.title })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-47: the grid size the store holds is the grid size the Library draws with. */
  @Test
  fun theGridSizeComesFromTheStore() = runTest {
    presenter(repository(), FakeStore(Settings(gridSize = GridSize.LARGE))).test {
      assertEquals(GridSize.LARGE, awaitState { it.gridSize == GridSize.LARGE }.gridSize)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-47: progress badges are the store's answer, so turning them off is visible on the state. */
  @Test
  fun progressBadgesComeFromTheStore() = runTest {
    presenter(repository(), FakeStore(Settings(progressBadges = false))).test {
      assertEquals(false, awaitState { !it.progressBadges }.progressBadges)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-47: *Title* reads A to Z, whatever the library's own order is. */
  @Test
  fun sortByTitleOrdersTheCardsAlphabetically() = runTest {
    val repository = repository()
    add(repository, "c1", "Gamma", Status.CURRENT, total = 100, progress = 10)
    add(repository, "a1", "Alpha", Status.CURRENT, total = 100, progress = 1)
    add(repository, "b1", "Beta", Status.CURRENT, total = 100, progress = 5)

    presenter(repository, FakeStore(Settings(sortOrder = SortOrder.TITLE))).test {
      val state = awaitState { it.cards.size == 3 }

      assertEquals(listOf("Alpha", "Beta", "Gamma"), state.cards.map { it.title })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-47: *Last updated* puts the most recently changed item first. */
  @Test
  fun sortByLastUpdatedPutsTheMostRecentFirst() = runTest {
    val repository = repository()
    add(repository, "a1", "Alpha", Status.CURRENT, total = 10, now = NOW.plusSeconds(1))
    add(repository, "b1", "Beta", Status.CURRENT, total = 10, now = NOW.plusSeconds(3))
    add(repository, "c1", "Gamma", Status.CURRENT, total = 10, now = NOW.plusSeconds(2))

    presenter(repository, FakeStore(Settings(sortOrder = SortOrder.LAST_UPDATED))).test {
      val state = awaitState { it.cards.size == 3 }

      assertEquals(listOf("Beta", "Gamma", "Alpha"), state.cards.map { it.title })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-47: *Progress* puts the furthest along first, tie or no tie. */
  @Test
  fun sortByProgressPutsTheFurthestAlongFirst() = runTest {
    val repository = repository()
    add(repository, "a1", "Alpha", Status.CURRENT, total = 100, progress = 30)
    add(repository, "b1", "Beta", Status.CURRENT, total = 100, progress = 5)
    add(repository, "c1", "Gamma", Status.CURRENT, total = 100, progress = 10)

    presenter(repository, FakeStore(Settings(sortOrder = SortOrder.PROGRESS))).test {
      val state = awaitState { it.cards.size == 3 }

      assertEquals(listOf("Alpha", "Gamma", "Beta"), state.cards.map { it.title })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-47: a setting written while the grid is open reaches it, because both read one `Flow` — the
   * write a section makes is the change a restart would otherwise be needed for.
   */
  @Test
  fun aStoredChangeReachesTheOpenGrid() = runTest {
    val repository = repository()
    add(repository, "a1", "Alpha", Status.CURRENT, total = 100, progress = 5)
    add(repository, "b1", "Beta", Status.CURRENT, total = 100, progress = 30)
    val store = FakeStore()

    presenter(repository, store).test {
      // The default order ties on the same timestamp, so the titles decide: Alpha, then Beta.
      val before = awaitState { it.cards.size == 2 }
      assertEquals(listOf("Alpha", "Beta"), before.cards.map { it.title })

      store.update { it.copy(sortOrder = SortOrder.PROGRESS, gridSize = GridSize.COMPACT) }

      val after = awaitState { it.gridSize == GridSize.COMPACT }

      // Both options ride on the state, so the Library redraws from the stored answer.
      assertEquals(listOf("Beta", "Alpha"), after.cards.map { it.title })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** One stored item, optionally already advanced and stamped, so each test reads as it shows. */
  private suspend fun add(
    repository: HakoRepository,
    id: String,
    title: String,
    status: Status,
    total: Int?,
    progress: Int = 0,
    kind: Kind = Kind.ANIME,
    links: List<Link> = emptyList(),
    now: Instant = NOW,
  ) {
    repository.addItem(
      itemId = id,
      title = title,
      kind = kind,
      status = status,
      total = total,
      links = links,
      now = now,
    )
    if (progress > 0) repository.log(id, progress = progress, exact = false)
    // Only the action under test should owe a drain.
    scheduler.drains.clear()
  }

  /** One tracker's own answer for a link, which is where a card's cover comes from. */
  private fun entry(tracker: TrackerId, coverUrl: String? = null): RemoteEntry =
    RemoteEntry(
      remoteId = "remote-${tracker.name.lowercase()}",
      status = Status.CURRENT,
      progress = 0,
      updatedAt = NOW,
      title = "First Title",
      coverUrl = coverUrl,
    )

  private fun presenter(
    repository: HakoRepository,
    store: SettingsStore = FakeStore(),
  ): HomePresenter = HomePresenter(FakeNavigator(HomeScreen), repository, scheduler, store)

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
