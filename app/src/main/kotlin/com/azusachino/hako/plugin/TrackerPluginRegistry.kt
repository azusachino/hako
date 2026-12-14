package com.azusachino.hako.plugin

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerPlugin
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.trackers.TrackerPlugins
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * AC-72: the one door to the registered plugins, over `:trackers`' [TrackerPlugins] descriptors —
 * Global Search, the Add & Track sheet, the TrackingSheet and Settings -> Trackers read this, so
 * adding a tracker later is one more descriptor instead of a switch statement. The `Enable` and
 * *Pin in Global Search* preferences live in the settings store (`enabledPlugins`,
 * `pinnedSearchPlugins`), both defaulting to every registered plugin.
 *
 * Disabling a plugin removes it from here, which pauses its pull, drain and search (the callers
 * work through this list), while the stored `Link` rows stay untouched — re-enabling reconnects the
 * tracker with its links, owed writes and confirmations exactly as they were.
 */
class TrackerPluginRegistry(
  private val settings: SettingsStore,
  /** The descriptors, in the trackers-table order the screens show. */
  private val all: List<TrackerPlugin> = TrackerPlugins.all,
) {
  /** Every plugin's descriptor, enabled or not; Settings -> Trackers lists it whole. */
  fun descriptors(): List<TrackerPlugin> = all

  /** One plugin's descriptor by id, or `null` when no registered plugin carries that id. */
  fun plugin(id: TrackerId): TrackerPlugin? = all.firstOrNull { it.id == id }

  /** The enabled plugins, in the descriptors' order — pull, drain and search's query set. */
  val enabled: Flow<List<TrackerPlugin>> =
    settings.settings.map { value -> all.filter { it.id in value.enabledPlugins } }

  /** The enabled plugins pinned for Global Search, which is AC-59's query set, per [kind]. */
  fun pinnedFor(kind: Kind): Flow<List<TrackerPlugin>> =
    settings.settings.map { value ->
      all.filter {
        it.id in value.enabledPlugins && it.id in value.pinnedSearchPlugins && it.supports(kind)
      }
    }
}
