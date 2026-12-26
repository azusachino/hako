package com.azusachino.hako.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.azusachino.hako.add.label
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.stats.FinishedMonth
import com.azusachino.hako.core.stats.FinishedStats
import com.azusachino.hako.shell.StatsScreen
import com.azusachino.hako.ui.CoverImagePlaceholderTag
import com.azusachino.hako.ui.components.TonalCard
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import java.time.Instant
import java.time.Month
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/**
 * AC-93 and AC-71's Stats tab, the shell's third tab: the Kazumi `MySpaceView` hero card
 * (`primaryContainer`, `28dp` radius, `displaySmall` w800 tabular numerals, vertical dividers)
 * counting works finished this year, this month and all time; then the `surfaceContainerLow`
 * `TonalCard` sections — Finished by month (twelve stacked bars in two rows of six on narrow
 * screens or one row of twelve when width allows 48dp each, one fixed color per kind, with a year
 * control, legend, tap-to-read month counts and the import-date note), By year (newest first, each
 * row choosing its year in the chart), In progress by kind, and the Recent log. With nothing
 * finished, the chart card says so in one sentence. The shell's flat top bar titles the tab, so
 * this screen draws no bar of its own.
 */
@CircuitInject(StatsScreen::class, AppScope::class)
@Inject
class StatsUi : Ui<StatsScreen.State> {
  @Composable
  override fun Content(state: StatsScreen.State, modifier: Modifier) {
    var pickedYear by rememberSaveable { mutableStateOf<Int?>(null) }
    var selectedMonthNumber by rememberSaveable { mutableStateOf<Int?>(null) }
    val firstYear = state.finished.firstYear
    val currentYear = state.finished.currentYear
    val year =
      if (firstYear == null) {
        currentYear
      } else {
        (pickedYear ?: currentYear).coerceIn(firstYear, currentYear)
      }
    val selectedMonth = selectedMonthNumber?.let(Month::of)
    val locale = LocalConfiguration.current.locales[0]
    val zone = ZoneId.systemDefault()
    val chooseYear = { chosen: Int ->
      pickedYear = chosen
      selectedMonthNumber = null
    }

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
        item {
          FinishedByMonth(
            stats = state.finished,
            year = year,
            selectedMonth = selectedMonth,
            locale = locale,
            onChooseYear = chooseYear,
            onChooseMonth = { chosen ->
              selectedMonthNumber = if (selectedMonthNumber == chosen.value) null else chosen.value
            },
          )
        }
        if (firstYear != null) {
          item { ByYear(state.finished, year, onChooseYear = chooseYear) }
        }
        item { InProgress(state) }
        item { Recent(state, locale, zone) }
      }
    }
  }
}

/**
 * AC-93's hero: works finished this year, this month and all time in one `primaryContainer` panel,
 * `28dp` radius, the numbers in `displaySmall` w800 with tabular numerals, and vertical dividers
 * between the cells.
 */
@Composable
private fun Hero(state: StatsScreen.State) {
  val finished = state.finished
  Surface(
    shape = RoundedCornerShape(28.dp),
    color = MaterialTheme.colorScheme.primaryContainer,
    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column {
      Text(
        "Finished",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        modifier =
          Modifier.padding(start = 20.dp, top = 16.dp, end = 20.dp).testTag("stats.heroHeading"),
      )
      Row(Modifier.padding(top = 8.dp, bottom = 20.dp)) {
        Metric(
          label = "This year",
          value = finished.thisYear,
          modifier = Modifier.weight(1f),
          valueTag = "stats.finished.thisYear",
        )
        Divider()
        Metric(
          label = "This month",
          value = finished.thisMonth,
          modifier = Modifier.weight(1f),
          valueTag = "stats.finished.thisMonth",
        )
        Divider()
        Metric(
          label = "All time",
          value = finished.allTime,
          modifier = Modifier.weight(1f),
          valueTag = "stats.finished.allTime",
        )
      }
    }
  }
}

/** One hero cell: the tabular number above its label. */
@Composable
private fun Metric(
  label: String,
  value: Int,
  modifier: Modifier = Modifier,
  valueTag: String? = null,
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
      modifier = if (valueTag != null) Modifier.testTag(valueTag) else Modifier,
    )
    Text(
      label,
      style = MaterialTheme.typography.labelMedium,
      textAlign = TextAlign.Center,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}

/** The hero's vertical divider between two cells. */
@Composable
private fun Divider() {
  VerticalDivider(Modifier.height(56.dp).padding(vertical = 4.dp))
}

/**
 * AC-93's Finished-by-month card: the chosen year's twelve stacked bars, one theme color per kind,
 * the legend with each kind's count for the year, the year control bounded by the first finished
 * year and the current one, the tapped month's counts as text, and the one-line import note. With
 * nothing finished the card says so in one sentence in place of the chart.
 */
@Composable
private fun FinishedByMonth(
  stats: FinishedStats,
  year: Int,
  selectedMonth: Month?,
  locale: Locale,
  onChooseYear: (Int) -> Unit,
  onChooseMonth: (Month) -> Unit,
) {
  TonalCard {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(
        "Finished by month",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      val firstYear = stats.firstYear
      if (firstYear == null) {
        Text(
          "Nothing finished yet.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag("stats.nothingFinished"),
        )
      } else {
        YearControl(
          year = year,
          firstYear = firstYear,
          currentYear = stats.currentYear,
          onChooseYear = onChooseYear,
        )
        val yearRow = stats.years.firstOrNull { it.year == year }
        val byKind = yearRow?.byKind ?: emptyByKind()
        Legend(byKind)
        val months = stats.months[year].orEmpty()
        MonthBars(year, months, selectedMonth, locale, onChooseMonth)
        if (selectedMonth != null) {
          val month = months.firstOrNull { it.month == selectedMonth }
          if (month != null) {
            Text(
              "${selectedMonth.displayName(locale)} $year: ${byKindText(month.byKind)}",
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.testTag("stats.monthDetail"),
            )
          }
        }
        Text(
          "Imported works count on the date their tracker last changed them.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

/** The year stepper between the first year with a finished work and the current one. */
@Composable
private fun YearControl(
  year: Int,
  firstYear: Int,
  currentYear: Int,
  onChooseYear: (Int) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.Center,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    IconButton(
      onClick = { onChooseYear(year - 1) },
      enabled = year > firstYear,
      modifier = Modifier.testTag("stats.previousYear"),
    ) {
      Icon(Icons.Filled.KeyboardArrowLeft, contentDescription = "Previous year")
    }
    Text(
      "$year",
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
      modifier = Modifier.testTag("stats.chartYear"),
    )
    IconButton(
      onClick = { onChooseYear(year + 1) },
      enabled = year < currentYear,
      modifier = Modifier.testTag("stats.nextYear"),
    ) {
      Icon(Icons.Filled.KeyboardArrowRight, contentDescription = "Next year")
    }
  }
}

/**
 * AC-93's three fixed kind colors (Okabe-Ito): they do not follow the theme, so they stay distinct
 * in every preset, and each keeps at least 3:1 contrast against the card's `surfaceContainerLow` in
 * light, dark and pure black. No kind is drawn in the theme's error color.
 */
internal fun kindColor(kind: Kind): Color =
  when (kind) {
    Kind.ANIME -> Color(0xFF0072B2)
    Kind.MANGA -> Color(0xFFD55E00)
    Kind.BOOK -> Color(0xFF009E73)
  }

/** AC-93's legend: one swatch and that kind's count for the chosen year. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(byKind: Map<Kind, Int>) {
  FlowRow(
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Kind.entries.forEach { kind ->
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Box(
          Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(kindColor(kind)),
        )
        Text("${kind.label()} ${byKind[kind] ?: 0}", style = MaterialTheme.typography.bodySmall)
      }
    }
  }
}

/**
 * AC-93's stacked month bars: twelve bars always drawn, a future month empty rather than missing,
 * each in a touch area at least 48dp by 48dp. Two rows of six months on narrow screens and one row
 * of twelve where the width allows 48dp each, sharing one height scale so bars compare across rows;
 * each bar has its short month name (or one narrow letter where it does not fit), its total above
 * it, a 2dp gap between stacked parts, a content description naming its month and counts, and the
 * selected month marked by a rounded outline of at least 1.5dp in a theme color with 3:1 against
 * the card in every preset and mode — no fill behind its bars — exposed as selected to
 * accessibility, clear of the bar and total and moving nothing when toggled.
 */
@Composable
private fun MonthBars(
  year: Int,
  months: List<FinishedMonth>,
  selectedMonth: Month?,
  locale: Locale,
  onChooseMonth: (Month) -> Unit,
) {
  val tallest = months.maxOfOrNull { it.total }?.coerceAtLeast(1) ?: 1
  val density = LocalDensity.current
  val measurer = rememberTextMeasurer()
  val monthStyle = MaterialTheme.typography.labelSmall
  val shortNames = Month.entries.map { it.getDisplayName(TextStyle.SHORT, locale) }
  val narrowNames = Month.entries.map { it.getDisplayName(TextStyle.NARROW, locale) }
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
      val singleRow = maxWidth >= MIN_TOUCH_WIDTH * 12
      val perRow = if (singleRow) 12 else 6
      val slot = maxWidth / perRow
      val slotPx = with(density) { slot.toPx() }
      val fitMargin = with(density) { 2.dp.toPx() }
      val useShort = shortNames.all { name ->
        measurer.measure(text = name, style = monthStyle, density = density).size.width <=
          slotPx - fitMargin
      }
      val labels = if (useShort) shortNames else narrowNames
      val rows = if (singleRow) listOf(months) else months.chunked(6)
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { rowMonths ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(0.dp),
            verticalAlignment = Alignment.Bottom,
          ) {
            rowMonths.forEach { month ->
              val description =
                "${month.month.displayName(locale)} $year: ${byKindText(month.byKind)}"
              val selected = month.month == selectedMonth
              Column(
                modifier =
                  Modifier.weight(1f)
                    .testTag("stats.monthBar.${month.month.value}")
                    .semantics { contentDescription = description }
                    .selectable(
                      selected = selected,
                      role = Role.Button,
                      onClick = { onChooseMonth(month.month) },
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
              ) {
                Box(
                  modifier =
                    Modifier.fillMaxWidth()
                      .height(132.dp)
                      .testTag("stats.monthOutline.${month.month.value}")
                      .then(
                        if (selected) {
                          Modifier.border(
                            width = MONTH_OUTLINE_WIDTH,
                            color = selectedMonthOutlineColor(MaterialTheme.colorScheme),
                            shape = RoundedCornerShape(4.dp),
                          )
                        } else {
                          Modifier
                        },
                      ),
                  contentAlignment = Alignment.BottomCenter,
                ) {
                  Column(
                    // 3dp leaves the bar and total clear of the 1.5dp stroke's inner edge, plus
                    // the rounded corners' arc, and the same space whether or not selected.
                    modifier = Modifier.padding(horizontal = 3.dp, vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom,
                  ) {
                    if (month.total > 0) {
                      Text(
                        "${month.total}",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.testTag("stats.monthTotal.${month.month.value}"),
                      )
                      Spacer(Modifier.height(2.dp))
                      val barHeight = (92f * month.total / tallest).dp
                      Column(
                        modifier =
                          Modifier.fillMaxWidth()
                            .height(barHeight)
                            .testTag("stats.monthStack.${month.month.value}")
                            .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)),
                        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.Bottom),
                      ) {
                        Kind.entries.forEach { kind ->
                          val count = month.byKind[kind] ?: 0
                          if (count > 0) {
                            Box(
                              Modifier.fillMaxWidth()
                                .weight(count.toFloat())
                                .testTag("stats.monthSegment.${month.month.value}.${kind.name}")
                                .background(kindColor(kind)),
                            )
                          }
                        }
                      }
                    }
                  }
                }
                Text(
                  labels[month.month.value - 1],
                  style = monthStyle,
                  maxLines = 1,
                  softWrap = false,
                  textAlign = TextAlign.Center,
                  modifier =
                    Modifier.fillMaxWidth().testTag("stats.monthLabel.${month.month.value}"),
                )
              }
            }
          }
        }
      }
    }
    // The line every bar stands on: a zero month is an empty bar on it, not a missing bar.
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
  }
}

/** AC-93's minimum touch width for one month bar. */
private val MIN_TOUCH_WIDTH = 48.dp

/**
 * AC-93's selected-month outline width and color: the theme's `outline` role, which keeps at least
 * 3:1 against the card's `surfaceContainerLow` in every preset, light, dark and pure black. The
 * tapped month draws no fill, so the bars stay on the card's own color.
 */
private val MONTH_OUTLINE_WIDTH = 1.5.dp

internal fun selectedMonthOutlineColor(scheme: ColorScheme): Color = scheme.outline

/**
 * AC-93's By-year rows: one per year, newest first, total and per-kind counts; tap chooses year.
 */
@Composable
private fun ByYear(stats: FinishedStats, selectedYear: Int, onChooseYear: (Int) -> Unit) {
  TonalCard(modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(
        "By year",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
      stats.years.forEach { entry ->
        Column(
          modifier =
            Modifier.fillMaxWidth()
              .testTag("stats.year.${entry.year}")
              .clickable { onChooseYear(entry.year) }
              .padding(vertical = 8.dp),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              "${entry.year}",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
              color =
                if (entry.year == selectedYear) {
                  MaterialTheme.colorScheme.primary
                } else {
                  MaterialTheme.colorScheme.onSurface
                },
              modifier = Modifier.weight(1f),
            )
            Text(
              "${entry.total}",
              style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
            )
          }
          Text(
            byKindText(entry.byKind),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

/**
 * AC-71's in-progress overview: the `CURRENT` items by kind, with no unit total summed across
 * kinds.
 */
@Composable
private fun InProgress(state: StatsScreen.State) {
  TonalCard(modifier = Modifier.fillMaxWidth()) {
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
            modifier = Modifier.testTag("stats.inProgress.${kind.name}"),
          )
        }
      }
    }
  }
}

/** AC-71's Recent log: the newest rows, each opening its item on a tap. */
@Composable
private fun Recent(state: StatsScreen.State, locale: Locale, zone: ZoneId) {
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
          RecentRow(
            entry,
            locale = locale,
            zone = zone,
            onOpen = { state.eventSink(StatsScreen.Event.OpenItem(entry.itemId)) },
          )
        }
      }
    }
  }
}

/** One Recent-log row: the cover thumbnail, the summary line, and the badge its source earns. */
@Composable
private fun RecentRow(
  entry: StatsScreen.RecentEntry,
  locale: Locale,
  zone: ZoneId,
  onOpen: () -> Unit,
) {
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
        "${entry.summary} · ${timestamp(entry.timestamp, locale, zone)}",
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
 * The row's timestamp, the locale's own short date-time, read in the device's zone — the same zone
 * the presenter counts months and years in. The pattern the review replaced built `M12 20, 01:05`
 * on the owner's phone, a `Locale.ROOT` artifact no reader could parse.
 */
private fun timestamp(at: Instant, locale: Locale, zone: ZoneId): String =
  DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
    .withLocale(locale)
    .format(at.atZone(zone))

/** The locale's full month name, for a bar's content description and the tapped month line. */
private fun Month.displayName(locale: Locale): String = getDisplayName(TextStyle.FULL, locale)

/** The per-kind counts as one line: every kind answers, zero included. */
private fun byKindText(byKind: Map<Kind, Int>): String =
  Kind.entries.joinToString(" · ") { "${it.label()} ${byKind[it] ?: 0}" }

private fun emptyByKind(): Map<Kind, Int> = Kind.entries.associateWith { 0 }
