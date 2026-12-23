package com.azusachino.hako.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.azusachino.hako.add.label
import com.azusachino.hako.shell.StatsScreen
import com.azusachino.hako.ui.CoverImagePlaceholderTag
import com.azusachino.hako.ui.components.TonalCard
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * AC-70 and AC-71's Stats tab, the shell's third tab: the Kazumi `MySpaceView` hero card
 * (`primaryContainer`, `28dp` radius, `displaySmall` w800 tabular numerals, vertical dividers),
 * then `surfaceContainerLow` `16dp` `TonalCard` sections — Activity over time with the 14-day bars
 * and the 12-week heatmap, In progress, and the Recent log with cover thumbnails and source badges.
 * The shell's own flat top bar titles the tab, so this screen draws no bar of its own.
 */
@CircuitInject(StatsScreen::class, AppScope::class)
@Inject
class StatsUi : Ui<StatsScreen.State> {
  @Composable
  override fun Content(state: StatsScreen.State, modifier: Modifier) {
    Column(modifier.fillMaxSize()) {
      LazyColumn(
        // The list's position is this visit's: the hero leads the tab, and returning to the tab
        // opens on it fully visible — a restored mid-scroll frame clipped the hero under the app
        // bar (the owner's phone review of 2026-12-20), so the state does not survive the tab.
        state = remember { LazyListState() },
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        item { Hero(state) }
        item { ActivityOverTime(state) }
        item { InProgress(state) }
        item { Recent(state) }
      }
    }
  }
}

/**
 * AC-70's hero: Completed (with per-kind sub-counts), Active and This month in one
 * `primaryContainer` panel, `28dp` radius, the numbers in `displaySmall` w800 with tabular
 * numerals, and vertical dividers between the cells.
 */
@Composable
private fun Hero(state: StatsScreen.State) {
  Surface(
    shape = RoundedCornerShape(28.dp),
    color = MaterialTheme.colorScheme.primaryContainer,
    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(Modifier.padding(vertical = 20.dp)) {
      Metric("Completed", state.completed, Modifier.weight(1f)) {
        Text(
          state.completedByKind.entries.joinToString(" · ") { "${it.key.label()} ${it.value}" },
          style = MaterialTheme.typography.labelSmall,
          textAlign = TextAlign.Center,
          color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
          modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        )
      }
      Divider()
      Metric("Active", state.active, Modifier.weight(1f))
      Divider()
      Metric("This month", state.thisMonth, Modifier.weight(1f))
    }
  }
}

/** One hero cell: the tabular number above its label. */
@Composable
private fun Metric(
  label: String,
  value: Int,
  modifier: Modifier = Modifier,
  below: @Composable () -> Unit = {},
) {
  Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    Text(
      "$value",
      // US-6's visual token: displaySmall w800 with `tnum`, so the digits hold their columns.
      style =
        MaterialTheme.typography.displaySmall.copy(
          fontWeight = FontWeight.ExtraBold,
          fontFeatureSettings = "tnum",
        ),
    )
    Text(label, style = MaterialTheme.typography.labelMedium)
    below()
  }
}

/** The hero's vertical divider between two cells. */
@Composable
private fun Divider() {
  VerticalDivider(Modifier.height(56.dp).padding(vertical = 4.dp))
}

/** US-6's Activity-over-time card: the 14-day bars and the 12-week heatmap, one at a time. */
@Composable
private fun ActivityOverTime(state: StatsScreen.State) {
  // The drawing is this visit's view state: a rotation keeps it, nothing stores it.
  var chart by rememberSaveable { mutableStateOf(Chart.BARS) }
  TonalCard {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          "Activity over time",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        ChartToggle(selected = chart, onSelect = { chart = it })
      }
      when (chart) {
        Chart.BARS -> Bars(state.days)
        Chart.HEATMAP -> Heatmap(state.weeks)
      }
      Text(
        "Net units logged per day",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/**
 * AC-70's 14-day bar chart, on a baseline with day labels: one bottom-aligned bar per UTC day in
 * day order, the window's first and last days named — the owner's phone review (2026-12-20) read a
 * single bar as a floating green block, and the baseline and labels give it its frame.
 */
@Composable
private fun Bars(days: List<StatsScreen.DayUnits>) {
  val tallest = days.maxOfOrNull { it.units }?.coerceAtLeast(1) ?: 1
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth().height(96.dp),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalAlignment = Alignment.Bottom,
    ) {
      days.forEach { day ->
        Box(
          modifier =
            Modifier.weight(1f)
              .fillMaxHeight(day.units / tallest.toFloat())
              .clip(RoundedCornerShape(3.dp))
              .background(
                if (day.units > 0) {
                  MaterialTheme.colorScheme.primary
                } else {
                  MaterialTheme.colorScheme.surfaceContainerHighest
                },
              ),
        )
      }
    }
    // The line every bar stands on: a zero day is a gap on it, not the absence of a chart.
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(Modifier.fillMaxWidth()) {
      Text(
        dayLabel(days.first().day),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(Modifier.weight(1f))
      Text(
        dayLabel(days.last().day),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/** The chart's day labels: the locale's own short numeric date — a position, not prose. */
private fun dayLabel(day: LocalDate): String =
  day.format(DateTimeFormatter.ofPattern("M/d", Locale.getDefault()))

/** AC-70's 12-week heatmap: seven rows of twelve cells, one cell per UTC day, oldest week left. */
@Composable
private fun Heatmap(weeks: List<List<StatsScreen.DayUnits>>) {
  val tallest = weeks.flatten().maxOfOrNull { it.units }?.coerceAtLeast(1) ?: 1
  Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
    repeat(7) { row ->
      Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        weeks.forEach { week ->
          val day = week[row]
          Box(
            modifier =
              Modifier.size(14.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(
                  when {
                    day.units <= 0 -> MaterialTheme.colorScheme.surfaceContainerHighest
                    else ->
                      MaterialTheme.colorScheme.primary.copy(
                        alpha = 0.25f + 0.75f * day.units / tallest,
                      )
                  },
                ),
          )
        }
      }
    }
  }
}

/**
 * US-6's in-progress overview: the `CURRENT` items by kind, and the aggregate over known totals.
 */
@Composable
private fun InProgress(state: StatsScreen.State) {
  TonalCard {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(
        "In progress",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      state.inProgressByKind.forEach { (kind, count) ->
        Row(Modifier.fillMaxWidth()) {
          Text(
            kind.label(),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
          )
          Text(
            "$count",
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
          )
        }
      }
      val total = state.inProgressTotalUnits
      if (total != null && total > 0) {
        Text(
          "${state.inProgressUnits} of $total units across items with a known total",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

/** AC-71's Recent log: the newest rows, each opening its item on a tap. */
@Composable
private fun Recent(state: StatsScreen.State) {
  // Full width like the section cards beside it, so an empty log cannot leave the card at half
  // the row (the earlier review's finding).
  TonalCard(modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(
        "Recent log",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      if (state.recent.isEmpty()) {
        Text(
          "Nothing logged yet",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 8.dp),
        )
      } else {
        state.recent.forEach { entry ->
          RecentRow(entry, onOpen = { state.eventSink(StatsScreen.Event.OpenItem(entry.itemId)) })
        }
      }
    }
  }
}

/** One Recent-log row: the cover thumbnail, the summary line, and the badge its source earns. */
@Composable
private fun RecentRow(entry: StatsScreen.RecentEntry, onOpen: () -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    CoverThumb(entry)
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)) {
      Text(
        entry.title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        "${entry.summary} · ${timestamp(entry.timestamp)}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Spacer(Modifier.width(8.dp))
    Surface(
      shape = RoundedCornerShape(50),
      color = MaterialTheme.colorScheme.secondaryContainer,
      contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
      Text(
        entry.badge,
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
      )
    }
  }
}

/** AC-71's cover thumbnail, or the title's first letter where no cover was confirmed (AC-29). */
@Composable
private fun CoverThumb(entry: StatsScreen.RecentEntry) {
  val context = LocalContext.current
  Box(
    modifier =
      Modifier.size(width = 40.dp, height = 56.dp)
        .clip(RoundedCornerShape(6.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant),
  ) {
    if (entry.coverUrl.isNullOrBlank()) {
      PlaceholderLetter(entry.title)
    } else {
      SubcomposeAsyncImage(
        model = ImageRequest.Builder(context).data(entry.coverUrl).crossfade(true).build(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
        loading = { PlaceholderLetter(entry.title) },
        error = { PlaceholderLetter(entry.title) },
      )
    }
  }
}

/** The thumbnail's letter while no cover is confirmed, loading, or failed (AC-29's placeholder). */
@Composable
private fun PlaceholderLetter(title: String) {
  Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Text(
      text = title.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.testTag(CoverImagePlaceholderTag),
    )
  }
}

/**
 * The row's timestamp, the locale's own short date-time, read in UTC — the same days the charts and
 * the aggregator count by. The pattern the review replaced built `M12 20, 01:05` on the owner's
 * phone, a `Locale.ROOT` artifact no reader could parse.
 */
private fun timestamp(at: Instant): String =
  DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
    .withLocale(Locale.getDefault())
    .format(at.atZone(ZoneOffset.UTC))

/** The Activity-over-time card's two drawings. */
private enum class Chart(val label: String) {
  BARS("14 days"),
  HEATMAP("12 weeks"),
}

/**
 * Material 3's connected `ButtonGroup` for switching between the 14-day bars and 12-week heatmap:
 * single-choice radio semantics for TalkBack (`selectableGroup` + `Role.RadioButton`) and at least
 * 48dp touch targets.
 */
@Composable
private fun ChartToggle(selected: Chart, onSelect: (Chart) -> Unit) {
  val charts = Chart.entries
  ButtonGroup(
    overflowIndicator = { menuState -> ButtonGroupDefaults.OverflowIndicator(menuState) },
    modifier = Modifier.fillMaxWidth().selectableGroup().testTag("stats.chartToggle"),
    expandedRatio = 0f,
    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
  ) {
    charts.forEachIndexed { index, option ->
      customItem(
        buttonGroupContent = {
          ToggleButton(
            checked = selected == option,
            onCheckedChange = { onSelect(option) },
            modifier =
              Modifier.weight(1f).heightIn(min = 48.dp).semantics { role = Role.RadioButton },
            shapes =
              when (index) {
                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                charts.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
              },
          ) {
            Text(option.label)
          }
        },
        menuContent = { state ->
          DropdownMenuItem(
            text = { Text(option.label) },
            onClick = {
              onSelect(option)
              state.dismiss()
            },
          )
        },
      )
    }
  }
}
