package com.azusachino.hako.settings.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.launch

/**
 * AC-47: the Library section. Every value is read from [SettingsStore] as a `Flow`, so a write
 * shows on this screen and on the Library without a restart, and every change is one write through
 * the store's read-modify-write, so the other sections' keys are untouched and a change survives
 * one.
 */
@AssistedInject
class LibrarySettingsPresenter(
  @Assisted private val navigator: Navigator,
  private val store: SettingsStore,
) : Presenter<LibrarySettingsScreen.State> {
  @CircuitInject(LibrarySettingsScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): LibrarySettingsPresenter
  }

  @Composable
  override fun present(): LibrarySettingsScreen.State {
    val settings by store.settings.collectAsState(Settings())
    val scope = rememberCoroutineScope()

    return LibrarySettingsScreen.State(
      gridSize = settings.gridSize,
      libraryTab = settings.libraryTab,
      sortOrder = settings.sortOrder,
      progressBadges = settings.progressBadges,
      eventSink = { event ->
        when (event) {
          is LibrarySettingsScreen.Event.SetGridSize ->
            scope.launch { store.update { it.copy(gridSize = event.gridSize) } }
          is LibrarySettingsScreen.Event.SetLibraryTab ->
            scope.launch { store.update { it.copy(libraryTab = event.libraryTab) } }
          is LibrarySettingsScreen.Event.SetSortOrder ->
            scope.launch { store.update { it.copy(sortOrder = event.sortOrder) } }
          is LibrarySettingsScreen.Event.SetProgressBadges ->
            scope.launch { store.update { it.copy(progressBadges = event.progressBadges) } }
          LibrarySettingsScreen.Event.Back -> navigator.pop()
        }
      },
    )
  }
}
