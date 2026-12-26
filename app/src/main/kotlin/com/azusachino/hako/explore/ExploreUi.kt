package com.azusachino.hako.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.azusachino.hako.R
import com.azusachino.hako.search.SearchScreen
import com.azusachino.hako.shell.LocalCoverTransition
import com.azusachino.hako.shell.sharedCover
import com.azusachino.hako.ui.CoverImagePlaceholderTag
import com.azusachino.hako.ui.components.TonalCard
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.filter

/**
 * design.md §5.1, §5.2, §5.3 and §14 slices 1–4: the Explore tab as one scroll. The calendar
 * section (§5.2) sits on top — the lead's placement: the trending grid loads more forever, so
 * anything beneath it is unreachable — under its own "This week" header: Kazumi's week selector (a
 * pill day indicator in a 28dp-radius `surfaceContainerLow` box,
 * `timeline_week_selector.dart:28-66`) over one horizontal row of the selected day's poster cards,
 * then the trending section — its title reads *Trending on Bangumi*, the chosen tag, or *Trending
 * on AniList* (§5.3) — with a 4dp `LinearProgressIndicator` while any page is out, and Kazumi's
 * popular grid — 3 columns in portrait, 5 at 600dp, 6 at 840dp (`popular_page.dart:127-132`), 8dp
 * cross / 6dp main gaps — of §4's 0.65 poster cards with a w500 two-line title, the native name
 * first (the owner's title preference). The trending header carries slice 2's tag menu — a 48dp
 * tonal outlined menu button opening a stock `DropdownMenu` of *Popular* plus Kazumi's 15
 * `defaultAnimeTags` (`constants.dart:206-222`), where its app-bar title opens one
 * (`popular_page.dart:198-201`) — on Bangumi only, and slice 4's source switch: a stock M3
 * `SingleChoiceSegmentedButtonRow` of *Bangumi* | *AniList* under the section title (the lead's
 * placement: the grid loads more forever, so a second section beneath it would be unreachable) —
 * the stock `icon` slot is emptied (`icon = {}`), the owner's phone review of 2026-12-20: M3's
 * default draws a ✓ in the selected segment and pushes its label off-centre, and selection is
 * already the container colour. The next page is asked within ~200px of the grid's end
 * (`popular_page.dart:53-56`); §12's empty and error states cover a fresh tab, a failed first page
 * on either source, a failed calendar — whose Retry alone — and an empty day. The shell's top bar
 * titles the tab and carries its search glyph, so this screen draws no bar of its own.
 */
@CircuitInject(ExploreScreen::class, AppScope::class)
@Inject
class ExploreUi : Ui<ExploreScreen.State> {
  @Composable
  override fun Content(state: ExploreScreen.State, modifier: Modifier) {
    BoxWithConstraints(modifier.fillMaxSize()) {
      val columns =
        when {
          maxWidth >= WIDE_TABLET -> 6
          maxWidth >= TABLET -> 5
          else -> 3
        }
      ExploreGrid(state, columns)
    }
  }
}

/**
 * Kazumi's popular grid: 5 columns at the 600dp window break, 6 at 840 (`constants.dart:68-70`).
 */
private val TABLET = 600.dp

private val WIDE_TABLET = 840.dp

/** §5.2's calendar header, the one that names the section above the trending grid. */
private const val CALENDAR_TITLE = "This week"

/** The grid's every-other-failure sentence when the presenter sent none (§12's old line). */
private const val TRENDING_FAILED = "Couldn't load trending"

private const val CALENDAR_FAILED = "Couldn't load the calendar"

/** The calendar row's fixed card width (the lead's slice-3 call: ~120dp posters in one row). */
private val DAY_CARD_WIDTH = 120.dp

/** §5.2's day labels, Monday first — Bangumi's week order and ISO's. */
private val DAY_LABELS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

/** The week's length, Bangumi's calendar day keys and the selector's tab count alike. */
private const val DAYS_PER_WEEK = 7

/** The selector label for a Bangumi day key (`1` Monday .. `7` Sunday). */
private fun dayLabel(day: Int): String = DAY_LABELS.getOrElse(day - 1) { "?" }

/**
 * Kazumi's `defaultAnimeTags` in its own order (`constants.dart:206-222`); each string is also the
 * Bangumi tag value the tagged read filters by.
 */
private val ANIME_TAGS =
  listOf(
    "日常",
    "原创",
    "校园",
    "搞笑",
    "奇幻",
    "百合",
    "恋爱",
    "悬疑",
    "热血",
    "后宫",
    "机战",
    "轻改",
    "偶像",
    "治愈",
    "异世界",
  )

/**
 * The trending section's title — the presenter names the source (and the tag, on Bangumi) — the
 * source switch under it (§5.3), the tag menu beside it (Bangumi only), and the 4dp bar that stands
 * for the first page and every load-more.
 */
@Composable
private fun SectionHeader(state: ExploreScreen.State) {
  // The scroll's own 16dp content padding covers the edges; only rhythm stays here.
  Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(
        text = state.sectionTitle,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.weight(1f).testTag("explore.sectionHeader"),
      )
      // AC-91: the period menu works on both sources; the tag menu is Bangumi's own (design §5.3).
      PeriodMenu(state.period, state.years) {
        state.eventSink(ExploreScreen.Event.SelectPeriod(it))
      }
      if (state.source == ExploreScreen.Source.BANGUMI) {
        TagMenu(state.selectedTag) { state.eventSink(ExploreScreen.Event.SelectTag(it)) }
      }
    }
    SourceSwitch(selected = state.source) { state.eventSink(ExploreScreen.Event.SelectSource(it)) }
    if (state.loading || state.loadingMore) {
      LinearProgressIndicator(
        modifier =
          Modifier.fillMaxWidth().padding(top = 8.dp).height(4.dp).testTag("explore.loading"),
      )
    }
  }
}

/**
 * Slice 4's source switch (design.md §5.3, the lead's placement): a stock M3
 * `SingleChoiceSegmentedButtonRow` of *Bangumi* | *AniList* under the section title — a second
 * section beneath a grid that loads more forever would be unreachable. A swap restarts the grid on
 * the chosen source's first page; the presenter owns the rule.
 */
@Composable
private fun SourceSwitch(
  selected: ExploreScreen.Source,
  onSelect: (ExploreScreen.Source) -> Unit,
) {
  SingleChoiceSegmentedButtonRow(
    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("explore.sourceSwitch"),
  ) {
    SegmentedButton(
      selected = selected == ExploreScreen.Source.BANGUMI,
      onClick = { onSelect(ExploreScreen.Source.BANGUMI) },
      shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
      // Selection reads only from the container colour: the stock icon slot would draw a ✓ in the
      // selected segment and shove its label off-centre (owner phone review 2026-12-20).
      icon = {},
      modifier = Modifier.testTag("explore.sourceBangumi"),
    ) {
      Text("Bangumi")
    }
    SegmentedButton(
      selected = selected == ExploreScreen.Source.ANILIST,
      onClick = { onSelect(ExploreScreen.Source.ANILIST) },
      shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
      icon = {},
      modifier = Modifier.testTag("explore.sourceAniList"),
    ) {
      Text("AniList")
    }
  }
}

/**
 * AC-91's period menu beside the tag menu: one button reading *Any time*, `2026` or `Fall 2026`
 * that opens a stock [DropdownMenu] of *Any time* and the years newest first from next year back to
 * 1990; choosing a year shows that year's *All year* and four seasons, and picking one closes the
 * menu with that period. A change restarts the presenter's paging and retitles the section.
 */
@Composable
private fun PeriodMenu(
  period: ExploreScreen.Period?,
  years: List<Int>,
  onSelect: (ExploreScreen.Period?) -> Unit,
) {
  var expanded by remember { mutableStateOf(false) }
  var chosenYear by remember { mutableStateOf<Int?>(null) }
  Box {
    FilledTonalButton(
      onClick = {
        chosenYear = null
        expanded = true
      },
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
      modifier = Modifier.testTag("explore.periodMenu"),
    ) {
      Text(
        text = period?.label ?: "Any time",
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    DropdownMenu(
      expanded = expanded,
      onDismissRequest = {
        expanded = false
        chosenYear = null
      },
    ) {
      val year = chosenYear
      if (year == null) {
        DropdownMenuItem(
          text = {
            Text(
              text = "Any time",
              color = selectedColor(period == null),
            )
          },
          onClick = {
            expanded = false
            onSelect(null)
          },
          modifier = Modifier.testTag("explore.period.anyTime"),
        )
        years.forEach { option ->
          DropdownMenuItem(
            text = {
              Text(
                text = option.toString(),
                color = selectedColor(period?.year == option),
              )
            },
            onClick = { chosenYear = option },
            modifier = Modifier.testTag("explore.period.year.$option"),
          )
        }
      } else {
        DropdownMenuItem(
          text = { Text("All year", color = selectedColor(period == ExploreScreen.Period(year))) },
          onClick = {
            expanded = false
            chosenYear = null
            onSelect(ExploreScreen.Period(year))
          },
          modifier = Modifier.testTag("explore.period.allYear"),
        )
        ExploreScreen.Season.entries.forEach { season ->
          val option = ExploreScreen.Period(year, season)
          DropdownMenuItem(
            text = { Text(season.label, color = selectedColor(period == option)) },
            onClick = {
              expanded = false
              chosenYear = null
              onSelect(option)
            },
            modifier = Modifier.testTag("explore.period.season.${season.name}"),
          )
        }
        DropdownMenuItem(
          text = { Text("Years") },
          onClick = { chosenYear = null },
          modifier = Modifier.testTag("explore.period.years"),
        )
      }
    }
  }
}

/**
 * Slice 2's tag menu (design.md §5.1): a 48dp tonal outlined menu button — stock
 * `OutlinedIconButton` in `filledTonalIconButtonColors` — opening a stock `DropdownMenu` of
 * *Popular* plus Kazumi's 15 tags, anchored beside the section header where Kazumi's app-bar title
 * opens its own (`popular_page.dart:198-201`). The chosen item reads `primary`, the way Kazumi's
 * `KazumiMenuItem` marks selection (`bean/widget/kazumi_menu.dart`).
 */
@Composable
private fun TagMenu(selectedTag: String?, onSelect: (String?) -> Unit) {
  var expanded by remember { mutableStateOf(false) }
  Box {
    OutlinedIconButton(
      onClick = { expanded = true },
      colors = IconButtonDefaults.filledTonalIconButtonColors(),
      modifier = Modifier.size(48.dp).testTag("explore.tagMenu"),
    ) {
      Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Choose a tag")
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      DropdownMenuItem(
        text = { Text("Popular", color = selectedColor(selectedTag == null)) },
        onClick = {
          expanded = false
          onSelect(null)
        },
      )
      ANIME_TAGS.forEach { tag ->
        DropdownMenuItem(
          text = { Text(tag, color = selectedColor(selectedTag == tag)) },
          onClick = {
            expanded = false
            onSelect(tag)
          },
        )
      }
    }
  }
}

/** Kazumi's selected menu item: `primary` text, everyone else the theme's own. */
@Composable
private fun selectedColor(selected: Boolean): Color =
  if (selected) MaterialTheme.colorScheme.primary else Color.Unspecified

/**
 * The whole tab as one scroll (§5.2's lead placement): the calendar section rides on top of the
 * same `LazyVerticalGrid` as the trending cards — full-span items for the calendar header, the day
 * selector and the day's row — so the calendar stays reachable however far the forever-loading
 * trending grid grows.
 */
@Composable
private fun ExploreGrid(state: ExploreScreen.State, columns: Int) {
  val gridState = rememberLazyGridState()
  val coverTransition = LocalCoverTransition.current
  // Kazumi asks for the next page within 200px of the end (popular_page.dart:53-56): the last row
  // being on screen with less than 200px of it still below the viewport's edge is that moment. The
  // presenter answers each ask at most once, so the flow may repeat itself while it stays near the
  // end waiting for a page.
  val nearEndPx = with(LocalDensity.current) { NEAR_END.toPx() }
  val isActiveScreen = coverTransition?.isActiveScreen != false
  LaunchedEffect(gridState, isActiveScreen) {
    if (!isActiveScreen) return@LaunchedEffect
    snapshotFlow { nearEnd(gridState.layoutInfo, nearEndPx) }
      .filter { it }
      .collect { state.eventSink(ExploreScreen.Event.LoadMore) }
  }
  LazyVerticalGrid(
    columns = GridCells.Fixed(columns),
    state = gridState,
    modifier = Modifier.fillMaxSize().testTag("explore.grid"),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item(span = { GridItemSpan(maxLineSpan) }) { CalendarSection(state) }
    item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader(state) }
    when {
      state.failed && state.cards.isEmpty() ->
        item(span = { GridItemSpan(maxLineSpan) }) { ErrorState(state) }
      state.cards.isEmpty() && !state.loading ->
        item(span = { GridItemSpan(maxLineSpan) }) { EmptyState() }
      else ->
        items(state.cards, key = { "${it.tracker.name}:${it.remoteId}" }) { row ->
          val coverKey = "explore:grid:${row.tracker.name}:${row.remoteId}"
          PosterCard(row, coverKey = coverKey, modifier = Modifier.fillMaxWidth()) {
            coverTransition?.arm(coverKey)
            state.eventSink(ExploreScreen.Event.Open(row.tracker, row.remoteId))
          }
        }
    }
  }
}

/**
 * §5.2's calendar section: the "This week" header, the 4dp bar while the one read is out, the day
 * selector, then the selected day's row — a horizontal row of poster cards, §12's Retry alone on a
 * failed read (the trending grid stays up), and the empty-day line when nothing airs.
 */
@Composable
private fun CalendarSection(state: ExploreScreen.State) {
  val calendar = state.calendar
  Column(Modifier.fillMaxWidth().testTag("explore.calendarSection")) {
    Text(
      text = CALENDAR_TITLE,
      style = MaterialTheme.typography.titleLarge,
      fontWeight = FontWeight.Bold,
      modifier = Modifier.padding(vertical = 8.dp).testTag("explore.calendarHeader"),
    )
    if (calendar.loading) {
      LinearProgressIndicator(
        modifier =
          Modifier.fillMaxWidth()
            .padding(bottom = 8.dp)
            .height(4.dp)
            .testTag("explore.calendarLoading"),
      )
    }
    DaySelector(calendar) { state.eventSink(ExploreScreen.Event.SelectDay(it)) }
    when {
      calendar.failed ->
        CalendarError(calendar.error) { state.eventSink(ExploreScreen.Event.RetryCalendar) }
      calendar.loading -> Unit
      else ->
        DayRow(calendar) { row ->
          state.eventSink(ExploreScreen.Event.Open(row.tracker, row.remoteId))
        }
    }
  }
}

/**
 * Kazumi's week selector (`timeline_week_selector.dart:28-66`): a 28dp-radius `surfaceContainerLow`
 * box with 4dp padding holding one snapped `LazyRow` of day pills — the selected label `onPrimary`
 * bold on a `primary` pill, the others `onSurfaceVariant` — each with the day's airing count
 * beneath.
 *
 * A day is never cut mid-glyph (the owner's phone review of 2026-12-20, where M3's
 * `ScrollableTabRow` centred the selected day and slid its neighbours under the rounded container's
 * edge, leaving a half-cut "hu"): each day fills exactly a seventh of the row's width (`1f /
 * DAYS_PER_WEEK`, one per day, all seven on screen) with 4dp inner padding, so a pill's glyphs sit
 * 4dp inside the item's own edges, and the row's snap fling (`rememberSnapFlingBehavior`) settles
 * every rest on whole-day boundaries — the only thing a cut can ever land in is padding. The
 * selected day is scrolled into view (`animateScrollToItem`) on first layout and on every selection
 * change, so *Today* is the pill on screen; selecting a day is a local redraw, the week was read
 * once.
 */
@Composable
private fun DaySelector(calendar: ExploreScreen.State.Calendar, onSelect: (Int) -> Unit) {
  val listState = rememberLazyListState()
  LaunchedEffect(calendar.selectedDay) {
    listState.animateScrollToItem((calendar.selectedDay - 1).coerceIn(0, DAYS_PER_WEEK - 1))
  }
  Box(
    modifier =
      Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(28.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerLow)
        .padding(4.dp)
        .testTag("explore.daySelector"),
  ) {
    LazyRow(
      state = listState,
      flingBehavior = rememberSnapFlingBehavior(lazyListState = listState),
      modifier = Modifier.fillMaxWidth().testTag("explore.dayStrip"),
    ) {
      items((1..DAYS_PER_WEEK).toList(), key = { it }) { day ->
        val selected = day == calendar.selectedDay
        val label = if (day == calendar.today) "Today" else dayLabel(day)
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(2.dp),
          modifier =
            Modifier.fillParentMaxWidth(1f / DAYS_PER_WEEK)
              .padding(horizontal = 4.dp, vertical = 6.dp)
              .clip(RoundedCornerShape(24.dp))
              .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
              .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(day) })
              .testTag("explore.dayTab." + label),
        ) {
          Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color =
              if (selected) {
                MaterialTheme.colorScheme.onPrimary
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant
              },
          )
          Text(
            text = calendar.days[day].orEmpty().size.toString(),
            style = MaterialTheme.typography.labelSmall,
            color =
              if (selected) {
                MaterialTheme.colorScheme.onPrimary
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant
              },
          )
        }
      }
    }
  }
}

/**
 * The selected day's airing row: one horizontal `LazyRow` of the same 0.65 poster cards at the
 * fixed ~120dp width (the lead's call), 8dp gaps — or the empty-day line when the day carries
 * nothing, an absent day key reading exactly like an empty one.
 */
@Composable
private fun DayRow(calendar: ExploreScreen.State.Calendar, onOpen: (SearchScreen.Row) -> Unit) {
  val coverTransition = LocalCoverTransition.current
  val rows = calendar.days[calendar.selectedDay].orEmpty()
  if (rows.isEmpty()) {
    Text(
      text = "Nothing airs on " + dayLabel(calendar.selectedDay),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(vertical = 8.dp).testTag("explore.calendarEmpty"),
    )
  } else {
    LazyRow(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("explore.calendarRow"),
    ) {
      items(rows.size) { index ->
        val row = rows[index]
        val coverKey =
          "explore:calendar:${calendar.selectedDay}:$index:${row.tracker.name}:${row.remoteId}"
        PosterCard(row, coverKey = coverKey, modifier = Modifier.width(DAY_CARD_WIDTH)) {
          coverTransition?.arm(coverKey)
          onOpen(row)
        }
      }
    }
  }
}

/**
 * §12's error state for the section's failed read (owner phone review 2026-12-20): a centered
 * sentence — why it failed, a rate limit's countdown among them, the presenter ticking the seconds
 * — with a text Retry, not a lone icon.
 */
@Composable
private fun CalendarError(error: ExploreScreen.Error?, onRetry: () -> Unit) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("explore.calendarError"),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = error?.message ?: CALENDAR_FAILED,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    FilledTonalButton(onClick = onRetry, modifier = Modifier.testTag("explore.calendarRetry")) {
      Text("Retry")
    }
  }
}

/**
 * The grid is within [nearEndPx] pixels of its end: the last row is on screen, mostly scrolled in.
 */
private fun nearEnd(info: LazyGridLayoutInfo, nearEndPx: Float): Boolean {
  val last = info.visibleItemsInfo.lastOrNull() ?: return false
  if (info.totalItemsCount == 0 || last.index < info.totalItemsCount - 1) return false
  return last.offset.y + last.size.height - info.viewportEndOffset < nearEndPx
}

private val NEAR_END = 200.dp

/**
 * §4's poster card: the art flush to the card's top corners at 0.65, then a footer whose title is
 * Kazumi `bangumi_card.dart`'s — w500, two lines (design §5.1). The headline is the row's own
 * native-first title, the owner's title preference; the localized one stays on the row for the flow
 * the tap opens.
 */
@Composable
private fun PosterCard(
  row: SearchScreen.Row,
  coverKey: String,
  modifier: Modifier = Modifier,
  onOpen: () -> Unit,
) {
  val coverShape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
  TonalCard(modifier = modifier.testTag("explore.posterCard")) {
    Column(Modifier.clickable(onClick = onOpen)) {
      Box(
        modifier =
          Modifier.fillMaxWidth()
            .aspectRatio(POSTER_RATIO)
            .sharedCover(coverKey, coverShape)
            .clip(coverShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .testTag("explore.cover"),
      ) {
        Cover(row)
      }
      Text(
        text = row.title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Medium,
        minLines = 2,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
      )
    }
  }
}

/** Kazumi's poster ratio (`bangumi_card.dart:25`), the alignment grid's own. */
private const val POSTER_RATIO = 0.65f

/** The cover art, or the title's first letter where the tracker sent none (AC-29). */
@Composable
private fun Cover(row: SearchScreen.Row) {
  val headline = row.title
  val context = LocalContext.current
  if (row.coverUrl.isNullOrBlank()) {
    Placeholder(headline)
  } else {
    SubcomposeAsyncImage(
      model =
        ImageRequest.Builder(context)
          .data(row.coverUrl)
          .memoryCacheKey(row.coverUrl)
          .placeholderMemoryCacheKey(row.coverUrl)
          .crossfade(true)
          .build(),
      contentDescription = headline,
      contentScale = ContentScale.Crop,
      modifier = Modifier.fillMaxSize(),
      loading = { Placeholder(headline) },
      error = { Placeholder(headline) },
    )
  }
}

/** A card with no art still reads as a card: the work's first letter on its own surface. */
@Composable
private fun Placeholder(title: String) {
  Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
    Text(
      text = title.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
      style = MaterialTheme.typography.displaySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.testTag(CoverImagePlaceholderTag),
    )
  }
}

/** §12's empty state: the badge, the line, no action — a fresh tab with no page yet on screen. */
@Composable
private fun EmptyState() {
  Column(
    modifier = Modifier.fillMaxWidth().padding(top = 96.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    StateBadge(icon = R.drawable.ic_nav_explore, description = "Nothing trending")
    Text(
      text = "No trending titles right now",
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.Bold,
    )
    Text(
      text = "The trending list came back empty. Check back later.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

/**
 * §12's error state (owner phone review 2026-12-20): the centered sentence the presenter mapped the
 * failure to — a rate limit's ticking countdown among them — and the one way forward, a text Retry.
 * No icon: the words say why.
 */
@Composable
private fun ErrorState(state: ExploreScreen.State) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(top = 96.dp).testTag("explore.error"),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(
      text = state.error?.message ?: TRENDING_FAILED,
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
      modifier = Modifier.padding(horizontal = 24.dp),
    )
    FilledTonalButton(
      onClick = { state.eventSink(ExploreScreen.Event.Retry) },
      modifier = Modifier.testTag("explore.retry"),
    ) {
      Text("Retry")
    }
  }
}

/** §12's icon badge: a `secondaryContainer` disc behind one glyph. */
@Composable
private fun StateBadge(icon: Int, description: String) {
  Box(
    modifier =
      Modifier.size(56.dp)
        .clip(RoundedCornerShape(28.dp))
        .background(MaterialTheme.colorScheme.secondaryContainer),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      painter = painterResource(icon),
      contentDescription = description,
      tint = MaterialTheme.colorScheme.onSecondaryContainer,
      modifier = Modifier.size(28.dp),
    )
  }
}
