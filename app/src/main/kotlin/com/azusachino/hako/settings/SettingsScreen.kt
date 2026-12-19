package com.azusachino.hako.settings

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-46: the root of AC-57's Settings tab, and the index of the six sections the settings slices
 * fill in. Each row is a route of its own, so a section is one screen a slice owns rather than a
 * scrolling page every slice edits; every section now has its own screen, so nothing here is a
 * placeholder. A section opens on this tab's own stack, with its title and back arrow (the shell's
 * top bar titles this root, so the index draws no bar of its own).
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
 * They are the spec's sections in the owner's order — Appearance, Collection, Sync, Trackers,
 * Backup and About — and the enum is serialized into the screen, so a restored stack names a
 * section. AC-73: the Library section is renamed Collection.
 */
@Serializable
enum class SettingsSection(val title: String, val summary: String) {
  APPEARANCE("Appearance", "Theme preset, light or dark, and Pure black"),
  COLLECTION("Collection", "Grid size, view, opening tab, sort order and progress badges"),
  SYNC("Sync", "How often hako pulls, and on which network"),
  TRACKERS("Trackers", "Sign in, sign out and import a collection"),
  BACKUP("Backup", "Create a backup file, restore one, and automatic backups"),
  ABOUT("About", "Version, license and the source repository"),
}
