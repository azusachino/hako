package com.azusachino.hako.settings.sync

import com.azusachino.hako.settings.SyncInterval
import com.azusachino.hako.sync.PullNow
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-48: Settings → Sync — the periodic pull's interval, *Wi-Fi only* and *sync on app open*, read
 * from and written to the settings store. The [State] carries the three values the screen draws and
 * an [Event] per change; spec rule 12 is what turns the interval and the network into WorkManager's
 * request, which [com.azusachino.hako.sync.PeriodicPullScheduling] applies.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object SyncSettingsScreen : Screen {
  data class State(
    /** AC-48: off, 1h, 6h, 12h or 24h; the store's default is 6h. */
    val interval: SyncInterval,
    /** AC-48: the pull waits for an unmetered network. */
    val wifiOnly: Boolean,
    /** AC-48: one pull when the app opens, which is on by default. */
    val syncOnOpen: Boolean,
    /** AC-48: what *Sync now* shows; the row is disabled until the pull ends. */
    val pullNow: PullNow = PullNow.IDLE,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  sealed interface Event : CircuitUiEvent {
    /** AC-48: the periodic pull's repeat interval, or `off`, which cancels the request. */
    data class SetInterval(val interval: SyncInterval) : Event

    /** AC-48: narrow the request's network constraint to an unmetered one, or stop doing so. */
    data class SetWifiOnly(val wifiOnly: Boolean) : Event

    /** AC-48: whether the app-open pull runs. */
    data class SetSyncOnOpen(val syncOnOpen: Boolean) : Event

    /** AC-48: one pull and drain now, which goes on when the page is left. */
    data object SyncNow : Event

    data object Back : Event
  }
}
