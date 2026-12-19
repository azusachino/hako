package com.azusachino.hako.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.azusachino.hako.R
import com.azusachino.hako.search.SearchScreen
import com.azusachino.hako.ui.CoverImagePlaceholderTag
import com.azusachino.hako.ui.components.TonalCard
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.filter

/**
 * design.md §5.1 and §14 slices 1–2: the Explore tab's trending section. A section header — its
 * title reads *Trending on Bangumi*, or the chosen tag — with a 4dp `LinearProgressIndicator` while
 * any page is out, then Kazumi's popular grid — 3 columns in portrait, 5 at 600dp, 6 at 840dp
 * (`popular_page.dart:127-132`), 8dp cross / 6dp main gaps — of §4's 0.65 poster cards with a w500
 * two-line title, the native name first (the owner's title preference). The header carries slice
 * 2's tag menu: a 48dp tonal outlined menu button opening a stock `DropdownMenu` of *Popular* plus
 * Kazumi's 15 `defaultAnimeTags` (`constants.dart:206-222`), where its app-bar title opens one
 * (`popular_page.dart:198-201`). The next page is asked within ~200px of the grid's end
 * (`popular_page.dart:53-56`); §12's empty and error states cover a fresh tab and a failed first
 * page, with Retry — whichever source is on screen. The shell's top bar titles the tab and carries
 * its search glyph, so this screen draws no bar of its own.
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
      Column(Modifier.fillMaxSize()) {
        SectionHeader(state)
        when {
          state.failed && state.cards.isEmpty() -> ErrorState(state)
          state.cards.isEmpty() && !state.loading -> EmptyState()
          else -> TrendingGrid(state, columns)
        }
      }
    }
  }
}

/**
 * Kazumi's popular grid: 5 columns at the 600dp window break, 6 at 840 (`constants.dart:68-70`).
 */
private val TABLET = 600.dp

private val WIDE_TABLET = 840.dp

/** The header's title while no tag is chosen — Kazumi's 热门番组. */
private const val TRENDING_TITLE = "Trending on Bangumi"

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

/** The section title, and the 4dp bar that stands for the first page and for every load-more. */
@Composable
private fun SectionHeader(state: ExploreScreen.State) {
  Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = state.selectedTag ?: TRENDING_TITLE,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.weight(1f).testTag("explore.sectionHeader"),
      )
      TagMenu(state.selectedTag) { state.eventSink(ExploreScreen.Event.SelectTag(it)) }
    }
    if (state.loading || state.loadingMore) {
      LinearProgressIndicator(
        modifier =
          Modifier.fillMaxWidth().padding(top = 8.dp).height(4.dp).testTag("explore.loading"),
      )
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

@Composable
private fun TrendingGrid(state: ExploreScreen.State, columns: Int) {
  val gridState = rememberLazyGridState()
  // Kazumi asks for the next page within 200px of the end (popular_page.dart:53-56): the last row
  // being on screen with less than 200px of it still below the viewport's edge is that moment. The
  // presenter answers each ask at most once, so the flow may repeat itself while it stays near the
  // end waiting for a page.
  val nearEndPx = with(LocalDensity.current) { NEAR_END.toPx() }
  LaunchedEffect(gridState) {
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
    items(state.cards, key = { "${it.tracker.name}:${it.remoteId}" }) { row ->
      PosterCard(row) { state.eventSink(ExploreScreen.Event.Open(row.tracker, row.remoteId)) }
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
 * Kazumi `bangumi_card.dart`'s — w500, two lines (design §5.1). The headline is the native name,
 * the owner's title preference; the localized one stays on the row for the flow the tap opens.
 */
@Composable
private fun PosterCard(row: SearchScreen.Row, onOpen: () -> Unit) {
  TonalCard(modifier = Modifier.fillMaxWidth().testTag("explore.posterCard")) {
    Column(Modifier.clickable(onClick = onOpen)) {
      Box(
        modifier =
          Modifier.fillMaxWidth()
            .aspectRatio(POSTER_RATIO)
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .testTag("explore.cover"),
      ) {
        Cover(row)
      }
      Text(
        text = row.originalTitle ?: row.title,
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
  val headline = row.originalTitle ?: row.title
  val context = LocalContext.current
  if (row.coverUrl.isNullOrBlank()) {
    Placeholder(headline)
  } else {
    SubcomposeAsyncImage(
      model = ImageRequest.Builder(context).data(row.coverUrl).crossfade(true).build(),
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
      text = "Bangumi's trending list came back empty. Check back later.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

/** §12's error state: the badge, the line, and the one way forward — Retry. */
@Composable
private fun ErrorState(state: ExploreScreen.State) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(top = 96.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    StateBadge(icon = R.drawable.ic_nav_sync, description = "Trending failed to load")
    Text(
      text = "Trending did not load",
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.Bold,
    )
    Text(
      text = "Bangumi could not be reached just now.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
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
