package com.azusachino.hako.settings

import androidx.compose.runtime.Composable
import com.azusachino.hako.accounts.AccountsScreen
import com.azusachino.hako.importer.ImportScreen
import com.azusachino.hako.settings.about.AboutScreen
import com.azusachino.hako.settings.appearance.AppearanceScreen
import com.azusachino.hako.settings.backup.BackupScreen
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
          // AC-46, AC-48, AC-56, AC-49 and AC-53: Appearance, Sync, About, Trackers and Backup are
          // built, so their rows open their own screens; every other section still opens the
          // placeholder its own slice replaces.
          is SettingsScreen.Event.Open ->
            navigator.goTo(
              when (event.section) {
                SettingsSection.APPEARANCE -> AppearanceScreen
                SettingsSection.SYNC -> SyncSettingsScreen
                SettingsSection.TRACKERS -> TrackersScreen
                SettingsSection.BACKUP -> BackupScreen
                SettingsSection.ABOUT -> AboutScreen
                else -> SettingsSectionScreen(event.section)
              },
            )
        }
      },
    )
}

/**
 * AC-46: one section's screen, and the routes that were already built staying reachable from it.
 * The section's own content is the slice that owns it; until then the screen is the placeholder its
 * Ui draws. AC-48's Sync section and AC-56's About section are their own screens, so the index
 * opens [SyncSettingsScreen] and [AboutScreen] for them.
 *
 * AC-49: the index now routes Trackers to its own `TrackersScreen`, which is where the trackers'
 * rows live, so this screen's Trackers rows are the ones a later slice removes: slice 27 replaces
 * the import entry, and the accounts row with it.
 */
@AssistedInject
class SettingsSectionPresenter(
  @Assisted private val navigator: Navigator,
  @Assisted private val screen: SettingsSectionScreen,
) : Presenter<SettingsSectionScreen.State> {
  @CircuitInject(SettingsSectionScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(
      @Assisted navigator: Navigator,
      @Assisted screen: SettingsSectionScreen,
    ): SettingsSectionPresenter
  }

  @Composable
  override fun present(): SettingsSectionScreen.State =
    SettingsSectionScreen.State(
      section = screen.section,
      eventSink = { event ->
        when (event) {
          SettingsSectionScreen.Event.Back -> navigator.pop()
          SettingsSectionScreen.Event.OpenAccounts -> navigator.goTo(AccountsScreen)
          SettingsSectionScreen.Event.OpenImport -> navigator.goTo(ImportScreen)
        }
      },
    )
}
