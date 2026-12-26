package com.azusachino.hako.stats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * AC-93 and AC-71's Stats presenter: the repository's library and activity log, with the
 * finished-works counts computed purely by `:core`'s [StatsAggregator] on the device's zone and
 * this tab's clock. The hero, month chart and year rows all read that one summary; In progress
 * reads the library's `CURRENT` items and the Recent log reads the activity log.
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
   * The tab's clock, on `:core`'s controllable-clock terms: the current year and month read this,
   * never the wall directly. The graph has no clock binding, so the tests re-point this one seam
   * instead of sleeping to a wall clock.
   */
  internal var clock: () -> Instant = Instant::now

  /** The device zone the months and years follow; tests pin it instead of the machine's. */
  internal var zone: () -> ZoneId = ZoneId::systemDefault

  @CircuitInject(StatsScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): StatsPresenter
  }

  @Composable
  override fun present(): StatsScreen.State {
    val library by repository.library().collectAsState(Library())
    val events by repository.activityLog().collectAsState(emptyList())
    // Re-read the clock and zone once a minute while the page is shown: a long delay until
    // midnight would drift while the phone sleeps, so the date is polled, never slept to.
    var now by remember { mutableStateOf(clock()) }
    LaunchedEffect(Unit) {
      while (isActive) {
        delay(DATE_REFRESH_MS)
        now = clock()
      }
    }
    val zoneId = zone()
    val today = now.atZone(zoneId).toLocalDate()
    val finished =
      remember(library.items, today, zoneId) {
        StatsAggregator.finished(library.items, zoneId, now)
      }
    val inProgress = library.inProgress()

    return StatsScreen.State(
      finished = finished,
      inProgressByKind = byKind { kind -> inProgress.count { it.kind == kind } },
      recent = events.take(RECENT_LIMIT).map { it.entry(library, registry) },
      eventSink = { event ->
        when (event) {
          is StatsScreen.Event.OpenItem -> navigator.goTo(ItemScreen(event.itemId))
        }
      },
    )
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
    /** AC-71: how far back the Recent log reads before the older rows stay in the database. */
    const val RECENT_LIMIT = 50

    /** AC-93: how often the page re-reads the clock and zone so the date rolls over while open. */
    const val DATE_REFRESH_MS = 60_000L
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
