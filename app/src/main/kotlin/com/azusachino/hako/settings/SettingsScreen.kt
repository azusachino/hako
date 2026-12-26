package com.azusachino.hako.settings

import androidx.annotation.DrawableRes
import com.azusachino.hako.R
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-46 and AC-92: the root of AC-57's Settings tab, a short grouped page of three groups — Display
 * (Appearance), Sync (Trackers, then Sync) and App (Backup, About) — each row showing the current
 * value and opening its own screen. The Collection section is gone (AC-92): its display options
 * live on Collection and its opening tab on Appearance. A section opens on this tab's own stack,
 * with its title and back arrow (the shell's top bar titles this root, so the index draws no bar of
 * its own).
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object SettingsScreen : Screen {
  data class State(
    /** AC-92: the three groups in the order the index draws them. */
    val groups: List<Group>,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /** AC-92: one group's header over one `TonalCard` of rows. */
  data class Group(val title: String, val rows: List<Row>)

  /** AC-92: one section row, its current value in place of a fixed description. */
  data class Row(val section: SettingsSection, val title: String, val value: String)

  sealed interface Event : CircuitUiEvent {
    /** AC-46: one section was tapped; the section's own screen goes on this tab's stack. */
    data class Open(val section: SettingsSection) : Event
  }
}

/** AC-92: the three headers the index draws, in order. */
@Serializable
enum class SettingsGroup(val title: String) {
  DISPLAY("Display"),
  SYNC("Sync"),
  APP("App"),
}

/**
 * AC-46 and AC-92: the five sections — Appearance, Trackers, Sync, Backup and About — with the
 * title each screen carries, the group it sits in and the Material glyph its row leads with. The
 * enum is serialized into the screen, so a restored stack names a section. [icon] is the app's own
 * vector drawable; it is decorative, since the row's title says what it is.
 */
@Serializable
enum class SettingsSection(
  val title: String,
  val group: SettingsGroup,
  @field:DrawableRes val icon: Int,
) {
  APPEARANCE("Appearance", SettingsGroup.DISPLAY, R.drawable.ic_nav_palette),
  TRACKERS("Trackers", SettingsGroup.SYNC, R.drawable.ic_nav_link),
  SYNC("Sync", SettingsGroup.SYNC, R.drawable.ic_nav_sync),
  BACKUP("Backup", SettingsGroup.APP, R.drawable.ic_nav_cloud_upload),
  ABOUT("About", SettingsGroup.APP, R.drawable.ic_nav_info),
}
