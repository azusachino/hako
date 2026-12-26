package com.azusachino.hako.settings.appearance

import androidx.compose.ui.graphics.Color
import com.azusachino.hako.settings.CollectionTab
import com.azusachino.hako.settings.ThemeMode
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-44 and AC-45: Settings → Appearance. The preset grid, Dynamic (wallpaper) under it where the
 * device offers it, the Light/Dark/System mode and the Pure black toggle. Every choice is written
 * through [com.azusachino.hako.settings.SettingsStore] and read back as a `Flow`, so the app
 * redraws in the new scheme without a restart.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object AppearanceScreen : Screen {
  data class State(
    /** AC-44: one card per preset, in the picker's order. */
    val presets: List<Preset>,
    /** AC-44: the stored preset's id. */
    val chosenPresetId: String,
    /** AC-44: whether Dynamic (wallpaper) is the choice. */
    val dynamic: Boolean,
    /** AC-44: Dynamic is offered, which it is on Android 12 and later only. */
    val dynamicAvailable: Boolean,
    /** AC-45: the chosen mode. */
    val mode: ThemeMode,
    /** AC-45: whether the dark surfaces are drawn as `#000000`. */
    val pureBlack: Boolean,
    /** AC-92: the tab the Collection opens on, moved here from the retired Collection section. */
    val collectionTab: CollectionTab,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState {
    /**
     * AC-44: one preset's swatch card — its name, and the color its light and its dark scheme lead
     * with, so the card shows both variants without drawing either one twice.
     */
    data class Preset(val id: String, val name: String, val light: Color, val dark: Color)
  }

  sealed interface Event : CircuitUiEvent {
    /** AC-44: a card was tapped, which also turns Dynamic off. */
    data class ChoosePreset(val id: String) : Event

    /** AC-44: Dynamic (wallpaper) was tapped. */
    data object ChooseDynamic : Event

    /** AC-45: Light, Dark or System was tapped. */
    data class ChooseMode(val mode: ThemeMode) : Event

    /** AC-45: the Pure black toggle was flipped. */
    data class SetPureBlack(val on: Boolean) : Event

    /** AC-92: the tab the Collection opens on. */
    data class SetCollectionTab(val collectionTab: CollectionTab) : Event

    data object Back : Event
  }
}
