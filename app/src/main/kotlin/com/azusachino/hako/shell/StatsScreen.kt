package com.azusachino.hako.shell

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.stats.FinishedStats
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import java.time.Instant
import kotlinx.serialization.Serializable

/**
 * AC-93's Stats tab: the `primaryContainer` hero (works finished this year, this month and all
 * time), the stacked month chart of the chosen year, the by-year rows, In progress by kind, and the
 * reverse-chronological Recent log. The presenter (in `stats/`) reads the repository's library and
 * activity log and computes the finished-works counts with `:core`'s `StatsAggregator`; this file
 * is the contract the shell's third tab opens (`Destination.STATS`).
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object StatsScreen : Screen {
  data class State(
    /** AC-93: the hero's finished counts and the year/month rows, on the device's zone. */
    val finished: FinishedStats,
    /** AC-71: the `CURRENT` items per kind — every kind answers, zero included. */
    val inProgressByKind: Map<Kind, Int>,
    /** AC-71: the Recent log, newest first. */
    val recent: List<RecentEntry>,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /** One Recent-log row: the snapshot's names, the item's cover, and the badge its source earns. */
  data class RecentEntry(
    val itemId: String,
    val title: String,
    val coverUrl: String?,
    val kind: Kind,
    /** The action as the owner reads it: `+1 → 12`, a status move, or where progress stands. */
    val summary: String,
    /** AC-71: `Local`, or `via <Plugin>` when a pull advanced the item. */
    val badge: String,
    val timestamp: Instant,
  )

  sealed interface Event : CircuitUiEvent {
    /** AC-71: a Recent-log entry opens the item's own screen. */
    data class OpenItem(val itemId: String) : Event
  }
}
