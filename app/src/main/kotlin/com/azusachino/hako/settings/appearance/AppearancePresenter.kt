package com.azusachino.hako.settings.appearance

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.ui.theme.ThemePreset
import com.azusachino.hako.ui.theme.ThemePresets
import com.azusachino.hako.ui.theme.dynamicColorAvailable
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.launch

/**
 * AC-44 and AC-45's presenter. Every event is one write to its own key, so a change reaches the
 * theme — which collects the same `Flow` — while this screen is still open. The [Navigator] is
 * Circuit's and arrives as an assisted parameter, as every other screen's does. Sources:
 * <https://zacsweers.github.io/metro/latest/circuit/> and
 * <https://developer.android.com/topic/libraries/architecture/datastore>.
 */
@AssistedInject
class AppearancePresenter(
  @Assisted private val navigator: Navigator,
  private val settingsStore: SettingsStore,
) : Presenter<AppearanceScreen.State> {
  @CircuitInject(AppearanceScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): AppearancePresenter
  }

  @Composable
  override fun present(): AppearanceScreen.State {
    val settings by settingsStore.settings.collectAsState(Settings())
    val scope = rememberCoroutineScope()
    return AppearanceScreen.State(
      presets = ThemePresets.all.map(::swatch),
      chosenPresetId = ThemePresets.byId(settings.themePreset).id,
      dynamic = settings.dynamicColor,
      dynamicAvailable = dynamicColorAvailable(),
      mode = settings.themeMode,
      pureBlack = settings.pureBlack,
      collectionTab = settings.collectionTab,
      eventSink = { event ->
        when (event) {
          // AC-44: a preset and Dynamic are one choice, so picking a card turns Dynamic off.
          is AppearanceScreen.Event.ChoosePreset ->
            scope.launch {
              settingsStore.update { it.copy(themePreset = event.id, dynamicColor = false) }
            }
          AppearanceScreen.Event.ChooseDynamic ->
            scope.launch { settingsStore.update { it.copy(dynamicColor = true) } }
          is AppearanceScreen.Event.ChooseMode ->
            scope.launch { settingsStore.update { it.copy(themeMode = event.mode) } }
          is AppearanceScreen.Event.SetPureBlack ->
            scope.launch { settingsStore.update { it.copy(pureBlack = event.on) } }
          // AC-92: the Collection's opening tab lives here now, under its own stored key.
          is AppearanceScreen.Event.SetCollectionTab ->
            scope.launch {
              settingsStore.update { it.copy(collectionTab = event.collectionTab) }
            }
          AppearanceScreen.Event.Back -> navigator.pop()
        }
      },
    )
  }

  /**
   * AC-44: the card's two colors are the variants' primaries, which is what the preset leads with.
   */
  private fun swatch(preset: ThemePreset) =
    AppearanceScreen.State.Preset(
      id = preset.id,
      name = preset.name,
      light = preset.light.primary,
      dark = preset.dark.primary,
    )
}
