package com.azusachino.hako.settings

import com.azusachino.hako.settings.collection.CollectionSettingsPresenter
import com.azusachino.hako.settings.collection.CollectionSettingsScreen
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-73 from the screen's side: the values the store holds are what the screen draws, each change
 * is one write through the store's read-modify-write, and a stored value is what a later instance
 * of the screen — a restart — draws. `All` is selectable as the tab the Collection opens on, and
 * the Grid/List view is persisted beside it. The Collection's own read of the same `Flow` is
 * `CollectionPresenterTest`'s.
 */
@RunWith(RobolectricTestRunner::class)
class CollectionSettingsPresenterTest {
  /** A [SettingsStore] in memory: the section's reads and writes, with no DataStore file. */
  private class FakeStore(initial: Settings = Settings()) : SettingsStore {
    val state = MutableStateFlow(initial)

    override val settings: Flow<Settings> = state

    override suspend fun update(transform: (Settings) -> Settings) {
      state.value = transform(state.value)
    }
  }

  private fun presenter(store: SettingsStore = FakeStore()) =
    CollectionSettingsPresenter(FakeNavigator(CollectionSettingsScreen), store)

  private suspend fun CircuitReceiveTurbine<CollectionSettingsScreen.State>.awaitState(
    predicate: (CollectionSettingsScreen.State) -> Boolean,
  ): CollectionSettingsScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  /** AC-73: the screen shows what the store holds, not the defaults the model declares. */
  @Test
  fun theScreenShowsTheStoredSettings() = runTest {
    val stored =
      Settings(
        collectionTab = CollectionTab.PLANNING,
        collectionViewMode = CollectionViewMode.LIST,
        gridSize = GridSize.LARGE,
        sortOrder = SortOrder.TITLE,
        progressBadges = false,
      )

    presenter(FakeStore(stored)).test {
      val state = awaitState { it.gridSize == GridSize.LARGE }

      assertEquals(CollectionTab.PLANNING, state.collectionTab)
      assertEquals(CollectionViewMode.LIST, state.viewMode)
      assertEquals(GridSize.LARGE, state.gridSize)
      assertEquals(SortOrder.TITLE, state.sortOrder)
      assertEquals(false, state.progressBadges)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-73: `All` is selectable as the tab the Collection opens on, under its own key. */
  @Test
  fun choosingAllStoresItAsTheOpeningTab() = runTest {
    val store = FakeStore(Settings(collectionTab = CollectionTab.COMPLETED))

    presenter(store).test {
      awaitItem().eventSink(CollectionSettingsScreen.Event.SetCollectionTab(CollectionTab.ALL))

      val state = awaitState { it.collectionTab == CollectionTab.ALL }

      assertEquals(CollectionTab.ALL, state.collectionTab)
      assertEquals(CollectionTab.ALL, store.state.value.collectionTab)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-73: any of the six tabs is stored under its own key and drawn back. */
  @Test
  fun choosingAnOpeningTabStoresIt() = runTest {
    val store = FakeStore()

    presenter(store).test {
      awaitItem()
        .eventSink(
          CollectionSettingsScreen.Event.SetCollectionTab(CollectionTab.COMPLETED),
        )

      val state = awaitState { it.collectionTab == CollectionTab.COMPLETED }

      assertEquals(CollectionTab.COMPLETED, state.collectionTab)
      assertEquals(CollectionTab.COMPLETED, store.state.value.collectionTab)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-73: the Grid/List view is stored under its own key and drawn back, both ways. */
  @Test
  fun choosingTheViewModeStoresIt() = runTest {
    val store = FakeStore()

    presenter(store).test {
      awaitItem().eventSink(CollectionSettingsScreen.Event.SetViewMode(CollectionViewMode.LIST))

      val listed = awaitState { it.viewMode == CollectionViewMode.LIST }
      assertEquals(CollectionViewMode.LIST, listed.viewMode)
      assertEquals(CollectionViewMode.LIST, store.state.value.collectionViewMode)

      listed.eventSink(CollectionSettingsScreen.Event.SetViewMode(CollectionViewMode.GRID))

      val gridded = awaitState { it.viewMode == CollectionViewMode.GRID }
      assertEquals(CollectionViewMode.GRID, gridded.viewMode)
      assertEquals(CollectionViewMode.GRID, store.state.value.collectionViewMode)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-73: the view a screen instance stores is what a fresh one — a restart — draws. */
  @Test
  fun aStoredViewModeSurvivesARestart() = runTest {
    val store = FakeStore()

    presenter(store).test {
      awaitItem().eventSink(CollectionSettingsScreen.Event.SetViewMode(CollectionViewMode.LIST))
      awaitState { it.viewMode == CollectionViewMode.LIST }
      cancelAndIgnoreRemainingEvents()
    }

    // The restart: a new presenter over the same file draws the stored value, not the default.
    presenter(store).test {
      assertEquals(
        CollectionViewMode.LIST,
        awaitState { it.viewMode == CollectionViewMode.LIST }.viewMode,
      )
      cancelAndIgnoreRemainingEvents()
    }

    assertEquals(CollectionViewMode.LIST, store.settings.first().collectionViewMode)
  }

  /** AC-47: the grid size is stored under its own key and drawn back. */
  @Test
  fun choosingAGridSizeStoresIt() = runTest {
    val store = FakeStore()

    presenter(store).test {
      awaitItem().eventSink(CollectionSettingsScreen.Event.SetGridSize(GridSize.COMPACT))

      assertEquals(GridSize.COMPACT, awaitState { it.gridSize == GridSize.COMPACT }.gridSize)
      assertEquals(GridSize.COMPACT, store.state.value.gridSize)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-47: the sort order is stored under its own key and drawn back. */
  @Test
  fun choosingASortOrderStoresIt() = runTest {
    val store = FakeStore()

    presenter(store).test {
      awaitItem().eventSink(CollectionSettingsScreen.Event.SetSortOrder(SortOrder.PROGRESS))

      val state = awaitState { it.sortOrder == SortOrder.PROGRESS }

      assertEquals(SortOrder.PROGRESS, state.sortOrder)
      assertEquals(SortOrder.PROGRESS, store.state.value.sortOrder)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-47: progress badges are stored, and off is a value rather than an absent key. */
  @Test
  fun turningProgressBadgesOffStoresIt() = runTest {
    val store = FakeStore()

    presenter(store).test {
      awaitItem().eventSink(CollectionSettingsScreen.Event.SetProgressBadges(false))

      assertEquals(false, awaitState { !it.progressBadges }.progressBadges)
      assertEquals(false, store.state.value.progressBadges)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-46 and AC-73: the settings index opens this section's own screen for Collection. */
  @Test
  fun theIndexOpensTheCollectionScreen() = runTest {
    val navigator = FakeNavigator(SettingsScreen)

    SettingsPresenter(navigator).test {
      awaitItem().eventSink(SettingsScreen.Event.Open(SettingsSection.COLLECTION))

      assertEquals(CollectionSettingsScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-46's back arrow: the section returns to the settings index. */
  @Test
  fun backPopsTheSection() = runTest {
    val navigator = FakeNavigator(CollectionSettingsScreen)

    CollectionSettingsPresenter(navigator, FakeStore()).test {
      awaitItem().eventSink(CollectionSettingsScreen.Event.Back)

      navigator.awaitPop()
      cancelAndIgnoreRemainingEvents()
    }
  }
}
