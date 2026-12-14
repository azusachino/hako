package com.azusachino.hako.settings

import androidx.compose.runtime.Composable
import com.azusachino.hako.settings.about.AboutScreen
import com.azusachino.hako.settings.appearance.AppearanceScreen
import com.azusachino.hako.settings.backup.BackupScreen
import com.azusachino.hako.settings.collection.CollectionSettingsScreen
import com.azusachino.hako.settings.sync.SyncSettingsScreen
import com.azusachino.hako.settings.trackers.TrackersScreen
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject

/**
 * AC-46: the index of the six settings sections. The [Navigator] is Circuit's assisted parameter,
 * so each section is pushed onto this tab's own stack and the shell's back stack per tab is what
 * carries it. Source: <https://slackhq.github.io/circuit/navigation/>.
 *
 * AC-46: every section has its own screen — Appearance (AC-44, AC-45), Collection (AC-47 as amended
 * by AC-73), Sync (AC-48), Trackers (AC-49, AC-72), Backup (AC-53) and About (AC-56) — so the
 * [when] is exhaustive and there is no shared placeholder left for a section to fall back to.
 */
@AssistedInject
class SettingsPresenter(@Assisted private val navigator: Navigator) :
  Presenter<SettingsScreen.State> {
  @CircuitInject(SettingsScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): SettingsPresenter
  }

  @Composable
  override fun present(): SettingsScreen.State =
    SettingsScreen.State(
      sections = SettingsSection.entries.toList(),
      eventSink = { event ->
        when (event) {
          is SettingsScreen.Event.Open ->
            navigator.goTo(
              when (event.section) {
                SettingsSection.APPEARANCE -> AppearanceScreen
                SettingsSection.COLLECTION -> CollectionSettingsScreen
                SettingsSection.SYNC -> SyncSettingsScreen
                SettingsSection.TRACKERS -> TrackersScreen
                SettingsSection.BACKUP -> BackupScreen
                SettingsSection.ABOUT -> AboutScreen
              },
            )
        }
      },
    )
}
