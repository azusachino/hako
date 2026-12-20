package com.azusachino.hako.item

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.azusachino.hako.R
import com.azusachino.hako.add.label
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.tracking.TrackingSheet
import com.azusachino.hako.ui.CoverImage
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-63's Detail page, rebuilt after Mihon's manga screen (owner decision 2026-12-20: "the detail
 * page was shit, I'd prefer mihon fashion" — structure and geometry copied, not its code):
 *
 * - the header (`MangaInfoBox`): the cover blurred full-bleed behind at Mihon's alpha 0.2 with a
 *   vertical gradient into `background`; the `100dp` 2:3 rounded cover beside the `titleLarge`
 *   title, the other names and 16dp-icon info rows (kind · progress, air date · platform and the
 *   Bangumi rating from docs/spec.md's subject data once it is read);
 * - the action row (`MangaActionRow`): equal-width icon-over-label buttons — Status (the current
 *   status label; opens the existing status menu), Tracking ("N trackers", primary when ≥ 1 linked;
 *   opens AC-64's sheet) and Bangumi (the subject page in the browser, hidden without a Bangumi
 *   link);
 * - the description (`ExpandableMangaDescription`): the subject summary collapsed to 3 lines under
 *   a gradient and chevron, tap to expand, and the tags as `bodySmall` chips — a `LazyRow`
 *   collapsed, a flow expanded — hidden whole until the subject read lands (no loading flashes:
 *   nothing draws for a section before its first data);
 * - the episode list (Mihon's chapter list, anime with a known total): one "N episodes" header and
 *   one row per episode, a check and dimmed text for the ones progress passed; tapping row k sets
 *   progress to k exactly (downward through rule 4's exact write). Manga and books keep the compact
 *   progress control instead of a list;
 * - Related works and Activity under Mihon's section headers.
 *
 * Everything scrolls as one [LazyColumn], edge to edge: the backdrop runs under the status bar
 * while the content is inset horizontally, and the shell above already pads the bottom navigation
 * bar (AC-35). The page draws its own transparent app bar — Mihon's toolbar: the title fades in and
 * the bar takes the background colour only once the header scrolled away.
 *
 * The blurred backdrop is Compose's own `Modifier.blur`, which needs API 31 and hako's minSdk is
 * 33: <https://developer.android.com/develop/ui/compose/graphics/images/modifier#blur>.
 */
@OptIn(ExperimentalMaterial3Api::class)
@CircuitInject(ItemScreen::class, AppScope::class)
@Inject
class ItemUi : Ui<ItemScreen.State> {
  @Composable
  override fun Content(state: ItemScreen.State, modifier: Modifier) {
    val back = { state.eventSink(ItemScreen.Event.Back) }
    // AC-64: the Tracking sheet is this visit's view state, as Home's triage sheet is.
    var trackingOpen by rememberSaveable { mutableStateOf(false) }
    // Mihon's toolbar: title and bar background keyed to whether the header is still on screen.
    val listState = rememberLazyListState()
    val headerVisible by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 } }
    val headerScrolled by remember { derivedStateOf { listState.firstVisibleItemScrollOffset > 0 } }
    val titleAlpha by
      animateFloatAsState(if (headerVisible) 0f else 1f, label = "item-toolbar-title")
    val barAlpha by
      animateFloatAsState(
        if (!headerVisible || headerScrolled) 1f else 0f,
        label = "item-toolbar-bar",
      )

    Box(modifier = modifier.fillMaxSize()) {
      LazyColumn(
        state = listState,
        modifier =
          Modifier.fillMaxSize()
            // The shell pads the bottom navigation bar, so only the sides are added here (AC-35).
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        contentPadding = PaddingValues(bottom = 24.dp),
      ) {
        item(key = "header") { Header(state) }
        if (state.loaded && state.gone) {
          item(key = "gone") { Gone() }
        } else if (state.loaded) {
          // The item is unknown until the library's first emission: nothing draws but the empty
          // header frame — not the "(untitled)" headline, not the *gone* ghost (the owner's phone
          // review of 2026-12-20, round 3).
          item(key = "actions") {
            ActionRow(state, onOpenTracking = { trackingOpen = true })
          }
          // The episode list carries progress for an anime with a known total; every other shape
          // keeps the compact control (manga and books always do).
          val episodes = state.kind == Kind.ANIME && state.total != null
          if (!episodes) {
            item(key = "progress") { CompactProgress(state) }
          }
          if (state.subject?.describable == true) {
            item(key = "description") { Description(state.subject) }
          }
          if (episodes) {
            item(key = "episodes-header") { EpisodesHeader(state.total!!) }
            items(count = state.total!!, key = { k -> "episode:$k" }) { k ->
              EpisodeRow(number = k + 1, watched = k < state.progress, sink = state.eventSink)
            }
          }
          // AC-32: nothing to show is nothing drawn, so an item with no relations has no section,
          // and a still-running read draws nothing either — no placeholders, no flash.
          if (state.related.shown) {
            item(key = "related-title") { SectionHeader("Related") }
            item(key = "related") { RelatedSection(state.related, state.eventSink) }
          }
          // AC-63: the item's own recent activity, newest first; no rows, no section.
          if (state.activity.isNotEmpty()) {
            item(key = "activity-title") { SectionHeader("Activity") }
            items(state.activity, key = { row -> "${row.timestamp}-${row.summary}" }) { row ->
              Box(Modifier.padding(bottom = 8.dp)) { ActivityRow(row) }
            }
          }
        }
      }
      TopAppBar(
        title = {
          Text(
            text = state.title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.alpha(titleAlpha),
          )
        },
        navigationIcon = {
          IconButton(onClick = back) {
            Icon(painterResource(R.drawable.ic_nav_back), contentDescription = "Back")
          }
        },
        actions = { OverflowMenu(state) },
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background.copy(alpha = barAlpha),
          ),
        modifier = Modifier.align(Alignment.TopStart),
      )
    }
    if (trackingOpen) {
      TrackingSheet(state = state.tracking, onDismiss = { trackingOpen = false })
    }
    state.correcting?.let { correction -> CorrectionDialog(correction, state.eventSink) }
  }
}

/**
 * AC-63's header (`MangaInfoBox`): the cover blurred full-bleed behind — Mihon's alpha 0.2 and a
 * gradient into `background` — and, over it, the sharp `100dp` 2:3 cover beside the titles and the
 * 16dp-icon info rows. Before the library's first emission the item is unknown: the frame draws its
 * backdrop alone (the owner's phone review of 2026-12-20, round 3).
 */
@Composable
private fun Header(state: ItemScreen.State) {
  // Mihon hoists the gradient colors out of the draw lambda: a `drawWithContent` block is not a
  // composable context, so the background color is read here, once per draw pass.
  val backdropGradientColors = listOf(Color.Transparent, MaterialTheme.colorScheme.background)
  Box(modifier = Modifier.fillMaxWidth().heightIn(min = HeaderHeight)) {
    if (state.coverUrl != null) {
      AsyncImage(
        model =
          ImageRequest.Builder(LocalContext.current).data(state.coverUrl).crossfade(true).build(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier =
          Modifier.matchParentSize()
            .drawWithContent {
              drawContent()
              drawRect(brush = Brush.verticalGradient(colors = backdropGradientColors))
            }
            .blur(BackdropBlur)
            .alpha(BackdropAlpha),
      )
    }
    if (state.loaded) {
      Row(
        modifier =
          Modifier.align(Alignment.BottomStart)
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(start = 16.dp, end = 16.dp, top = 64.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Bottom,
      ) {
        Cover(coverUrl = state.coverUrl, title = state.title)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
          Text(
            text = state.title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Medium,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
          )
          state.otherTitles.take(2).forEach { other ->
            Text(
              text = other,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
          InfoRow(
            icon = { Icon(painterResource(R.drawable.ic_info_kind), null, Modifier.size(16.dp)) },
            text = state.infoLine(),
          )
          val subject = state.subject
          if (subject != null && (subject.date != null || subject.platform != null)) {
            InfoRow(
              icon = {
                Icon(painterResource(R.drawable.ic_info_airdate), null, Modifier.size(16.dp))
              },
              text = listOfNotNull(subject.date, subject.platform).joinToString(" · "),
            )
          }
          if (subject?.score != null) {
            InfoRow(
              icon = {
                Icon(painterResource(R.drawable.ic_info_rating), null, Modifier.size(16.dp))
              },
              text = "Bangumi ${subject.score}",
            )
          }
        }
      }
    }
  }
}

/** One 16dp-icon info row — Mihon's `MangaContentInfo` rows, hako's own facts. */
@Composable
private fun InfoRow(icon: @Composable () -> Unit, text: String) {
  Row(
    modifier = Modifier.alpha(SecondaryAlpha),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    icon()
    Text(
      text = text,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

/**
 * AC-63's sharp cover: `100dp` wide at 2:3 — Mihon's `MangaCover.Book` geometry — rounded, or the
 * title's first letter when no link confirmed one.
 */
@Composable
private fun Cover(coverUrl: String?, title: String) {
  Box(
    modifier =
      Modifier.width(CoverWidth)
        .aspectRatio(POSTER_ASPECT_RATIO)
        .clip(MaterialTheme.shapes.medium)
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .testTag("item.poster"),
    contentAlignment = Alignment.Center,
  ) {
    if (coverUrl.isNullOrBlank()) {
      Text(
        text = title.trim().take(1).uppercase(),
        style = MaterialTheme.typography.displaySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      AsyncImage(
        model = ImageRequest.Builder(LocalContext.current).data(coverUrl).crossfade(true).build(),
        contentDescription = title,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
    }
  }
}

/**
 * AC-63's action row (`MangaActionRow`): equal-width icon-over-label buttons — Status, Tracking,
 * Bangumi — primary where the thing they name is live: the status always is, tracking once ≥ 1
 * tracker is linked, and Bangumi, an outward link, never. The Bangumi button is hidden when the
 * item has no Bangumi link.
 */
@Composable
private fun ActionRow(state: ItemScreen.State, onOpenTracking: () -> Unit) {
  var statusMenuOpen by remember { mutableStateOf(false) }
  val uriHandler = LocalUriHandler.current
  Row(
    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, end = 16.dp),
  ) {
    Box(modifier = Modifier.weight(1f)) {
      ActionButton(
        title = state.status.label(),
        color = MaterialTheme.colorScheme.primary,
        onClick = { statusMenuOpen = true },
        modifier = Modifier.fillMaxWidth().testTag("item.status"),
      ) {
        Icon(imageVector = Icons.Filled.CheckCircle, contentDescription = null, tint = it)
      }
      DropdownMenu(expanded = statusMenuOpen, onDismissRequest = { statusMenuOpen = false }) {
        Status.entries.forEach { status ->
          DropdownMenuItem(
            text = { Text(status.label()) },
            onClick = {
              statusMenuOpen = false
              state.eventSink(ItemScreen.Event.SetStatus(status))
            },
            trailingIcon = {
              if (status == state.status) {
                Icon(Icons.Filled.Check, contentDescription = null)
              }
            },
          )
        }
      }
    }
    ActionButton(
      title = state.trackingLabel(),
      color =
        if (state.trackers.isEmpty()) {
          MaterialTheme.colorScheme.onSurface.restingAction()
        } else {
          MaterialTheme.colorScheme.primary
        },
      onClick = onOpenTracking,
      modifier = Modifier.weight(1f).fillMaxWidth().testTag("item.tracking"),
    ) {
      Icon(
        imageVector = if (state.trackers.isEmpty()) Icons.Filled.Refresh else Icons.Filled.Check,
        contentDescription = null,
        tint = it,
      )
    }
    if (state.bangumiId != null) {
      ActionButton(
        title = "Bangumi",
        color = MaterialTheme.colorScheme.onSurface.restingAction(),
        onClick = { uriHandler.openUri("https://bgm.tv/subject/${state.bangumiId}") },
        modifier = Modifier.weight(1f).fillMaxWidth(),
      ) {
        Icon(painterResource(R.drawable.brand_bangumi), null, Modifier.size(20.dp), it)
      }
    }
  }
}

/**
 * Mihon's `MangaActionButton`: one equal-width `TextButton`, the 20dp icon over the 12sp label. The
 * colour is the icon's and the label's at once, so the lambda paints with the one [color].
 */
@Composable
private fun ActionButton(
  title: String,
  color: Color,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  icon: @Composable (Color) -> Unit = {},
) {
  TextButton(onClick = onClick, modifier = modifier) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
      Box(modifier = Modifier.size(20.dp), contentAlignment = Alignment.Center) { icon(color) }
      Spacer(Modifier.height(4.dp))
      Text(text = title, color = color, fontSize = 12.sp, textAlign = TextAlign.Center)
    }
  }
}

/** The row's resting colour — Mihon's `onSurface` at its disabled alpha. */
private fun Color.restingAction(): Color = copy(alpha = DisabledAlpha)

/**
 * AC-10's compact progress control — the page's control for manga and books, and for an anime whose
 * total is unknown: the label, which opens *correct progress* (rule 4), centered with the + control
 * after it, both on the page's `40dp` grid. At a known total the + disables: the count has nowhere
 * to go. An anime with a known total draws the episode rows instead.
 */
@Composable
private fun CompactProgress(state: ItemScreen.State) {
  Column(
    modifier = Modifier.padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
      Text(
        text = state.progressLine(),
        style = MaterialTheme.typography.titleLarge,
        modifier =
          Modifier.clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = "Correct progress") {
              state.eventSink(ItemScreen.Event.StartCorrection)
            }
            .padding(horizontal = 8.dp, vertical = 4.dp),
      )
      Spacer(Modifier.width(8.dp))
      FilledTonalIconButton(
        onClick = { state.eventSink(ItemScreen.Event.Increment) },
        enabled = state.total?.let { total -> state.progress < total } ?: true,
        modifier = Modifier.size(ControlHeight).testTag("item.increment"),
      ) {
        Icon(Icons.Filled.Add, contentDescription = "Add one")
      }
    }
    if (state.total != null) {
      LinearProgressIndicator(
        progress = { (state.progress.toFloat() / state.total.toFloat()).coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
      )
    }
  }
}

/**
 * docs/spec.md's description section (`ExpandableMangaDescription`): the subject's summary — 3
 * lines collapsed under a gradient and a chevron, tap to expand — and the tags as `bodySmall`
 * chips, a scrolling row collapsed and a flow expanded. Drawn only once the subject read landed: no
 * section, no placeholder, until its first data.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Description(subject: ItemScreen.Subject) {
  var expanded by rememberSaveable { mutableStateOf(false) }
  Column(
    modifier =
      Modifier.padding(top = 8.dp).animateContentSize().fillMaxWidth().padding(horizontal = 16.dp),
  ) {
    if (subject.summary.isNotBlank()) {
      Box(modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }) {
        Text(
          text = subject.summary,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = SecondaryAlpha),
          maxLines = if (expanded) Int.MAX_VALUE else CollapsedLines,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.fillMaxWidth(),
        )
        if (!expanded) {
          Box(
            modifier =
              Modifier.align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(ChevronScrim)
                .background(
                  Brush.verticalGradient(
                    0f to Color.Transparent,
                    1f to MaterialTheme.colorScheme.background,
                  ),
                ),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Filled.KeyboardArrowDown,
              contentDescription = "Expand",
              tint = MaterialTheme.colorScheme.onSurface,
            )
          }
        }
      }
    }
    if (subject.tags.isNotEmpty()) {
      Box(modifier = Modifier.padding(top = 8.dp)) {
        if (expanded) {
          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            subject.tags.forEach { tag -> TagChip(tag) }
          }
        } else {
          LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            items(subject.tags) { tag -> TagChip(tag) }
          }
        }
      }
    }
  }
}

/** Mihon's `TagsChip`: one `SuggestionChip`, the tag in `bodySmall`. */
@Composable
private fun TagChip(text: String) {
  SuggestionChip(
    onClick = {},
    label = { Text(text = text, style = MaterialTheme.typography.bodySmall) },
  )
}

/**
 * Mihon's chapter list, as the anime's episode list: one header — "N episodes" — then one row per
 * episode, each tap setting progress there.
 */
@Composable
private fun EpisodesHeader(total: Int) {
  Text(
    text = "$total episodes",
    style = MaterialTheme.typography.titleMedium,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
  )
}

/** One episode row: "Episode k", a check and dimmed text once progress passed it. */
@Composable
private fun EpisodeRow(number: Int, watched: Boolean, sink: (ItemScreen.Event) -> Unit) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 40.dp)
        .clickable(onClickLabel = "Set progress to $number") {
          sink(ItemScreen.Event.SetProgress(number))
        }
        .padding(horizontal = 16.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    // One leading slot either way, so a watched row's title never shifts.
    Box(modifier = Modifier.size(20.dp), contentAlignment = Alignment.Center) {
      if (watched) {
        Icon(
          imageVector = Icons.Filled.Check,
          contentDescription = "Episode $number watched",
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(20.dp),
        )
      }
    }
    Text(
      text = "Episode $number",
      style = MaterialTheme.typography.bodyMedium,
      color =
        if (watched) {
          MaterialTheme.colorScheme.onSurface.copy(alpha = SecondaryAlpha)
        } else {
          MaterialTheme.colorScheme.onSurface
        },
      modifier = Modifier.weight(1f),
    )
  }
}

/** AC-63: Mihon's section headers — one `titleMedium` line on the chapter header's padding. */
@Composable
private fun SectionHeader(text: String) {
  Text(
    text = text,
    style = MaterialTheme.typography.titleMedium,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
  )
}

/** AC-63's overflow: *Remove from Collection* — rule 11's local-only delete, behind a menu. */
@Composable
private fun OverflowMenu(state: ItemScreen.State) {
  var open by remember { mutableStateOf(false) }
  Box {
    IconButton(onClick = { open = true }, modifier = Modifier.testTag("item.overflow")) {
      Icon(Icons.Filled.MoreVert, contentDescription = "More options")
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      DropdownMenuItem(
        text = { Text("Remove from Collection") },
        onClick = {
          open = false
          state.eventSink(ItemScreen.Event.Remove)
        },
      )
    }
  }
}

/**
 * AC-63: one of the item's own activity rows — the action's summary and the badge its source earns.
 */
@Composable
private fun ActivityRow(row: ItemScreen.ActivityRow) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(imageVector = row.source.icon(), contentDescription = null, tint = row.source.tint())
    Text(
      text = row.summary,
      style = MaterialTheme.typography.bodyMedium,
      modifier = Modifier.weight(1f),
    )
    Text(
      text = row.badge,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

/** One icon per activity source, so a pull reads differently from a local log. */
private fun ActivitySource.icon(): ImageVector =
  when (this) {
    ActivitySource.LOCAL -> Icons.Filled.CheckCircle
    ActivitySource.CORRECTION -> Icons.Filled.Warning
    ActivitySource.REMOTE_PULL -> Icons.Filled.Refresh
  }

/** AC-63: the colour an activity source is drawn in — a correction reads as a warning. */
@Composable
private fun ActivitySource.tint(): Color =
  when (this) {
    ActivitySource.LOCAL -> MaterialTheme.colorScheme.primary
    ActivitySource.CORRECTION -> MaterialTheme.colorScheme.error
    ActivitySource.REMOTE_PULL -> MaterialTheme.colorScheme.tertiary
  }

/**
 * AC-32's section: a horizontal row of related works — the cover, the title and the tracker's own
 * relation label — where a card with a check badge is already in the library. A failed read is one
 * line and one Retry; a still-running read draws nothing (no placeholders).
 */
@Composable
private fun RelatedSection(related: ItemScreen.Related, sink: (ItemScreen.Event) -> Unit) {
  when {
    related.failed ->
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text("Couldn't load related works", style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { sink(ItemScreen.Event.RetryRelated) }) { Text("Retry") }
      }
    else ->
      LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        items(related.cards, key = { card -> "${card.tracker.name}:${card.remoteId}" }) { card ->
          RelatedCardItem(card = card, sink = sink)
        }
      }
  }
}

/**
 * AC-32: one related work — its cover, its title, its relation label and, linked, a check badge.
 */
@Composable
private fun RelatedCardItem(card: ItemScreen.RelatedCard, sink: (ItemScreen.Event) -> Unit) {
  Column(
    modifier =
      Modifier.width(RelatedCardWidth)
        .clip(MaterialTheme.shapes.medium)
        .clickable { sink(ItemScreen.Event.OpenRelated(card.tracker, card.remoteId)) }
        .padding(bottom = 4.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Box {
      CoverImage(
        url = card.coverUrl,
        contentDescription = card.title,
        modifier = Modifier.fillMaxWidth(),
      )
      if (card.inLibrary) {
        // AC-32: already linked, so a tap opens that item instead of offering to add it again.
        Icon(
          imageVector = Icons.Filled.CheckCircle,
          contentDescription = "In your library",
          tint = MaterialTheme.colorScheme.primary,
          modifier =
            Modifier.align(Alignment.TopEnd)
              .padding(4.dp)
              .background(MaterialTheme.colorScheme.surface, CircleShape)
              .size(20.dp),
        )
      }
    }
    Text(
      text = card.title,
      style = MaterialTheme.typography.bodyMedium,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
    Text(
      text = card.relation,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun Gone() {
  Text(
    text = "This item is no longer in the library.",
    style = MaterialTheme.typography.bodyMedium,
    modifier = Modifier.padding(horizontal = 16.dp),
  )
}

/**
 * Rule 4: *correct progress* asks for a number and says, before it is confirmed, that it overwrites
 * every linked tracker exactly — the one action allowed to lower remote progress.
 */
@Composable
private fun CorrectionDialog(
  correction: ItemScreen.Correction,
  sink: (ItemScreen.Event) -> Unit,
) {
  AlertDialog(
    onDismissRequest = { sink(ItemScreen.Event.CancelCorrection) },
    title = { Text("Correct progress") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = correction.text,
          onValueChange = { sink(ItemScreen.Event.ChangeCorrection(it)) },
          modifier = Modifier.fillMaxWidth(),
          label = { Text("Progress") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Text(
          text =
            "Every linked tracker is overwritten with this number exactly, keeping its status; " +
              "a tracker whose progress is higher is lowered.",
          style = MaterialTheme.typography.bodyMedium,
        )
      }
    },
    confirmButton = {
      TextButton(
        onClick = { sink(ItemScreen.Event.ConfirmCorrection) },
        enabled = correction.canConfirm,
      ) {
        Text("Overwrite")
      }
    },
    dismissButton = {
      TextButton(onClick = { sink(ItemScreen.Event.CancelCorrection) }) { Text("Cancel") }
    },
  )
}

/**
 * AC-31 and docs/spec.md's subject data: the header's first info row — the kind and how far the
 * item is, in the kind's own unit (`Anime · Episode 5 / 12`), the counts dropped when none are
 * known.
 */
private fun ItemScreen.State.infoLine(): String {
  val counts =
    when {
      total != null -> "${kind.unit()} $progress / $total"
      progress > 0 -> "${kind.unit()} $progress"
      else -> null
    }
  return listOf(kind.label(), counts).filterNotNull().joinToString(" · ")
}

/** The Tracking button's label: "N trackers" once something is linked, "Tracking" before that. */
private fun ItemScreen.State.trackingLabel(): String =
  if (trackers.isEmpty()) "Tracking" else "${trackers.size} trackers"

/**
 * AC-31: `Episode 12 / 24`, `Chapter 3` — the kind's own unit, and the total only when it is known.
 */
private fun ItemScreen.State.progressLine(): String {
  val unit = kind.unit()
  return if (total == null) "$unit $progress" else "$unit $progress / $total"
}

/** AC-31: the unit the kind counts in, beside its progress. */
private fun Kind.unit(): String =
  when (this) {
    Kind.ANIME -> "Episode"
    Kind.MANGA -> "Chapter"
    Kind.BOOK -> "Page"
  }

private fun Status.label(): String =
  when (this) {
    Status.PLANNING -> "Planning"
    Status.CURRENT -> "Current"
    Status.COMPLETED -> "Completed"
    Status.PAUSED -> "Paused"
    Status.DROPPED -> "Dropped"
  }

private val HeaderHeight: Dp = 260.dp

/** Mihon's cover geometry: `100dp` wide at 2:3. */
private val CoverWidth: Dp = 100.dp

/** The detail page's control grid: the height the status, tracking and stepper controls share. */
private val ControlHeight: Dp = 40.dp
private val RelatedCardWidth: Dp = 110.dp

/** AC-63: the hero cover's 2:3 — Mihon's `MangaCover.Book` geometry. */
private const val POSTER_ASPECT_RATIO = 2f / 3f

/** Mihon's backdrop treatment: the cover blurred, then faded over the background. */
private val BackdropBlur: Dp = 4.dp
private const val BackdropAlpha = 0.2f

/** Mihon's secondary and disabled alphas (`tachiyomi`'s presentation tokens). */
private const val SecondaryAlpha = 0.62f
private const val DisabledAlpha = 0.38f

/** The description's collapsed shape: three lines under one chevron-high gradient. */
private const val CollapsedLines = 3
private val ChevronScrim: Dp = 24.dp
