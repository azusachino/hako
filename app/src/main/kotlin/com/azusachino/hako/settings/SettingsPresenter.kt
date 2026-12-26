package com.azusachino.hako.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.azusachino.hako.BuildConfig
import com.azusachino.hako.accounts.AccountSignIn
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.settings.about.AboutScreen
import com.azusachino.hako.settings.appearance.AppearanceScreen
import com.azusachino.hako.settings.appearance.label
import com.azusachino.hako.settings.backup.BackupScreen
import com.azusachino.hako.settings.backup.auto.AutoBackupResult
import com.azusachino.hako.settings.backup.auto.AutoBackupResultStore
import com.azusachino.hako.settings.backup.autoBackupLabel
import com.azusachino.hako.settings.sync.SyncSettingsScreen
import com.azusachino.hako.settings.sync.title
import com.azusachino.hako.settings.trackers.TrackersScreen
import com.azusachino.hako.ui.theme.ThemePresets
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject

/**
 * AC-46 and AC-92: the index of the five settings sections, grouped Display, Sync and App. The
 * [Navigator] is Circuit's assisted parameter, so each section is pushed onto this tab's own stack
 * and the shell's back stack per tab is what carries it. Source:
 * <https://slackhq.github.io/circuit/navigation/>.
 *
 * Every row carries the current value in place of a fixed description: the theme mode and color,
 * how many trackers are signed in (read from the stored tokens, never a network call and never an
 * account name), the sync interval and network, the automatic backup's schedule with any failure,
 * and the version. The values are read as `Flow`s where the store is one, so a change reaches the
 * index without a restart; the stored sign-ins are re-read on [AccountSignIn.changes] the way
 * [com.azusachino.hako.shell.ShellPresenter] does, never inside the composition.
 */
@AssistedInject
class SettingsPresenter(
  @Assisted private val navigator: Navigator,
  private val settingsStore: SettingsStore,
  private val tokenStore: TokenStore,
  private val results: AutoBackupResultStore,
  private val accountSignIn: AccountSignIn,
) : Presenter<SettingsScreen.State> {
  @CircuitInject(SettingsScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): SettingsPresenter
  }

  @Composable
  override fun present(): SettingsScreen.State {
    val settings by settingsStore.settings.collectAsState(Settings())
    val result by results.result.collectAsState(AutoBackupResult())
    // The stored sign-ins live in [TokenStore], a plain file store with no flow: re-read it when
    // [AccountSignIn.changes] bumps, as the shell does, rather than on every recomposition.
    val signInChanges by accountSignIn.changes.collectAsState()
    var signedIn by remember { mutableStateOf(0) }
    LaunchedEffect(signInChanges) { signedIn = tokenStore.all().keys.size }
    val values =
      mapOf(
        SettingsSection.APPEARANCE to appearanceValue(settings),
        SettingsSection.TRACKERS to "$signedIn of ${TrackerId.entries.size} signed in",
        SettingsSection.SYNC to syncValue(settings),
        SettingsSection.BACKUP to backupValue(settings, result),
        SettingsSection.ABOUT to BuildConfig.VERSION_NAME,
      )
    val groups =
      SettingsGroup.entries.map { group ->
        SettingsScreen.Group(
          title = group.title,
          rows =
            SettingsSection.entries
              .filter { it.group == group }
              .map { section ->
                SettingsScreen.Row(section, section.title, values.getValue(section))
              },
        )
      }
    return SettingsScreen.State(
      groups = groups,
      eventSink = { event ->
        when (event) {
          is SettingsScreen.Event.Open ->
            navigator.goTo(
              when (event.section) {
                SettingsSection.APPEARANCE -> AppearanceScreen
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
}

/**
 * AC-92: the theme mode and color, in the pages' own words (`System · Dynamic` or a preset name).
 */
internal fun appearanceValue(settings: Settings): String {
  val color = if (settings.dynamicColor) "Dynamic" else ThemePresets.byId(settings.themePreset).name
  return "${settings.themeMode.label} · $color"
}

/** AC-92: the periodic pull's interval and network, in the Sync page's own words. */
internal fun syncValue(settings: Settings): String =
  "${settings.syncInterval.title()} · ${if (settings.wifiOnly) "Wi-Fi only" else "Any network"}"

/**
 * AC-92: the automatic backup's schedule and, when the last run failed, its reason as the Backup
 * row states it.
 */
internal fun backupValue(settings: Settings, result: AutoBackupResult): String {
  val schedule = autoBackupLabel(settings.autoBackup)
  val failure = result.failure ?: return schedule
  return "$schedule · Last run failed: $failure"
}
