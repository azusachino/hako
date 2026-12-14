package com.azusachino.hako.shell

import com.azusachino.hako.core.model.Kind
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.Serializable

/**
 * AC-70 and AC-71's Stats tab: the `primaryContainer` hero (Completed by kind, Active, This month),
 * the 14-day bar / 12-week heatmap series, the in-progress breakdown and the reverse-chronological
 * Recent log. The presenter (in `stats/`) reads the repository's library and activity log and
 * computes every series with `:core`'s `StatsAggregator`; this file is the contract the shell's
 * third tab opens (`Destination.STATS`).
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object StatsScreen : Screen {
  data class State(
    /** AC-70: how many items stand `COMPLETED`, with [completedByKind]'s per-kind counts. */
    val completed: Int,
    /** AC-70: the Completed count per kind — every kind answers, zero included. */
    val completedByKind: Map<Kind, Int>,
    /** AC-70: the `CURRENT` items. */
    val active: Int,
    /** AC-70: the net units the log carries inside the current UTC calendar month. */
    val thisMonth: Int,
    /** AC-70: one value per UTC day for the last 14 days, oldest first, zero-filled. */
    val days: List<DayUnits>,
    /** AC-70: the last 12 weeks as seven-day columns, oldest week first, zero-filled. */
    val weeks: List<List<DayUnits>>,
    /** AC-71: the `CURRENT` items per kind — every kind answers, zero included. */
    val inProgressByKind: Map<Kind, Int>,
    /** US-6: progress units summed across in-progress items with a known total. */
    val inProgressUnits: Int,
    /** US-6: those items' totals, summed — `null` when none of them has a total. */
    val inProgressTotalUnits: Int?,
    /** AC-71: the Recent log, newest first. */
    val recent: List<RecentEntry>,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /** One UTC day's net units, as the charts draw it. */
  data class DayUnits(val day: LocalDate, val units: Int)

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
