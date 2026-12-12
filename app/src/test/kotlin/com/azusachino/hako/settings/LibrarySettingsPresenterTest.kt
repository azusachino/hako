package com.azusachino.hako.settings

import com.azusachino.hako.settings.library.LibrarySettingsPresenter
import com.azusachino.hako.settings.library.LibrarySettingsScreen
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
 * AC-47 from the screen's side: the four values the store holds are what the screen draws, each
 * change is one write through the store's read-modify-write, and a stored value is what a later
 * instance of the screen — a restart — draws. The Library's own read of the same `Flow` is
 * `HomePresenterTest`'s.
 */
@RunWith(RobolectricTestRunner::class)
class LibrarySettingsPresenterTest {
  /** A [SettingsStore] in memory: the section's reads and writes, with no DataStore file. */
  private class FakeStore(initial: Settings = Settings()) : SettingsStore {
    val state = MutableStateFlow(initial)

    override val settings: Flow<Settings> = state

    override suspend fun update(transform: (Settings) -> Settings) {
      state.value = transform(state.value)
    }
  }

  private fun presenter(store: SettingsStore = FakeStore()) =
    LibrarySettingsPresenter(FakeNavigator(LibrarySettingsScreen), store)

  private suspend fun CircuitReceiveTurbine<LibrarySettingsScreen.State>.awaitState(
    predicate: (LibrarySettingsScreen.State) -> Boolean,
  ): LibrarySettingsScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  /** AC-47: the screen shows what the store holds, not the defaults the model declares. */
  @Test
  fun theScreenShowsTheStoredSettings() = runTest {
    val stored =
      Settings(
        gridSize = GridSize.LARGE,
        libraryTab = LibraryTab.PLANNING,
        sortOrder = SortOrder.TITLE,
        progressBadges = false,
      )

    presenter(FakeStore(stored)).test {
      val state = awaitState { it.gridSize == GridSize.LARGE }

      assertEquals(GridSize.LARGE, state.gridSize)
      assertEquals(LibraryTab.PLANNING, state.libraryTab)
      assertEquals(SortOrder.TITLE, state.sortOrder)
      assertEquals(false, state.progressBadges)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-47: the grid size is stored under its own key and drawn back. */
  @Test
  fun choosingAGridSizeStoresIt() = runTest {
    val store = FakeStore()

    presenter(store).test {
      awaitItem().eventSink(LibrarySettingsScreen.Event.SetGridSize(GridSize.COMPACT))

      assertEquals(GridSize.COMPACT, awaitState { it.gridSize == GridSize.COMPACT }.gridSize)
      assertEquals(GridSize.COMPACT, store.state.value.gridSize)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-47: the opening tab is stored under its own key and drawn back. */
  @Test
  fun choosingTheOpeningTabStoresIt() = runTest {
    val store = FakeStore()

    presenter(store).test {
      awaitItem().eventSink(LibrarySettingsScreen.Event.SetLibraryTab(LibraryTab.COMPLETED))

      val state = awaitState { it.libraryTab == LibraryTab.COMPLETED }

      assertEquals(LibraryTab.COMPLETED, state.libraryTab)
      assertEquals(LibraryTab.COMPLETED, store.state.value.libraryTab)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-47: the sort order is stored under its own key and drawn back. */
  @Test
  fun choosingASortOrderStoresIt() = runTest {
    val store = FakeStore()

    presenter(store).test {
      awaitItem().eventSink(LibrarySettingsScreen.Event.SetSortOrder(SortOrder.PROGRESS))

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
      awaitItem().eventSink(LibrarySettingsScreen.Event.SetProgressBadges(false))

      assertEquals(false, awaitState { !it.progressBadges }.progressBadges)
      assertEquals(false, store.state.value.progressBadges)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-47: a change written by one screen is what a second instance draws, which is the restart the
   * setting has to survive. No screen state is carried between the two: the store is the only home.
   */
  @Test
  fun aStoredChoiceSurvivesARestart() = runTest {
    val store = FakeStore()

    presenter(store).test {
      awaitItem().eventSink(LibrarySettingsScreen.Event.SetGridSize(GridSize.LARGE))
      awaitState { it.gridSize == GridSize.LARGE }
      cancelAndIgnoreRemainingEvents()
    }

    // The restart: a new presenter over the same file draws the stored value, not the default.
    presenter(store).test {
      assertEquals(GridSize.LARGE, awaitState { it.gridSize == GridSize.LARGE }.gridSize)
      cancelAndIgnoreRemainingEvents()
    }

    assertEquals(GridSize.LARGE, store.settings.first().gridSize)
  }

  /** AC-46 and AC-47: the settings index opens this section's own screen for Library. */
  @Test
  fun theIndexOpensTheLibraryScreen() = runTest {
    val navigator = FakeNavigator(SettingsScreen)

    SettingsPresenter(navigator).test {
      awaitItem().eventSink(SettingsScreen.Event.Open(SettingsSection.LIBRARY))

      assertEquals(LibrarySettingsScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-46's back arrow: the section returns to the settings index. */
  @Test
  fun backPopsTheSection() = runTest {
    val navigator = FakeNavigator(LibrarySettingsScreen)

    LibrarySettingsPresenter(navigator, FakeStore()).test {
      awaitItem().eventSink(LibrarySettingsScreen.Event.Back)

      navigator.awaitPop()
      cancelAndIgnoreRemainingEvents()
    }
  }
}
