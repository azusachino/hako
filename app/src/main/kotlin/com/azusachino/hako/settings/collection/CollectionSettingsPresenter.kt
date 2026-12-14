package com.azusachino.hako.settings.collection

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
 * AC-73: the Collection section. Every value is read from [SettingsStore] as a `Flow`, so a write
 * shows on this screen and on the Collection without a restart, and every change is one write
 * through the store's read-modify-write, so the other sections' keys are untouched and a change
 * survives one. `All` is selectable as the tab the Collection opens on, and the Grid/List view is
 * persisted beside it.
 */
@AssistedInject
class CollectionSettingsPresenter(
  @Assisted private val navigator: Navigator,
  private val store: SettingsStore,
) : Presenter<CollectionSettingsScreen.State> {
  @CircuitInject(CollectionSettingsScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): CollectionSettingsPresenter
  }

  @Composable
  override fun present(): CollectionSettingsScreen.State {
    val settings by store.settings.collectAsState(Settings())
    val scope = rememberCoroutineScope()

    return CollectionSettingsScreen.State(
      collectionTab = settings.collectionTab,
      viewMode = settings.collectionViewMode,
      gridSize = settings.gridSize,
      sortOrder = settings.sortOrder,
      progressBadges = settings.progressBadges,
      eventSink = { event ->
        when (event) {
          is CollectionSettingsScreen.Event.SetCollectionTab ->
            scope.launch { store.update { it.copy(collectionTab = event.collectionTab) } }
          is CollectionSettingsScreen.Event.SetViewMode ->
            scope.launch { store.update { it.copy(collectionViewMode = event.viewMode) } }
          is CollectionSettingsScreen.Event.SetGridSize ->
            scope.launch { store.update { it.copy(gridSize = event.gridSize) } }
          is CollectionSettingsScreen.Event.SetSortOrder ->
            scope.launch { store.update { it.copy(sortOrder = event.sortOrder) } }
          is CollectionSettingsScreen.Event.SetProgressBadges ->
            scope.launch { store.update { it.copy(progressBadges = event.progressBadges) } }
          CollectionSettingsScreen.Event.Back -> navigator.pop()
        }
      },
    )
  }
}
