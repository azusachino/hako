package com.azusachino.hako.settings.sync

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.sync.PeriodicPullScheduling
import com.azusachino.hako.sync.PullNow
import com.azusachino.hako.sync.SyncScheduler
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * AC-48: the Sync section. Every value is read from [SettingsStore] as a `Flow`, so a write shows
 * on the screen without a restart, and every change is written back through the store's own
 * read-modify-write, so the other sections' keys are untouched.
 *
 * Spec rule 12: the two keys that describe the periodic request — the interval and *Wi-Fi only* —
 * are handed to [PeriodicPullScheduling] after the write, with the stored model rather than the
 * screen's copy, so the request follows the file. *Sync on app open* changes no request: it is the
 * stored answer the app-open trigger has to read, and the Library's start-up pull does not read it
 * yet — that trigger is outside this slice's paths.
 */
@AssistedInject
class SyncSettingsPresenter(
  @Assisted private val navigator: Navigator,
  private val store: SettingsStore,
  private val scheduling: PeriodicPullScheduling,
  private val scheduler: SyncScheduler,
) : Presenter<SyncSettingsScreen.State> {
  @CircuitInject(SyncSettingsScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): SyncSettingsPresenter
  }

  @Composable
  override fun present(): SyncSettingsScreen.State {
    val settings by store.settings.collectAsState(Settings())
    val pullNow by remember { scheduler.pullNow }.collectAsState(PullNow.IDLE)
    val scope = rememberCoroutineScope()

    return SyncSettingsScreen.State(
      interval = settings.syncInterval,
      wifiOnly = settings.wifiOnly,
      syncOnOpen = settings.syncOnOpen,
      pullNow = pullNow,
      eventSink = { event ->
        when (event) {
          is SyncSettingsScreen.Event.SetInterval ->
            scope.launch {
              store.update { it.copy(syncInterval = event.interval) }
              scheduling.apply(store.settings.first())
            }
          is SyncSettingsScreen.Event.SetWifiOnly ->
            scope.launch {
              store.update { it.copy(wifiOnly = event.wifiOnly) }
              scheduling.apply(store.settings.first())
            }
          is SyncSettingsScreen.Event.SetSyncOnOpen ->
            scope.launch { store.update { it.copy(syncOnOpen = event.syncOnOpen) } }
          SyncSettingsScreen.Event.SyncNow -> scheduler.enqueuePullNow()
          SyncSettingsScreen.Event.Back -> navigator.pop()
        }
      },
    )
  }
}
