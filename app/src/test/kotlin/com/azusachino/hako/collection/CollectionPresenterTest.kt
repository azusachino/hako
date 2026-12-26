package com.azusachino.hako.collection

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.PeriodFilter
import com.azusachino.hako.core.model.ReleaseDate
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Season
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.ItemEntity
import com.azusachino.hako.data.LinkEntity
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.settings.CollectionTab
import com.azusachino.hako.settings.CollectionViewMode
import com.azusachino.hako.settings.GridSize
import com.azusachino.hako.settings.PreferencesSettingsStore
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.settings.SortOrder
import com.azusachino.hako.shell.CollectionScreen
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-65 and AC-66 from the shelf's side: the pill tabs' counts narrowing live with the kind filter,
 * the opening tab coming from the store, each of the three sorts ordering the shelf its own way —
 * *Last updated* by `Item.updatedAt`, which `+1` carries — the inline search matching the title and
 * every `Titles` language, a tap opening the item's own screen, an inline status change logging
 * through the repository, and the Grid/List choice round-tripping through the settings store.
 */
@RunWith(RobolectricTestRunner::class)
class CollectionPresenterTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var scheduler: FakeScheduler

  @get:Rule val folder = TemporaryFolder()

  /**
   * A [SettingsStore] in memory: the shelf's reads, with no DataStore file. The view-mode round
   * trip below uses the real store over a real file instead — that round trip is the point.
   */
  private class FakeStore(initial: Settings = Settings()) : SettingsStore {
    val state = MutableStateFlow(initial)

    override val settings = state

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

  /** The shelf's emissions, until one answers the predicate — the reads each test asserts on. */
  private suspend fun CircuitReceiveTurbine<CollectionScreen.State>.awaitState(
    predicate: (CollectionScreen.State) -> Boolean,
  ): CollectionScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  /**
   * AC-65: the counts per status tab follow the kind filter — each count is how many items that tab
   * would show once tapped, and *All* counts everything the filter lets through.
   */
  @Test
  fun theTabsCountWhatTheKindFilterLetsThrough() = runTest {
    val repository = repository()
    seedItem(id = "a1", title = "Alpha", status = Status.CURRENT, kind = Kind.ANIME)
    seedItem(id = "m1", title = "Manga", status = Status.CURRENT, kind = Kind.MANGA)
    seedItem(id = "b1", title = "Book", status = Status.PLANNING, kind = Kind.BOOK)

    CollectionPresenter(FakeNavigator(CollectionScreen), repository, scheduler, FakeStore()).test {
      val all = awaitState { it.counts[CollectionTab.ALL] == 3 }

      assertEquals(CollectionTab.ALL, all.tab)
      assertEquals(3, all.counts[CollectionTab.ALL])
      assertEquals(2, all.counts[CollectionTab.CURRENT])
      assertEquals(1, all.counts[CollectionTab.PLANNING])
      assertEquals(0, all.counts[CollectionTab.COMPLETED])
      assertEquals(0, all.counts[CollectionTab.PAUSED])
      assertEquals(0, all.counts[CollectionTab.DROPPED])

      all.eventSink(CollectionScreen.Event.SelectKind(Kind.MANGA))

      val manga = awaitState { it.counts[CollectionTab.ALL] == 1 }

      assertEquals(1, manga.counts[CollectionTab.ALL])
      assertEquals(1, manga.counts[CollectionTab.CURRENT])
      assertEquals(0, manga.counts[CollectionTab.PLANNING])
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-73: the shelf opens on the store's `collectionTab`, `All` only until it is changed. */
  @Test
  fun theShelfOpensOnTheStoredTab() = runTest {
    val repository = repository()
    seedItem(id = "a1", title = "Alpha", status = Status.CURRENT, kind = Kind.ANIME)
    seedItem(id = "c1", title = "Gamma", status = Status.COMPLETED, kind = Kind.BOOK)

    CollectionPresenter(
        FakeNavigator(CollectionScreen),
        repository,
        scheduler,
        FakeStore(Settings(collectionTab = CollectionTab.COMPLETED)),
      )
      .test {
        val state = awaitState { it.tab == CollectionTab.COMPLETED && it.entries.isNotEmpty() }

        assertEquals(CollectionTab.COMPLETED, state.tab)
        assertEquals(listOf("Gamma"), state.entries.map { it.title })
        cancelAndIgnoreRemainingEvents()
      }
  }

  /** AC-65: *Title* reads A to Z, whatever order the library's rows come in. */
  @Test
  fun sortByTitleOrdersAlphabetically() = runTest {
    val repository = repository()
    seedItem(id = "c1", title = "Gamma", status = Status.CURRENT, progress = 10)
    seedItem(id = "a1", title = "Alpha", status = Status.CURRENT, progress = 1)
    seedItem(id = "b1", title = "Beta", status = Status.CURRENT, progress = 5)

    CollectionPresenter(
        FakeNavigator(CollectionScreen),
        repository,
        scheduler,
        FakeStore(Settings(sortOrder = SortOrder.TITLE)),
      )
      .test {
        val state = awaitState { it.entries.size == 3 }

        assertEquals(listOf("Alpha", "Beta", "Gamma"), state.entries.map { it.title })
        cancelAndIgnoreRemainingEvents()
      }
  }

  /** AC-65: *Progress* puts the furthest along first, tie or no tie. */
  @Test
  fun sortByProgressPutsTheFurthestAlongFirst() = runTest {
    val repository = repository()
    seedItem(id = "a1", title = "Alpha", status = Status.CURRENT, progress = 30)
    seedItem(id = "b1", title = "Beta", status = Status.CURRENT, progress = 5)
    seedItem(id = "c1", title = "Gamma", status = Status.CURRENT, progress = 10)

    CollectionPresenter(
        FakeNavigator(CollectionScreen),
        repository,
        scheduler,
        FakeStore(Settings(sortOrder = SortOrder.PROGRESS)),
      )
      .test {
        val state = awaitState { it.entries.size == 3 }

        assertEquals(listOf("Alpha", "Gamma", "Beta"), state.entries.map { it.title })
        cancelAndIgnoreRemainingEvents()
      }
  }

  /**
   * AC-58 and AC-65: *Last updated* reads `Item.updatedAt` — which only an edit writes, not
   * `statusChangedAt`, which two of these items share — and `+1` carries it, so the +1'd item jumps
   * first. Seeding both items at one `statusChangedAt` with distinct `updatedAt` values proves the
   * sort reads the edit stamp: a `statusChangedAt` sort would tie and fall back to the title, which
   * reads the other way round.
   */
  @Test
  fun aPlusOneBumpsUpdatedAtAndFlipsTheLastUpdatedSort() = runTest {
    val repository = repository()
    seedItem(
      id = "a1",
      title = "Alpha",
      status = Status.CURRENT,
      progress = 1,
      statusChangedAt = NOW,
      updatedAt = NOW.minusSeconds(100),
    )
    seedItem(
      id = "b1",
      title = "Beta",
      status = Status.CURRENT,
      progress = 2,
      statusChangedAt = NOW,
      updatedAt = NOW,
    )

    CollectionPresenter(
        FakeNavigator(CollectionScreen),
        repository,
        scheduler,
        FakeStore(Settings(sortOrder = SortOrder.LAST_UPDATED)),
      )
      .test {
        val before = awaitState { it.entries.size == 2 }

        assertEquals(listOf("Beta", "Alpha"), before.entries.map { it.title })

        // The +1 stamps its own edit time on `updatedAt`, so Alpha — the older edit — jumps first.
        repository.increment("a1")
        val after = awaitState { it.entries.firstOrNull()?.id == "a1" }

        assertEquals(listOf("Alpha", "Beta"), after.entries.map { it.title })
        assertEquals("2", after.entries.first().progressLabel)
        cancelAndIgnoreRemainingEvents()
      }
  }

  /**
   * AC-65: the inline search matches the display title and every `Titles` language — original,
   * localized, romaji, english — case-insensitively, and leaves what matches none of them out.
   */
  @Test
  fun theSearchMatchesTheTitleAndEveryTitlesLanguage() = runTest {
    val repository = repository()
    seedItem(
      id = "a1",
      title = "Cosmos",
      status = Status.CURRENT,
      titles =
        Titles(
          original = "宇宙",
          localized = "浩瀚星辰",
          romaji = "Uchuu",
          english = "Space",
        ),
    )
    seedItem(id = "b1", title = "Unrelated", status = Status.CURRENT)

    CollectionPresenter(FakeNavigator(CollectionScreen), repository, scheduler, FakeStore()).test {
      val shelf = awaitState { it.entries.size == 2 }

      for (needle in listOf("Cosmos", "宇宙", "浩瀚", "UCHUU", "space")) {
        shelf.eventSink(CollectionScreen.Event.Query(needle))
        val found = awaitState { it.entries.map { e -> e.id } == listOf("a1") }
        assertEquals("query \"$needle\"", listOf("a1"), found.entries.map { it.id })
        // The stored title stays matchable (AC-65); the row shows the native name first.
        assertEquals("query \"$needle\"", listOf("宇宙"), found.entries.map { it.title })
      }

      shelf.eventSink(CollectionScreen.Event.Query("nothing like this"))
      assertEquals(emptyList<String>(), awaitState { it.entries.isEmpty() }.entries.map { it.id })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The owner's return-to-Collection ghost (review of 2026-12-20): before the library's first
   * emission the shelf is unknown, never the empty state, so no pre-load frame reads as "Nothing on
   * the shelf yet" — and once the first load lands the shelf holds the library's own entries.
   */
  @Test
  fun theShelfIsNotAnEmptyLibraryBeforeItsFirstLoad() = runTest {
    val repository = repository()
    seedItem(id = "a1", title = "Alpha", status = Status.CURRENT)

    CollectionPresenter(FakeNavigator(CollectionScreen), repository, scheduler, FakeStore()).test {
      val first = awaitItem()

      assertTrue(
        "a pre-load frame must not read as the empty state",
        !first.loaded || first.entries.isNotEmpty(),
      )
      awaitState { it.loaded && it.entries.isNotEmpty() }
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-57 and AC-63: a tapped entry opens the item's own screen. */
  @Test
  fun openItemNavigatesToTheItemScreen() = runTest {
    val repository = repository()
    seedItem(id = "a1", title = "Alpha", status = Status.CURRENT)
    val navigator = FakeNavigator(CollectionScreen)

    CollectionPresenter(navigator, repository, scheduler, FakeStore()).test {
      awaitState { it.entries.isNotEmpty() }.eventSink(CollectionScreen.Event.OpenItem("a1"))

      assertEquals(ItemScreen("a1"), navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * US-4: an entry's status changed inline logs through the repository, the way a log action does.
   */
  @Test
  fun aStatusChangeFromTheMenuLogsThroughTheRepository() = runTest {
    val repository = repository()
    seedItem(id = "a1", title = "Alpha", status = Status.CURRENT)

    CollectionPresenter(FakeNavigator(CollectionScreen), repository, scheduler, FakeStore()).test {
      awaitState { it.entries.isNotEmpty() }
        .eventSink(CollectionScreen.Event.SetStatus("a1", Status.PAUSED))

      val paused = awaitState { it.entries.singleOrNull()?.status == Status.PAUSED }

      assertEquals(Status.PAUSED, paused.entries.single().status)
      assertEquals(Status.PAUSED, repository.state().item("a1")!!.status)
      assertEquals(1, scheduler.drains.size)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-66: the Grid/List choice round-trips through the settings store — the toggle writes the
   * store the settings sections write, and a new store over the same file (a cold start) opens on
   * what was chosen. `SettingsStoreTest` proves the key's persistence; this proves the shelf's
   * reads and writes land on it.
   */
  @Test
  fun theViewModeRoundTripsThroughTheSettingsStore() {
    val file = File(folder.root, "collection-view.preferences_pb")
    val firstScope = CoroutineScope(Dispatchers.IO + Job())
    try {
      val store =
        PreferencesSettingsStore(PreferenceDataStoreFactory.create(scope = firstScope) { file })
      runTest {
        CollectionPresenter(FakeNavigator(CollectionScreen), repository(), scheduler, store).test {
          val initial = awaitItem()
          assertEquals(CollectionViewMode.GRID, initial.viewMode)

          initial.eventSink(CollectionScreen.Event.SelectView(CollectionViewMode.LIST))

          // The write lands in the store, not only in the state the shelf drew.
          awaitState { it.viewMode == CollectionViewMode.LIST }
          assertEquals(CollectionViewMode.LIST, store.settings.first().collectionViewMode)
          cancelAndIgnoreRemainingEvents()
        }
      }
    } finally {
      firstScope.coroutineContext[Job]!!.cancelAndJoinBlocking()
    }

    // A cold start: a new store over the same file, opened after the first store is closed.
    val secondScope = CoroutineScope(Dispatchers.IO + Job())
    try {
      val reopened =
        PreferencesSettingsStore(PreferenceDataStoreFactory.create(scope = secondScope) { file })
      runTest {
        CollectionPresenter(FakeNavigator(CollectionScreen), repository(), scheduler, reopened)
          .test {
            // The state starts at the model's default and flips once the stored file is read —
            // unless that read beat the turbine, in which case the first state already holds it.
            val initial = awaitItem()
            if (initial.viewMode != CollectionViewMode.LIST) {
              awaitState { it.viewMode == CollectionViewMode.LIST }
            }
            cancelAndIgnoreRemainingEvents()
          }
      }
    } finally {
      secondScope.coroutineContext[Job]!!.cancelAndJoinBlocking()
    }
  }

  /**
   * AC-92: the sort chosen from the shelf's menu writes the settings store, like the view toggle,
   * so a new store over the same file opens on it.
   */
  @Test
  fun choosingASortOnTheShelfStoresItForTheNextStart() = runTest {
    val repository = repository()
    seedItem(id = "a1", title = "Alpha", status = Status.CURRENT)
    seedItem(id = "b1", title = "Beta", status = Status.CURRENT)
    val store = FakeStore(Settings(sortOrder = SortOrder.LAST_UPDATED))

    CollectionPresenter(FakeNavigator(CollectionScreen), repository, scheduler, store).test {
      val initial = awaitState { it.entries.size == 2 }

      initial.eventSink(CollectionScreen.Event.SelectSort(SortOrder.TITLE))

      val sorted = awaitState { it.sort == SortOrder.TITLE }
      assertEquals(SortOrder.TITLE, sorted.sort)
      assertEquals(listOf("Alpha", "Beta"), sorted.entries.map { it.title })
      assertEquals(SortOrder.TITLE, store.state.value.sortOrder)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-47 and AC-89: the grid size and badge setting are read from the store and written back. */
  @Test
  fun theGridSizeAndProgressBadgesAreReadAndWrittenThroughTheStore() = runTest {
    val repository = repository()
    seedItem(id = "a1", title = "Alpha", status = Status.CURRENT)
    val store = FakeStore(Settings(gridSize = GridSize.LARGE, progressBadges = false))

    CollectionPresenter(FakeNavigator(CollectionScreen), repository, scheduler, store).test {
      val initial = awaitState { it.entries.isNotEmpty() && it.gridSize == GridSize.LARGE }

      assertEquals(GridSize.LARGE, initial.gridSize)
      assertEquals(false, initial.progressBadges)

      initial.eventSink(CollectionScreen.Event.SelectGridSize(GridSize.COMPACT))
      val compact = awaitState { it.gridSize == GridSize.COMPACT }
      assertEquals(GridSize.COMPACT, store.state.value.gridSize)

      compact.eventSink(CollectionScreen.Event.SetProgressBadges(true))
      val badges = awaitState { it.progressBadges }
      assertEquals(true, store.state.value.progressBadges)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-89: *All* leaves completed works out until *Show completed* is tapped, the count says what
   * the tab shows, and the *Completed* tab always shows them.
   */
  @Test
  fun completedWorksAreHiddenInAllUntilShown() = runTest {
    val repository = repository()
    seedItem(id = "a1", title = "Alpha", status = Status.CURRENT)
    seedItem(id = "c1", title = "Gamma", status = Status.COMPLETED)
    seedItem(id = "p1", title = "Paper", status = Status.PLANNING)

    CollectionPresenter(FakeNavigator(CollectionScreen), repository, scheduler, FakeStore()).test {
      val initial = awaitState {
        it.loaded && it.entries.size == 2 && it.counts[CollectionTab.ALL] == 2
      }

      assertEquals(setOf("Alpha", "Paper"), initial.entries.map { it.title }.toSet())
      assertEquals(2, initial.counts[CollectionTab.ALL])
      assertEquals(1, initial.counts[CollectionTab.COMPLETED])
      assertEquals(false, initial.showCompleted)

      initial.eventSink(CollectionScreen.Event.SetShowCompleted(true))
      val shown = awaitState { it.showCompleted && it.entries.size == 3 }
      assertEquals(setOf("Alpha", "Gamma", "Paper"), shown.entries.map { it.title }.toSet())
      assertEquals(3, shown.counts[CollectionTab.ALL])

      shown.eventSink(CollectionScreen.Event.SelectTab(CollectionTab.COMPLETED))
      val completed = awaitState { it.tab == CollectionTab.COMPLETED }
      assertEquals(listOf("Gamma"), completed.entries.map { it.title })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-89: a search in *All* that only matches completed works says they exist and offers to show
   * them, rather than claiming nothing was found.
   */
  @Test
  fun aSearchMatchingOnlyCompletedWorksSaysSoAndOffersToShowThem() = runTest {
    val repository = repository()
    seedItem(id = "c1", title = "Finished Tale", status = Status.COMPLETED)
    seedItem(id = "a1", title = "Alpha", status = Status.CURRENT)

    CollectionPresenter(FakeNavigator(CollectionScreen), repository, scheduler, FakeStore()).test {
      val shelf = awaitState { it.entries.size == 1 }
      shelf.eventSink(CollectionScreen.Event.Query("Finished"))

      val empty = awaitState { it.query == "Finished" && it.entries.isEmpty() }
      assertEquals(1, empty.hiddenCompletedMatches)

      empty.eventSink(CollectionScreen.Event.SetShowCompleted(true))
      val found = awaitState { it.entries.map { e -> e.id } == listOf("c1") }
      assertEquals(0, found.hiddenCompletedMatches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-89 and AC-96: a hidden completed match outside the chosen period is not a hidden completed
   * match for the shelf, and a completed match is still offered while inside the period.
   */
  @Test
  fun hiddenCompletedMatchesFollowTheChosenPeriod() = runTest {
    val repository = repository()
    seedItem(
      id = "c1",
      title = "Lantern Story",
      status = Status.COMPLETED,
      kind = Kind.ANIME,
      releaseDate = ReleaseDate(2019),
    )
    seedItem(
      id = "a1",
      title = "Sea Voyage",
      status = Status.CURRENT,
      kind = Kind.ANIME,
      releaseDate = ReleaseDate(2026),
    )

    CollectionPresenter(FakeNavigator(CollectionScreen), repository, scheduler, FakeStore()).test {
      val initial = awaitState {
        it.loaded && it.entries.map { e -> e.title } == listOf("Sea Voyage")
      }
      initial.eventSink(CollectionScreen.Event.SelectPeriod(PeriodFilter.Year(2026)))
      val period = awaitState { it.period == PeriodFilter.Year(2026) }

      period.eventSink(CollectionScreen.Event.Query("Lantern"))
      val empty = awaitState { it.query == "Lantern" && it.entries.isEmpty() }
      assertEquals(0, empty.hiddenCompletedMatches)
      assertEquals(false, empty.emptyByPeriod)
      assertEquals(true, empty.needsShowCompletedAndClearPeriod)

      // Showing completed alone still finds nothing until the period is cleared too.
      empty.eventSink(CollectionScreen.Event.SetShowCompleted(true))
      val shown = awaitState { it.showCompleted && it.entries.isEmpty() }
      assertEquals(0, shown.hiddenCompletedMatches)
      assertEquals(true, shown.emptyByPeriod)
      assertEquals(false, shown.needsShowCompletedAndClearPeriod)
      shown.eventSink(CollectionScreen.Event.SelectPeriod(null))
      val found = awaitState { it.entries.map { e -> e.title } == listOf("Lantern Story") }
      assertEquals(0, found.hiddenCompletedMatches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-89 and AC-96: a hidden completed match inside the period still offers to show it. */
  @Test
  fun aHiddenCompletedMatchInsideThePeriodStillOffersToShowIt() = runTest {
    val repository = repository()
    seedItem(
      id = "c1",
      title = "Lantern Story",
      status = Status.COMPLETED,
      kind = Kind.ANIME,
      releaseDate = ReleaseDate(2026, 10),
    )
    seedItem(
      id = "a1",
      title = "Sea Voyage",
      status = Status.CURRENT,
      kind = Kind.ANIME,
      releaseDate = ReleaseDate(2026),
    )

    CollectionPresenter(FakeNavigator(CollectionScreen), repository, scheduler, FakeStore()).test {
      val initial = awaitState {
        it.loaded && it.entries.map { e -> e.title } == listOf("Sea Voyage")
      }
      initial.eventSink(CollectionScreen.Event.SelectPeriod(PeriodFilter.Year(2026)))
      val period = awaitState { it.period == PeriodFilter.Year(2026) }
      period.eventSink(CollectionScreen.Event.Query("Lantern"))
      val empty = awaitState { it.query == "Lantern" && it.entries.isEmpty() }

      assertEquals(1, empty.hiddenCompletedMatches)
      assertEquals(false, empty.emptyByPeriod)
      assertEquals(false, empty.needsShowCompletedAndClearPeriod)

      empty.eventSink(CollectionScreen.Event.SetShowCompleted(true))
      val found = awaitState { it.entries.map { e -> e.title } == listOf("Lantern Story") }
      assertEquals(0, found.hiddenCompletedMatches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-65: the search text leaves the tab counts alone; only the kind filter and *All*'s completed
   * rule narrow them.
   */
  @Test
  fun aSearchDoesNotChangeTheTabCounts() = runTest {
    val repository = repository()
    seedItem(id = "a1", title = "Alpha", status = Status.CURRENT)
    seedItem(id = "b1", title = "Beta", status = Status.PLANNING)

    CollectionPresenter(FakeNavigator(CollectionScreen), repository, scheduler, FakeStore()).test {
      val initial = awaitState { it.loaded && it.entries.size == 2 }
      val before = initial.counts
      assertEquals(2, before[CollectionTab.ALL])

      initial.eventSink(CollectionScreen.Event.Query("Alpha"))
      val searched = awaitState { it.query == "Alpha" && it.entries.size == 1 }

      assertEquals(listOf("a1"), searched.entries.map { it.id })
      assertEquals(before, searched.counts)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-96: the period menu offers only the years that exist in the library under the chosen kind,
   * newest first, and *No date* only when some work under that kind carries none.
   */
  @Test
  fun thePeriodMenuOffersOnlyYearsInTheLibraryUnderTheChosenKindNewestFirstAndNoDateWhenSomeHaveNone() =
    runTest {
      val repository = repository()
      seedItem(
        id = "a1",
        title = "Fall Anime",
        status = Status.CURRENT,
        kind = Kind.ANIME,
        releaseDate = ReleaseDate(2026, 10, 5),
      )
      seedItem(
        id = "a2",
        title = "Year Anime",
        status = Status.CURRENT,
        kind = Kind.ANIME,
        releaseDate = ReleaseDate(2026),
      )
      seedItem(
        id = "a3",
        title = "Spring Anime",
        status = Status.CURRENT,
        kind = Kind.ANIME,
        releaseDate = ReleaseDate(2024, 4),
      )
      seedItem(
        id = "m1",
        title = "Manga",
        status = Status.CURRENT,
        kind = Kind.MANGA,
        releaseDate = ReleaseDate(2025, 1),
      )
      seedItem(id = "u1", title = "Undated Anime", status = Status.CURRENT, kind = Kind.ANIME)
      seedItem(id = "b1", title = "Undated Book", status = Status.CURRENT, kind = Kind.BOOK)

      CollectionPresenter(FakeNavigator(CollectionScreen), repository, scheduler, FakeStore())
        .test {
          val all = awaitState { it.loaded && it.entries.size == 6 }
          assertEquals(null, all.period)
          assertEquals(listOf(2026, 2025, 2024), all.years)
          assertEquals(true, all.hasUndated)

          all.eventSink(CollectionScreen.Event.SelectKind(Kind.ANIME))
          val anime = awaitState { it.kind == Kind.ANIME }
          assertEquals(listOf(2026, 2024), anime.years)
          assertEquals(true, anime.hasUndated)

          anime.eventSink(CollectionScreen.Event.SelectKind(Kind.MANGA))
          val manga = awaitState { it.kind == Kind.MANGA && it.entries.size == 1 }
          assertEquals(listOf(2025), manga.years)
          assertEquals(false, manga.hasUndated)
          cancelAndIgnoreRemainingEvents()
        }
    }

  /**
   * AC-96: a year matches every date in it, however partial; a season matches only a date with a
   * month, so a year-only work is found under the year and never under a season.
   */
  @Test
  fun aYearMatchesAnyPartialDateAndASeasonOnlyADateWithAMonth() = runTest {
    val repository = repository()
    seedItem(
      id = "a1",
      title = "Fall Anime",
      status = Status.CURRENT,
      kind = Kind.ANIME,
      releaseDate = ReleaseDate(2026, 10, 5),
    )
    seedItem(
      id = "a2",
      title = "Year Anime",
      status = Status.CURRENT,
      kind = Kind.ANIME,
      releaseDate = ReleaseDate(2026),
    )
    seedItem(
      id = "a3",
      title = "Spring Anime",
      status = Status.CURRENT,
      kind = Kind.ANIME,
      releaseDate = ReleaseDate(2026, 4),
    )

    CollectionPresenter(FakeNavigator(CollectionScreen), repository, scheduler, FakeStore()).test {
      val initial = awaitState { it.entries.size == 3 }
      initial.eventSink(CollectionScreen.Event.SelectPeriod(PeriodFilter.Year(2026)))

      val year = awaitState { it.period == PeriodFilter.Year(2026) }
      assertEquals(setOf("a1", "a2", "a3"), year.entries.map { it.id }.toSet())

      year.eventSink(CollectionScreen.Event.SelectPeriod(PeriodFilter.Year(2026, Season.FALL)))
      val fall = awaitState { it.period == PeriodFilter.Year(2026, Season.FALL) }
      assertEquals(listOf("a1"), fall.entries.map { it.id })

      fall.eventSink(CollectionScreen.Event.SelectPeriod(PeriodFilter.Year(2026, Season.SPRING)))
      val spring = awaitState { it.period == PeriodFilter.Year(2026, Season.SPRING) }
      assertEquals(listOf("a3"), spring.entries.map { it.id })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-96: the period narrows the shelf and the tab counts, *No date* picks undated works, and an
   * empty tab or search left empty by the period says so and offers to clear it.
   */
  @Test
  fun aPeriodNarrowsTheShelfAndCountsAndAnEmptyResultOffersToClearIt() = runTest {
    val repository = repository()
    seedItem(
      id = "a1",
      title = "Fall Anime",
      status = Status.CURRENT,
      kind = Kind.ANIME,
      releaseDate = ReleaseDate(2026, 10, 5),
    )
    seedItem(
      id = "a2",
      title = "Old Anime",
      status = Status.CURRENT,
      kind = Kind.ANIME,
      releaseDate = ReleaseDate(2024, 4),
    )
    seedItem(id = "u1", title = "Undated Anime", status = Status.CURRENT, kind = Kind.ANIME)

    CollectionPresenter(FakeNavigator(CollectionScreen), repository, scheduler, FakeStore()).test {
      val initial = awaitState { it.entries.size == 3 }
      initial.eventSink(CollectionScreen.Event.SelectPeriod(PeriodFilter.Year(2026, Season.FALL)))

      val fall = awaitState { it.period == PeriodFilter.Year(2026, Season.FALL) }
      assertEquals(listOf("a1"), fall.entries.map { it.id })
      assertEquals(1, fall.counts[CollectionTab.ALL])
      assertEquals(1, fall.counts[CollectionTab.CURRENT])
      assertEquals(false, fall.emptyByPeriod)

      // A search left empty by the period says so and offers to clear the period.
      fall.eventSink(CollectionScreen.Event.Query("Old"))
      val empty = awaitState { it.query == "Old" && it.entries.isEmpty() }
      assertEquals(true, empty.emptyByPeriod)

      empty.eventSink(CollectionScreen.Event.SelectPeriod(null))
      val cleared = awaitState { it.period == null && it.query == "Old" }
      assertEquals(listOf("a2"), cleared.entries.map { it.id })
      assertEquals(false, cleared.emptyByPeriod)

      // *No date* selects works with no date at all.
      cleared.eventSink(CollectionScreen.Event.Query(""))
      val searched = awaitState { it.query.isEmpty() }
      searched.eventSink(CollectionScreen.Event.SelectPeriod(PeriodFilter.NoDate))
      val noDate = awaitState { it.period == PeriodFilter.NoDate }
      assertEquals(listOf("u1"), noDate.entries.map { it.id })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-96: leaving *Anime* with a season chosen keeps its year, and the period clears by chip. */
  @Test
  fun leavingAnimeWithASeasonChosenKeepsItsYear() = runTest {
    val repository = repository()
    seedItem(
      id = "a1",
      title = "Fall Anime",
      status = Status.CURRENT,
      kind = Kind.ANIME,
      releaseDate = ReleaseDate(2026, 10, 5),
    )
    seedItem(
      id = "b1",
      title = "Fall Book",
      status = Status.CURRENT,
      kind = Kind.BOOK,
      releaseDate = ReleaseDate(2026),
    )

    CollectionPresenter(FakeNavigator(CollectionScreen), repository, scheduler, FakeStore()).test {
      val initial = awaitState { it.entries.size == 2 }
      assertEquals(null, initial.period)
      initial.eventSink(CollectionScreen.Event.SelectKind(Kind.ANIME))
      val anime = awaitState { it.kind == Kind.ANIME }
      anime.eventSink(CollectionScreen.Event.SelectPeriod(PeriodFilter.Year(2026, Season.FALL)))
      val fall = awaitState { it.period == PeriodFilter.Year(2026, Season.FALL) }

      fall.eventSink(CollectionScreen.Event.SelectKind(Kind.BOOK))
      val book = awaitState { it.kind == Kind.BOOK }
      assertEquals(PeriodFilter.Year(2026), book.period)
      assertEquals(listOf("b1"), book.entries.map { it.id })

      book.eventSink(CollectionScreen.Event.SelectPeriod(null))
      val cleared = awaitState { it.period == null }
      assertEquals(true, cleared.entries.isNotEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** One item row with everything app-owned under the test's control, straight into Room. */
  private suspend fun seedItem(
    id: String,
    title: String,
    status: Status = Status.PLANNING,
    kind: Kind = Kind.ANIME,
    progress: Int = 0,
    titles: Titles = Titles(),
    statusChangedAt: Instant = NOW,
    updatedAt: Instant = statusChangedAt,
    releaseDate: ReleaseDate? = null,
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
            total = null,
            statusChangedAt = statusChangedAt,
            titles = titles.takeIf { it != Titles() },
            updatedAt = updatedAt,
          ),
        ),
      )
    if (releaseDate != null) {
      database
        .hakoDao()
        .insertLinks(
          listOf(
            LinkEntity(
              itemId = id,
              tracker = TrackerId.BANGUMI,
              remoteId = "remote-$id",
              offset = 0,
              missing = false,
              confirmed =
                RemoteEntry(
                  remoteId = "remote-$id",
                  status = status,
                  progress = progress,
                  updatedAt = NOW,
                  releaseDate = releaseDate,
                ),
            ),
          ),
        )
    }
  }

  /** `Job.join` is suspend, and the round-trip's `finally` is not; `runBlocking` bridges it. */
  private fun Job.cancelAndJoinBlocking() {
    cancel()
    runBlocking { join() }
  }
}
