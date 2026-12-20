package com.azusachino.hako.stats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.azusachino.hako.core.activity.ActivityEvent
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.stats.StatsAggregator
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.Library
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.azusachino.hako.shell.StatsScreen
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import java.time.Instant
import java.time.ZoneOffset

/**
 * AC-70 and AC-71's Stats presenter: the repository's library and activity log, computed with
 * `:core`'s [StatsAggregator] — the same-day netting and the per-item-day clamp are the
 * aggregator's, never this class's; here the output is only windowed for the charts. The hero's
 * Completed and Active read the library's items; This-month and the two series read the log.
 */
@AssistedInject
class StatsPresenter(
  @Assisted private val navigator: Navigator,
  private val repository: HakoRepository,
  /**
   * AC-72: a pull row's badge names its plugin through the registry, never a switch on a tracker.
   */
  private val registry: TrackerPluginRegistry,
) : Presenter<StatsScreen.State> {
  /**
   * The tab's clock, on `:core`'s controllable-clock terms: This-month and the chart windows read
   * this, never the wall directly. The graph has no clock binding, so the tests re-point this one
   * seam instead of sleeping to a wall clock.
   */
  internal var clock: () -> Instant = Instant::now

  @CircuitInject(StatsScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): StatsPresenter
  }

  @Composable
  override fun present(): StatsScreen.State {
    val library by repository.library().collectAsState(Library())
    val events by repository.activityLog().collectAsState(emptyList())
    val now = clock()
    val inProgress = library.inProgress()

    return StatsScreen.State(
      completed = library.items.count { it.status == Status.COMPLETED },
      completedByKind =
        byKind { kind ->
          library.items.count { it.status == Status.COMPLETED && it.kind == kind }
        },
      active = inProgress.size,
      thisMonth = StatsAggregator.thisMonth(events, now),
      days = days(events, now),
      weeks = weeks(events, now),
      inProgressByKind = byKind { kind -> inProgress.count { it.kind == kind } },
      inProgressUnits = inProgress.filter { it.total != null }.sumOf { it.progress },
      inProgressTotalUnits = inProgress.mapNotNull { it.total }.takeIf { it.isNotEmpty() }?.sum(),
      recent = events.take(RECENT_LIMIT).map { it.entry(library, registry) },
      eventSink = { event ->
        when (event) {
          is StatsScreen.Event.OpenItem -> navigator.goTo(ItemScreen(event.itemId))
        }
      },
    )
  }

  /** AC-70's 14-day bar series: the aggregator's daily output over the last 14 UTC days. */
  private fun days(events: List<ActivityEvent>, now: Instant): List<StatsScreen.DayUnits> {
    val daily = StatsAggregator.daily(events)
    val today = now.atZone(ZoneOffset.UTC).toLocalDate()
    return (DAYS - 1 downTo 0).map { back ->
      val day = today.minusDays(back.toLong())
      StatsScreen.DayUnits(day, daily[day] ?: 0)
    }
  }

  /** AC-70's 12-week heatmap: the same output over the last 84 UTC days, in seven-day columns. */
  private fun weeks(events: List<ActivityEvent>, now: Instant): List<List<StatsScreen.DayUnits>> {
    val daily = StatsAggregator.daily(events)
    val today = now.atZone(ZoneOffset.UTC).toLocalDate()
    return (WEEKS * 7 - 1 downTo 0)
      .map { back ->
        val day = today.minusDays(back.toLong())
        StatsScreen.DayUnits(day, daily[day] ?: 0)
      }
      .chunked(7)
  }

  /** Every kind answers, zero included, so a sub-count never disappears on the owner. */
  private fun byKind(count: (Kind) -> Int): Map<Kind, Int> = Kind.entries.associateWith(count)

  private fun ActivityEvent.entry(
    library: Library,
    registry: TrackerPluginRegistry,
  ): StatsScreen.RecentEntry =
    StatsScreen.RecentEntry(
      itemId = itemId,
      // The row's own snapshots name the work, so a renamed or removed item still reads (AC-67):
      // the names native-first, and the row's stored-title snapshot when the action never learned
      // names — the app's display title answers only when the row carries neither.
      title = itemTitles.display(fallback = itemTitle) ?: library.title(itemId),
      coverUrl = library.cover(itemId),
      kind = kind,
      summary = summary(),
      badge = badge(library, registry),
      timestamp = timestamp,
    )

  /** US-6's action summary: the move when the units moved, the status when only it did. */
  private fun ActivityEvent.summary(): String =
    when {
      delta > 0 -> "+$delta → $newProgress"
      delta != 0 -> "$delta → $newProgress"
      previousStatus != newStatus -> newStatus.label()
      else -> "${newStatus.label()} · $newProgress"
    }

  /**
   * AC-71's badge: a local log and a correction both happened on the device, so they read `Local`;
   * a pull names the plugin — or plugins — the item is linked to now. A row whose item is gone
   * names nothing: rule 13 stores no tracker on the row, so the badge says only what the row knows.
   */
  private fun ActivityEvent.badge(library: Library, registry: TrackerPluginRegistry): String =
    when (source) {
      ActivitySource.LOCAL,
      ActivitySource.CORRECTION -> "Local"
      ActivitySource.REMOTE_PULL ->
        library
          .item(itemId)
          ?.links
          .orEmpty()
          .mapNotNull { registry.plugin(it.tracker)?.displayName }
          .distinct()
          .let { names ->
            if (names.isEmpty()) "Remote pull" else names.joinToString(" · ", prefix = "via ")
          }
    }

  private companion object {
    /** AC-70's windows. */
    const val DAYS = 14
    const val WEEKS = 12

    /** AC-71: how far back the Recent log reads before the older rows stay in the database. */
    const val RECENT_LIMIT = 50
  }
}

/** US-6's status names, as the Recent log's summary reads them. */
private fun Status.label(): String =
  when (this) {
    Status.CURRENT -> "Current"
    Status.PLANNING -> "Planning"
    Status.COMPLETED -> "Completed"
    Status.PAUSED -> "Paused"
    Status.DROPPED -> "Dropped"
  }
