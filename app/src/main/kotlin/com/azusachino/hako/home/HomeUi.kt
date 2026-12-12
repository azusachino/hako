package com.azusachino.hako.home

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.azusachino.hako.settings.GridSize
import com.azusachino.hako.ui.CoverImagePlaceholderTag
import com.azusachino.hako.ui.CoverImageTag
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

/**
 * AC-29 and AC-30's Library: the app bar's Add, the status tabs with their counts, the kind chips,
 * and the items as a cover grid. A cover opens the item; a long press logs one more and says which
 * one it logged, so the grid needs no other control. AC-38's pull-to-refresh is the grid's own
 * gesture, over the same one-shot pull the app start asks for (AC-14). AC-51: the grid carries no
 * import control — a collection is brought in from Settings → Trackers, which the empty state
 * names. AC-47: the grid's density and the progress badge are the owner's settings, read off the
 * state.
 *
 * The app bar is drawn here rather than through `HakoScreenScaffold` because this screen's bar
 * carries an action, which that scaffold has no parameter for; the insets are handled the same way
 * — the bar pads for the status bar, the shell pads for the navigation bar, and the scaffold adds
 * neither twice (AC-35).
 */
@CircuitInject(HomeScreen::class, AppScope::class)
@Inject
class HomeUi : Ui<HomeScreen.State> {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content(state: HomeScreen.State, modifier: Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    Scaffold(
      modifier = modifier.fillMaxSize(),
      contentWindowInsets = WindowInsets(0, 0, 0, 0),
      topBar = { LibraryBar(state) },
      snackbarHost = { SnackbarHost(snackbar) },
    ) { innerPadding ->
      PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = { state.eventSink(HomeScreen.Event.Refresh) },
        modifier = Modifier.fillMaxSize().padding(innerPadding),
      ) {
        LazyVerticalGrid(
          columns = GridCells.Adaptive(minSize = state.gridSize.minCellWidth()),
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(GRID_PADDING),
          verticalArrangement = Arrangement.spacedBy(CARD_SPACING),
          horizontalArrangement = Arrangement.spacedBy(CARD_SPACING),
        ) {
          if (state.cards.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { EmptyTab(state) }
          } else {
            items(state.cards, key = { it.id }) { card ->
              CoverCard(
                card = card,
                showProgress = state.progressBadges,
                onOpen = { state.eventSink(HomeScreen.Event.OpenItem(card.id)) },
                onIncrement = {
                  haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                  state.eventSink(HomeScreen.Event.Increment(card.id))
                  val logged = "${card.kind.unit()} ${card.progress + 1}"
                  scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(logged)
                  }
                },
              )
            }
          }
        }
      }
    }
  }
}

/** AC-29 and AC-30: the title, the way into the app's own add, then the tabs and chips. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryBar(state: HomeScreen.State) {
  Column {
    TopAppBar(
      title = { Text("Library") },
      actions = {
        IconButton(onClick = { state.eventSink(HomeScreen.Event.OpenAdd) }) {
          Icon(painterResource(R.drawable.ic_nav_add), contentDescription = "Add")
        }
      },
    )
    // AC-30: the five statuses in the order the owner reads them, each with what it holds now.
    PrimaryScrollableTabRow(
      selectedTabIndex = TABS.indexOf(state.status).coerceAtLeast(0),
      edgePadding = 16.dp,
    ) {
      TABS.forEach { status ->
        Tab(
          selected = status == state.status,
          onClick = { state.eventSink(HomeScreen.Event.SelectStatus(status)) },
          text = { Text("${status.label()} ${state.counts[status] ?: 0}") },
        )
      }
    }
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .horizontalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      FilterChip(
        selected = state.kind == null,
        onClick = { state.eventSink(HomeScreen.Event.SelectKind(null)) },
        label = { Text("All") },
      )
      Kind.entries.forEach { kind ->
        FilterChip(
          selected = state.kind == kind,
          onClick = { state.eventSink(HomeScreen.Event.SelectKind(kind)) },
          label = { Text(kind.label()) },
        )
      }
    }
  }
}

/**
 * AC-29's card: the cover under a scrim that carries the title, the progress as a tonal badge, and
 * the warning dot when a link still owes something (AC-12). Tapping opens the item and holding logs
 * one more, which is the whole of the card's own control. AC-47: the badge is drawn only while the
 * owner keeps progress badges on, so the cover is all a card shows when they are off.
 *
 * The cover is drawn here rather than with `CoverImage` for two reasons: this card's corners are
 * 10.dp where that composable clips to the theme's medium shape, and a card with no cover shows the
 * title's first letter where that one shows a generic icon. Coil's loading and error slots are the
 * same ones `CoverImage` uses: <https://coil-kt.github.io/coil/compose/>.
 */
@Composable
private fun CoverCard(
  card: HomeScreen.Card,
  showProgress: Boolean,
  onOpen: () -> Unit,
  onIncrement: () -> Unit,
) {
  val context = LocalContext.current
  Box(
    modifier =
      Modifier.fillMaxWidth()
        .aspectRatio(COVER_ASPECT_RATIO)
        .clip(RoundedCornerShape(CARD_CORNER))
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .combinedClickable(onClick = onOpen, onLongClick = onIncrement)
        .testTag(CoverImageTag),
  ) {
    if (card.coverUrl.isNullOrBlank()) {
      Placeholder(card.title)
    } else {
      SubcomposeAsyncImage(
        model = ImageRequest.Builder(context).data(card.coverUrl).crossfade(true).build(),
        contentDescription = card.title,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
        loading = { Placeholder(card.title) },
        error = { Placeholder(card.title) },
      )
    }
    Box(
      modifier =
        Modifier.align(Alignment.BottomCenter)
          .fillMaxWidth()
          .background(Brush.verticalGradient(SCRIM))
          .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
      Text(
        text = card.title,
        style = MaterialTheme.typography.labelLarge,
        color = Color.White,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (showProgress) {
      Text(
        text = card.progressLabel,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier =
          Modifier.align(Alignment.TopStart)
            .padding(6.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 6.dp, vertical = 2.dp),
      )
    }
    if (card.needsAttention) {
      Box(
        modifier =
          Modifier.align(Alignment.TopEnd)
            .padding(8.dp)
            .size(8.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.error)
            .testTag(AttentionDotTag)
            .semantics { contentDescription = "waiting to sync" },
      )
    }
  }
}

/**
 * AC-29: a card with no art still reads as a card — the work's first letter on its own surface,
 * never a hole in the grid.
 */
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

/**
 * AC-29's empty states: one icon and one line per tab, plus the one way to start a library when
 * there is nothing at all yet. AC-51: no import control — the line names where a collection is
 * brought in instead, which is Settings → Trackers.
 */
@Composable
private fun EmptyTab(state: HomeScreen.State) {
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
    Text(
      text = "Nothing in ${state.status.label()}",
      style = MaterialTheme.typography.bodyLarge,
    )
    if (state.emptyLibrary) {
      Button(onClick = { state.eventSink(HomeScreen.Event.OpenAdd) }) { Text("Add a title") }
      Text(
        text = "To bring in a collection, open Settings → Trackers",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/** AC-30: the tabs in the owner's order, which is not [Status]'s declaration order. */
private val TABS: List<Status> =
  listOf(Status.CURRENT, Status.PLANNING, Status.COMPLETED, Status.PAUSED, Status.DROPPED)

/** AC-30 and AC-9: the tab's name, then the unit a long press logs for that kind of item. */
private fun Status.label(): String =
  when (this) {
    Status.CURRENT -> "Current"
    Status.PLANNING -> "Planning"
    Status.COMPLETED -> "Completed"
    Status.PAUSED -> "Paused"
    Status.DROPPED -> "Dropped"
  }

private fun Kind.unit(): String =
  when (this) {
    Kind.ANIME -> "Episode"
    Kind.MANGA -> "Chapter"
    Kind.BOOK -> "Page"
  }

/** The tag the grid's warning dot carries, for the tests that read sync state off a card. */
const val AttentionDotTag: String = "card-needs-attention"

/**
 * AC-47: a grid size as the smallest width one card may take, which is what [GridCells.Adaptive]
 * turns into a column count. Compact fits more covers on a phone, Large fewer and bigger ones, and
 * Comfortable is the size the grid had before this was a setting.
 */
internal fun GridSize.minCellWidth(): Dp =
  when (this) {
    GridSize.COMPACT -> 96.dp
    GridSize.COMFORTABLE -> 108.dp
    GridSize.LARGE -> 136.dp
  }

private val SCRIM: List<Color> = listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f))

private val CARD_SPACING = 8.dp
private val GRID_PADDING = 12.dp
private val CARD_CORNER = 10.dp
private const val COVER_ASPECT_RATIO: Float = 2f / 3f
