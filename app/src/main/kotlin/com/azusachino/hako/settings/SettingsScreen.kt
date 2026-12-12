package com.azusachino.hako.settings

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-46: the fourth tab, and the index of the six sections the settings slices fill in. Each row is
 * a route of its own, so a section is one screen a slice owns rather than a scrolling page every
 * slice edits.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object SettingsScreen : Screen {
  data class State(
    /** AC-46: the six sections, in the order the index draws them. */
    val sections: List<SettingsSection>,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  sealed interface Event : CircuitUiEvent {
    /** AC-46: one section was tapped; the section's own screen goes on this tab's stack. */
    data class Open(val section: SettingsSection) : Event
  }
}

/**
 * AC-46: the six sections, with the title each screen carries and the one line the index shows.
 * They are the spec's sections in the owner's order — Appearance, Library, Sync, Trackers, Backup
 * and About — and the enum is serialized into the screen, so a restored stack names a section.
 */
@Serializable
enum class SettingsSection(val title: String, val summary: String) {
  APPEARANCE("Appearance", "Theme preset, light or dark, and Pure black"),
  LIBRARY("Library", "Grid size, opening tab, sort order and progress badges"),
  SYNC("Sync", "How often hako pulls, and on which network"),
  TRACKERS("Trackers", "Sign in, sign out and import a collection"),
  BACKUP("Backup", "Create a backup file, restore one, and automatic backups"),
  ABOUT("About", "Version, license and the source repository"),
}

/**
 * AC-46: one section's screen. The section is a parameter rather than six screen types because
 * every section is the same placeholder until the slice that owns it mounts its own content here;
 * completion and cancel still return to the index.
 *
 * AC-1 to AC-4 and AC-19 to AC-21 stay reachable from Trackers: it opens the existing Accounts
 * screen and the existing import, which moved out of the removed Me tab.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data class SettingsSectionScreen(val section: SettingsSection) : Screen {
  data class State(
    val section: SettingsSection,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  sealed interface Event : CircuitUiEvent {
    data object Back : Event

    /** AC-1 to AC-4: the accounts screen, where each tracker is signed in or out. */
    data object OpenAccounts : Event

    /** AC-19 to AC-21: import the owner's Bangumi collection. */
    data object OpenImport : Event
  }
}
