package com.azusachino.hako.collection

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.azusachino.hako.R
import com.azusachino.hako.add.label
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.settings.CollectionTab
import com.azusachino.hako.settings.CollectionViewMode
import com.azusachino.hako.settings.GridSize
import com.azusachino.hako.settings.SortOrder
import com.azusachino.hako.shell.CollectionScreen
import com.azusachino.hako.shell.CollectionScreen.Event
import com.azusachino.hako.shell.LocalCoverTransition
import com.azusachino.hako.shell.sharedCover
import com.azusachino.hako.ui.CoverImagePlaceholderTag
import com.azusachino.hako.ui.components.PeriodDropdownMenu
import com.azusachino.hako.ui.components.PillTab
import com.azusachino.hako.ui.components.TabBar
import com.azusachino.hako.ui.components.TonalCard
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-65 and AC-66's full shelf: the pill status tabs with their live counts, the kind chips, the
 * count + Sort menu + inline expandable search + the stock segmented Grid/List toggle, and the
 * entries themselves — AC-66's clean-cover poster cards (metadata in a footer below the art, never
 * over it) or horizontal tonal list tiles. The shell's own flat top bar titles the tab, so this
 * screen draws no bar of its own. AC-38's pull-to-refresh wraps the shelf, over the same one-shot
 * pull the app start asks for.
 */
@CircuitInject(CollectionScreen::class, AppScope::class)
@Inject
class CollectionUi : Ui<CollectionScreen.State> {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content(state: CollectionScreen.State, modifier: Modifier) {
    // The inline search is expanded until the owner closes it; closing clears the query, which is
    // state the presenter owns — this flag only decides whether the field is drawn.
    var searching by rememberSaveable { mutableStateOf(state.query.isNotEmpty()) }

    Column(modifier.fillMaxSize()) {
      TabBar(
        tabs = TABS.map { tab -> PillTab(tab.label(), state.counts[tab] ?: 0) },
        selectedTab = TABS.indexOf(state.tab).coerceAtLeast(0),
        onSelect = { index -> state.eventSink(Event.SelectTab(TABS[index])) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      )
      PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = { state.eventSink(Event.Refresh) },
        modifier = Modifier.weight(1f).fillMaxWidth(),
      ) {
        Column(Modifier.fillMaxSize()) {
          FilterRow(
            state,
            searching,
            onSearching = { next ->
              searching = next
              if (!next) state.eventSink(Event.Query(""))
            },
          )
          if (searching) SearchField(state)
          KindChips(state)
          Shelf(state)
        }
      }
    }
  }
}

/** AC-65: the compact row — the visible count, the Sort menu, the search, the Grid/List toggle. */
@Composable
private fun FilterRow(
  state: CollectionScreen.State,
  searching: Boolean,
  onSearching: (Boolean) -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp, end = 0.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    PeriodMenuButton(state)
    SortMenu(state, Modifier.weight(1f))
    IconButton(
      onClick = { onSearching(!searching) },
      modifier = Modifier.testTag("collection.search").size(48.dp),
    ) {
      Icon(
        if (searching) Icons.Filled.Close else Icons.Filled.Search,
        contentDescription = if (searching) "Close search" else "Search",
      )
    }
    ViewToggle(state)
    DisplayOptionsMenu(state)
  }
}

/**
 * AC-96: the calendar period menu replacing the *N titles* count at the start of the filter row.
 * The tabs already carry the counts; this 48dp button opens the shared period menu with only the
 * years in the library under the chosen kind, plus *No date* when some work has none.
 */
@Composable
private fun PeriodMenuButton(state: CollectionScreen.State) {
  var expanded by remember { mutableStateOf(false) }
  Box {
    IconButton(
      onClick = { expanded = true },
      modifier = Modifier.testTag("collection.periodMenu").size(48.dp),
    ) {
      Icon(Icons.Filled.DateRange, contentDescription = "Release period")
    }
    PeriodDropdownMenu(
      expanded = expanded,
      period = state.period,
      years = state.years,
      offerSeasons = state.kind == Kind.ANIME,
      offerNoDate = state.hasUndated,
      tagPrefix = "collection.period",
      onDismiss = { expanded = false },
      onSelect = {
        expanded = false
        state.eventSink(Event.SelectPeriod(it))
      },
    )
  }
}

/**
 * AC-66's Grid/List toggle, the stock M3 `SingleChoiceSegmentedButtonRow` with icon-only segments:
 * the owner's phone review (2026-12-20) caught the text labels wrapping to "Gri d" when the row
 * squeezed the toggle, and an icon sized to its content cannot wrap. The stock `icon` slot is
 * emptied (`icon = {}`), what #74 did for Explore's source switch: M3's default draws a ✓ in the
 * selected segment and shoves the icon off-centre, and selection is already the container colour.
 * The label rides the segment as its content description, so the toggle is still the node the tests
 * and a screen reader read.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ViewToggle(state: CollectionScreen.State) {
  val options =
    listOf(
      CollectionViewMode.GRID to R.drawable.ic_nav_grid_view,
      CollectionViewMode.LIST to R.drawable.ic_nav_list,
    )
  SingleChoiceSegmentedButtonRow {
    options.forEachIndexed { index, (mode, icon) ->
      SegmentedButton(
        selected = state.viewMode == mode,
        onClick = { state.eventSink(Event.SelectView(mode)) },
        shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        // Selection reads only from the container colour: the stock icon slot would draw a ✓ in
        // the selected segment and shove the icon off-centre (owner phone review 2026-12-20).
        icon = {},
        modifier = Modifier.semantics { contentDescription = viewModeLabel(mode) },
        label = {
          Icon(
            painterResource(icon),
            contentDescription = null,
            modifier = Modifier.testTag("collection.viewIcon.${viewModeLabel(mode).lowercase()}"),
          )
        },
      )
    }
  }
}

/** The toggle segments' names, as the screen reader and the tests read them. */
private fun viewModeLabel(mode: CollectionViewMode): String =
  when (mode) {
    CollectionViewMode.GRID -> "Grid"
    CollectionViewMode.LIST -> "List"
  }

/** AC-65: the sort menu, the three orders the spec names. */
@Composable
private fun SortMenu(state: CollectionScreen.State, modifier: Modifier = Modifier) {
  Box(modifier = modifier) {
    var open by remember { mutableStateOf(false) }
    TextButton(
      onClick = { open = true },
      contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
      modifier =
        Modifier.testTag("collection.sort").semantics {
          contentDescription = sortLabel(state.sort)
        },
    ) {
      Text(sortTitle(state.sort), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      SortOrder.entries.forEach { order ->
        DropdownMenuItem(
          text = { Text(sortLabel(order)) },
          onClick = {
            open = false
            state.eventSink(Event.SelectSort(order))
          },
        )
      }
    }
  }
}

/**
 * AC-47 and AC-89: the shelf's own display menu beside the Grid/List switch — the three grid sizes
 * (disabled in list view, where no grid is drawn) and *Progress badges*, both written to the same
 * settings store Settings -> Collection writes, so the two always agree.
 */
@Composable
private fun DisplayOptionsMenu(state: CollectionScreen.State) {
  Box {
    var open by remember { mutableStateOf(false) }
    IconButton(
      onClick = { open = true },
      modifier = Modifier.testTag("collection.options").size(48.dp),
    ) {
      Icon(Icons.Filled.MoreVert, contentDescription = "Display options")
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      GridSize.entries.forEach { size ->
        DropdownMenuItem(
          text = { Text(gridSizeLabel(size)) },
          enabled = state.viewMode == CollectionViewMode.GRID,
          trailingIcon = {
            if (state.gridSize == size) {
              Icon(Icons.Filled.Check, contentDescription = "Selected")
            }
          },
          onClick = {
            open = false
            state.eventSink(Event.SelectGridSize(size))
          },
        )
      }
      DropdownMenuItem(
        text = { Text("Progress badges") },
        trailingIcon = {
          Switch(checked = state.progressBadges, onCheckedChange = null)
        },
        onClick = {
          open = false
          state.eventSink(Event.SetProgressBadges(!state.progressBadges))
        },
      )
    }
  }
}

/** AC-47: the density's name in the shelf's display menu. */
private fun gridSizeLabel(size: GridSize): String =
  when (size) {
    GridSize.COMPACT -> "Compact"
    GridSize.COMFORTABLE -> "Comfortable"
    GridSize.LARGE -> "Large"
  }

/** AC-65: the expandable inline search's field; closing it from here clears the query. */
@Composable
private fun SearchField(state: CollectionScreen.State) {
  val focusRequester = remember { FocusRequester() }
  val keyboard = LocalSoftwareKeyboardController.current
  // AC-96: focus lands in the field and the keyboard opens once when the search first opens; a
  // saved flag keeps a rotation, a tab change or Back from stealing focus again.
  var autoFocused by rememberSaveable { mutableStateOf(false) }
  LaunchedEffect(Unit) {
    if (!autoFocused) {
      autoFocused = true
      focusRequester.requestFocus()
      keyboard?.show()
    }
  }
  OutlinedTextField(
    value = state.query,
    onValueChange = { state.eventSink(Event.Query(it)) },
    modifier =
      Modifier.fillMaxWidth()
        .padding(horizontal = 16.dp)
        .focusRequester(focusRequester)
        .testTag("collection.searchField"),
    placeholder = { Text("Search titles in any language") },
    singleLine = true,
  )
}

/** AC-65: the kind chips — *All*, then each kind the trackers carry. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KindChips(state: CollectionScreen.State) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    // AC-96: the chosen period comes first with its clear mark; tapping the chip clears it.
    state.period?.let { period ->
      FilterChip(
        selected = true,
        onClick = { state.eventSink(Event.SelectPeriod(null)) },
        label = { Text(period.label) },
        trailingIcon = {
          Icon(
            Icons.Filled.Close,
            contentDescription = "Clear period",
            modifier = Modifier.size(18.dp),
          )
        },
        modifier = Modifier.testTag("collection.periodChip"),
      )
    }
    FilterChip(
      selected = state.kind == null,
      onClick = { state.eventSink(Event.SelectKind(null)) },
      label = { Text("All") },
    )
    Kind.entries.forEach { kind ->
      FilterChip(
        selected = state.kind == kind,
        onClick = { state.eventSink(Event.SelectKind(kind)) },
        label = { Text(kind.label()) },
      )
    }
    // AC-89: completed works stay out of *All* until this chip brings them back for this visit.
    if (state.tab == CollectionTab.ALL) {
      FilterChip(
        selected = state.showCompleted,
        onClick = { state.eventSink(Event.SetShowCompleted(!state.showCompleted)) },
        label = { Text("Completed") },
        modifier =
          Modifier.testTag("collection.showCompleted").semantics {
            contentDescription = "Show completed"
          },
      )
    }
  }
}

/** AC-66: the entries as AC-65's clean-cover poster grid or as horizontal tonal list tiles. */
@Composable
private fun Shelf(state: CollectionScreen.State) {
  val coverTransition = LocalCoverTransition.current
  when (state.viewMode) {
    CollectionViewMode.GRID ->
      LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = gridCellSize(state.gridSize)),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (!state.entries.isEmpty()) {
          items(state.entries, key = { it.id }) { entry ->
            val coverKey = "collection:grid:${entry.id}"
            PosterCard(
              entry = entry,
              coverKey = coverKey,
              progressBadges = state.progressBadges,
              onOpen = {
                coverTransition?.arm(coverKey)
                state.eventSink(Event.OpenItem(entry.id))
              },
              onSetStatus = { status -> state.eventSink(Event.SetStatus(entry.id, status)) },
            )
          }
        } else if (state.loaded) {
          // An empty shelf draws its state only once the library's first load has landed; before
          // it, the shelf is unknown and draws nothing (the return-to-Collection ghost).
          item(span = { GridItemSpan(maxLineSpan) }) { Empty(state) }
        }
      }
    CollectionViewMode.LIST ->
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (!state.entries.isEmpty()) {
          items(state.entries, key = { it.id }) { entry ->
            val coverKey = "collection:list:${entry.id}"
            ListTile(
              entry = entry,
              coverKey = coverKey,
              onOpen = {
                coverTransition?.arm(coverKey)
                state.eventSink(Event.OpenItem(entry.id))
              },
              onSetStatus = { status -> state.eventSink(Event.SetStatus(entry.id, status)) },
            )
          }
        } else if (state.loaded) {
          item { Empty(state) }
        }
      }
  }
}

/**
 * AC-66's clean-cover poster card: the art flush to the card's top corners, the title, the kind and
 * progress, and the status menu in a footer below the art — no scrim, no text over a cover.
 */
@Composable
private fun PosterCard(
  entry: CollectionScreen.Entry,
  coverKey: String,
  progressBadges: Boolean,
  onOpen: () -> Unit,
  onSetStatus: (Status) -> Unit,
) {
  val coverShape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
  val hasCover = !entry.coverUrl.isNullOrBlank()
  TonalCard(modifier = Modifier.fillMaxWidth().testTag("collection.posterCard")) {
    Column(Modifier.clickable(onClick = onOpen)) {
      Box(
        modifier =
          Modifier.fillMaxWidth()
            .aspectRatio(0.65f)
            .sharedCover(coverKey, coverShape)
            .clip(coverShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .testTag("collection.cover"),
        contentAlignment = Alignment.Center,
      ) {
        if (hasCover) {
          Cover(entry)
        } else {
          // AC-94: a tile with no cover names the work in its art area instead of drawing the
          // placeholder icon; the footer gives the title's space to keep the row one height.
          Text(
            entry.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(8.dp),
          )
        }
      }
      Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
        if (hasCover) {
          Text(
            entry.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            // The fixed two-line footer keeps every card in a row one height, the way Explore's
            // poster card does; a one-line title no longer shortens its card.
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        } else {
          // The empty two-line slot keeps the no-cover tile the same height as its covered
          // row-mate without repeating the title below the art.
          Text(
            text = "",
            style = MaterialTheme.typography.titleSmall,
            minLines = 2,
            maxLines = 2,
          )
        }
        // One meta row at a fixed height over the reserved title lines: nothing in the footer is
        // content-driven, so a long progress label can wrap (and a tall meta line can stretch its
        // card) no more — every card in a grid row measures the same.
        Row(
          modifier = Modifier.fillMaxWidth().height(MetaRowHeight),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            if (progressBadges) entry.progressLabel else entry.kind.label(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            // AC-89: a long progress label at Compact wraps to two lines; it is never ellipsized.
            maxLines = 2,
            overflow = TextOverflow.Clip,
            modifier = Modifier.weight(1f),
          )
          StatusMenu(entry, onSetStatus)
        }
      }
    }
  }
}

/**
 * AC-66's horizontal tonal list tile: an `80×120dp` cover beside the title, the status pill, the
 * kind and progress, and the status menu — one `surfaceContainerLow` row per entry.
 */
@Composable
private fun ListTile(
  entry: CollectionScreen.Entry,
  coverKey: String,
  onOpen: () -> Unit,
  onSetStatus: (Status) -> Unit,
) {
  val coverShape = RoundedCornerShape(8.dp)
  TonalCard(modifier = Modifier.fillMaxWidth().testTag("collection.listTile")) {
    Row(Modifier.clickable(onClick = onOpen).padding(12.dp), verticalAlignment = Alignment.Top) {
      if (!entry.coverUrl.isNullOrBlank()) {
        Box(
          modifier =
            Modifier.size(width = 80.dp, height = 120.dp)
              .sharedCover(coverKey, coverShape)
              .clip(coverShape)
              .background(MaterialTheme.colorScheme.surfaceVariant)
              .testTag("collection.cover"),
        ) {
          Cover(entry)
        }
        Spacer(Modifier.width(12.dp))
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          entry.title,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Surface(
          shape = RoundedCornerShape(50),
          color = MaterialTheme.colorScheme.secondaryContainer,
          contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
          Text(
            entry.status.label(),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
          )
        }
        Text(
          "${entry.kind.label()} · ${entry.progressLabel}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      StatusMenu(entry, onSetStatus)
    }
  }
}

/** The cover art, or one small media icon on the tonal surface where none was confirmed (AC-29). */
@Composable
private fun Cover(entry: CollectionScreen.Entry) {
  val context = LocalContext.current
  if (entry.coverUrl.isNullOrBlank()) {
    Placeholder()
  } else {
    SubcomposeAsyncImage(
      model =
        ImageRequest.Builder(context)
          .data(entry.coverUrl)
          .memoryCacheKey(entry.coverUrl)
          .placeholderMemoryCacheKey(entry.coverUrl)
          .crossfade(true)
          .build(),
      contentDescription = null,
      contentScale = ContentScale.Crop,
      modifier = Modifier.fillMaxSize(),
      loading = { Placeholder() },
      error = { Placeholder() },
    )
  }
}

/**
 * A card with no art still reads as a card: one small media glyph — the Material `image` symbol,
 * not the list icon the owner's round-2 review called out — at ~40% of the cover's width, tinted
 * `onSurfaceVariant` on the tonal surface (AC-29).
 */
@Composable
private fun Placeholder() {
  Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
    Icon(
      painter = painterResource(R.drawable.ic_cover_placeholder),
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.fillMaxWidth(0.4f).aspectRatio(1f).testTag(CoverImagePlaceholderTag),
    )
  }
}

/** US-4: the entry's status changed inline, through the repository's log step. */
@Composable
private fun StatusMenu(entry: CollectionScreen.Entry, onSetStatus: (Status) -> Unit) {
  Box {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = Modifier.size(MetaRowHeight)) {
      Icon(Icons.Filled.MoreVert, contentDescription = "Status of ${entry.title}")
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      STATUS_ORDER.forEach { status ->
        DropdownMenuItem(
          text = { Text(status.label()) },
          onClick = {
            open = false
            onSetStatus(status)
          },
        )
      }
    }
  }
}

/**
 * AC-47 and AC-89: the grid's minimum cell width per density. On a 412dp-wide phone the shelf's
 * 12dp padding and 8dp gutters leave room for 4 columns Compact, 3 Comfortable and 2 Large.
 */
private fun gridCellSize(size: GridSize): Dp =
  when (size) {
    GridSize.COMPACT -> 80.dp
    GridSize.COMFORTABLE -> 108.dp
    GridSize.LARGE -> 170.dp
  }

/** AC-65: an empty tab, or an empty library with the one way to start one. */
@Composable
private fun Empty(state: CollectionScreen.State) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Icon(
      painter = painterResource(R.drawable.ic_nav_library),
      contentDescription = null,
      modifier = Modifier.size(48.dp),
      tint = MaterialTheme.colorScheme.primary,
    )
    if (state.hiddenCompletedMatches > 0) {
      // AC-89: a search that only matches completed works inside the period says so and offers to
      // show them.
      Text(
        text =
          if (state.query.isBlank()) "Completed works are hidden"
          else "Only completed works match this search",
        style = MaterialTheme.typography.bodyLarge,
      )
      TextButton(onClick = { state.eventSink(Event.SetShowCompleted(true)) }) {
        Text("Show completed works")
      }
    } else if (state.needsShowCompletedAndClearPeriod && state.period != null) {
      // AC-96: completed works match only outside the period, so the empty shelf says so and its
      // one action does both things it takes to draw them.
      Text(
        text =
          if (state.query.isBlank()) "Completed works outside ${state.period.label} are hidden"
          else "Completed works outside ${state.period.label} match this search",
        style = MaterialTheme.typography.bodyLarge,
      )
      TextButton(
        onClick = {
          state.eventSink(Event.SetShowCompleted(true))
          state.eventSink(Event.SelectPeriod(null))
        },
      ) {
        Text("Show completed works and clear period")
      }
    } else if (state.emptyByPeriod && state.period != null) {
      // AC-96: a search or tab left empty by the period says so and offers to clear it.
      Text(
        text =
          if (state.query.isBlank()) "Nothing in ${state.period.label}"
          else "Nothing in ${state.period.label} matches this search",
        style = MaterialTheme.typography.bodyLarge,
      )
      TextButton(onClick = { state.eventSink(Event.SelectPeriod(null)) }) {
        Text("Clear period")
      }
    } else {
      Text(
        text =
          if (state.emptyLibrary) "Nothing on the shelf yet" else "Nothing in ${state.tab.label()}",
        style = MaterialTheme.typography.bodyLarge,
      )
      if (state.emptyLibrary) {
        Text(
          text = "To bring in a collection, open Settings → Trackers",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

/** AC-65: the tabs in the owner's order — `All`, then the five statuses. */
private val TABS: List<CollectionTab> = CollectionTab.entries.toList()

/** The poster card footer's fixed meta row height, sized to its `40dp` status menu button. */
private val MetaRowHeight = 40.dp

/** AC-65: the statuses a menu offers, in the order the owner reads them. */
private val STATUS_ORDER: List<Status> =
  listOf(Status.CURRENT, Status.PLANNING, Status.COMPLETED, Status.PAUSED, Status.DROPPED)

private fun CollectionTab.label(): String =
  when (this) {
    CollectionTab.ALL -> "All"
    CollectionTab.CURRENT -> "Current"
    CollectionTab.PLANNING -> "Planning"
    CollectionTab.COMPLETED -> "Completed"
    CollectionTab.PAUSED -> "Paused"
    CollectionTab.DROPPED -> "Dropped"
  }

private fun Status.label(): String =
  when (this) {
    Status.CURRENT -> "Current"
    Status.PLANNING -> "Planning"
    Status.COMPLETED -> "Completed"
    Status.PAUSED -> "Paused"
    Status.DROPPED -> "Dropped"
  }

/** AC-65 and AC-96: the sort button's visible order alone. */
private fun sortTitle(order: SortOrder): String =
  when (order) {
    SortOrder.LAST_UPDATED -> "Last updated"
    SortOrder.TITLE -> "Title"
    SortOrder.PROGRESS -> "Progress"
  }

/** AC-96: the sort button's content description keeps the *Sort:* prefix. */
private fun sortLabel(order: SortOrder): String = "Sort: ${sortTitle(order)}"
