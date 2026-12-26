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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.azusachino.hako.R
import com.azusachino.hako.add.label
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.shell.LocalCoverTransition
import com.azusachino.hako.shell.sharedCover
import com.azusachino.hako.tracking.TrackingSheet
import com.azusachino.hako.ui.CoverImage
import com.azusachino.hako.ui.cardCoverPlaceholderMemoryKey
import com.azusachino.hako.ui.fullCoverMemoryKey

/**
 * What the shared detail page draws (owner request 2026-12-20: "why not display a detail page for
 * the work? then add to tracking features"): the item's page and a remote work's page — one tapped
 * in Explore or Global Search — are the *same* Mihon-fashion screen, drawn once by [DetailPage].
 * What differs is the action row and which controls apply: the item's page carries the status menu,
 * the `Tracking` sheet and the episode ticks, a remote work's page carries one primary *Add to
 * tracking* button that opens the add flow the tap used to open directly — status and ticks belong
 * to a work already in the collection, and until it is, they do not apply.
 */
internal data class DetailPageModel(
  /** The page's data has landed; before it the header draws its empty frame alone. */
  val loaded: Boolean,
  /** The item is no longer in the library; a remote work is never gone. */
  val gone: Boolean,
  val title: String,
  val coverUrl: String?,
  /** Every other name the page draws under the title, native first. */
  val otherNames: List<String>,
  val kind: Kind,
  /** The episode count, when it is known — the item's total, or the row's. */
  val total: Int?,
  /** docs/spec.md's subject display data, once the page's one read answered. */
  val subject: ItemScreen.Subject?,
  /** The Bangumi subject's id, when this work is one — the Bangumi button opens its page. */
  val bangumiId: String?,
  val onBack: () -> Unit,
  /** The item's own numbers, controls and sections; `null` on a remote work's page. */
  val item: ItemPage?,
  /** The add entry a remote work's page offers; `null` on the item's own page. */
  val remote: RemotePage?,
)

/** The item-side half of the model: everything that applies only once the work is tracked. */
internal data class ItemPage(
  val status: Status,
  val progress: Int,
  /** How many trackers the item is linked to — the Tracking button's count. */
  val trackers: Int,
  val related: ItemScreen.Related,
  val activity: List<ItemScreen.ActivityRow>,
  val tracking: TrackingSheet.State,
  /** Rule 4's *correct progress* is open while this is not `null`. */
  val correcting: ItemScreen.Correction?,
  val merged: Boolean,
  val eventSink: (ItemScreen.Event) -> Unit,
)

/** The remote-side half: the one action a work outside the collection offers — being added. */
internal data class RemotePage(val onAdd: () -> Unit)

/**
 * The detail page — AC-63's, rebuilt after Mihon's manga screen (owner decision 2026-12-20: "the
 * detail page was shit, I'd prefer mihon fashion" — structure and geometry copied, not its code):
 *
 * - the header (`MangaInfoBox`): the cover blurred full-bleed behind at Mihon's alpha 0.2 with a
 *   vertical gradient into `background`; the `100dp` 2:3 rounded cover beside the `titleLarge`
 *   title, the other names and 16dp-icon info rows (kind · progress or episode count, air date ·
 *   platform and the Bangumi rating from docs/spec.md's subject data once it is read);
 * - the action row (`MangaActionRow`): equal-width icon-over-label buttons — on the item's page
 *   Status (the current status label; opens the status menu), Tracking ("N trackers", primary when
 *   ≥ 1 linked; opens AC-64's sheet) and Bangumi (the subject page in the browser, hidden without a
 *   Bangumi link); on a remote work's page one primary *Add to tracking* that opens the add flow
 *   pre-filled, beside the same Bangumi button;
 * - the description (`ExpandableMangaDescription`): the subject summary collapsed to 3 lines under
 *   a gradient and chevron, tap to expand, and the tags as `bodySmall` chips — a `LazyRow`
 *   collapsed, a flow expanded — hidden whole until the subject read lands (no loading flashes:
 *   nothing draws for a section before its first data);
 * - the episode list (Mihon's chapter list, anime with a known total): one "N episodes" header and
 *   one row per episode — checked, dimmed and tappable on the item's page, where a tap sets
 *   progress to k exactly (downward through rule 4's exact write); plain on a remote work's page,
 *   where ticks do not apply yet. Manga and books on the item's page keep the compact progress
 *   control instead of a list;
 * - Related works and Activity under Mihon's section headers, the item's page only.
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
@Composable
internal fun DetailPage(model: DetailPageModel, modifier: Modifier = Modifier) {
  // AC-64: the Tracking sheet is this visit's view state, as Home's triage sheet is.
  var trackingOpen by rememberSaveable { mutableStateOf(false) }
  // Mihon's toolbar: title and bar background keyed to whether the header is still on screen.
  val listState = rememberLazyListState()
  val headerVisible by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 } }
  val headerScrolled by remember { derivedStateOf { listState.firstVisibleItemScrollOffset > 0 } }
  val titleAlpha by animateFloatAsState(if (headerVisible) 0f else 1f, label = "item-toolbar-title")
  val barAlpha by
    animateFloatAsState(
      if (!headerVisible || headerScrolled) 1f else 0f,
      label = "item-toolbar-bar",
    )
  val item = model.item
  val context = LocalContext.current
  // AC-97: read memory once per opened work, not on every recomposition, to pick the card image
  // already cached as the poster's placeholder.
  val coverPlaceholderKey =
    remember(model.coverUrl) {
      model.coverUrl?.let {
        cardCoverPlaceholderMemoryKey(SingletonImageLoader.get(context).memoryCache, it)
      }
    }

  Box(modifier = modifier.fillMaxSize()) {
    LazyColumn(
      state = listState,
      modifier =
        Modifier.fillMaxSize()
          // The shell pads the bottom navigation bar, so only the sides are added here (AC-35).
          .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
      contentPadding = PaddingValues(bottom = 24.dp),
    ) {
      item(key = "header") { Header(model, coverPlaceholderKey) }
      if (model.loaded && model.gone) {
        item(key = "gone") { Gone() }
      } else if (model.loaded) {
        // The item is unknown until its data lands: nothing draws but the empty header frame —
        // not the "(untitled)" headline, not the *gone* ghost (the owner's phone review of
        // 2026-12-20, round 3).
        item(key = "actions") { ActionRow(model, onOpenTracking = { trackingOpen = true }) }
        // The episode list carries progress for an anime with a known total — the item's own
        // first, docs/spec.md's subject count answering for the airing anime whose item total is
        // still null (the owner's round-2 review: "Episode 0 +" instead of the list); the item's
        // page keeps the compact control for every other shape (manga and books always do, and an
        // anime only while neither count is known), and a remote work's page has no control at all.
        val total = model.total ?: model.subject?.totalEpisodes
        val episodes = model.kind == Kind.ANIME && total != null
        if (item != null && !episodes) {
          item(key = "progress") { CompactProgress(model, item) }
        }
        if (model.subject?.describable == true) {
          item(key = "description") { Description(model.subject) }
        }
        if (episodes) {
          val episodeTotal = total ?: 0
          item(key = "episodes-header") { EpisodesHeader(episodeTotal) }
          items(count = episodeTotal, key = { k -> "episode:$k" }) { k ->
            EpisodeRow(
              number = k + 1,
              watched = item != null && k < item.progress,
              onClick =
                item?.let { page -> { page.eventSink(ItemScreen.Event.SetProgress(k + 1)) } },
            )
          }
        }
        // AC-32: nothing to show is nothing drawn, so an item with no relations has no section,
        // and a still-running read draws nothing either — no placeholders, no flash. A remote
        // work's page draws neither section: its relations arrive once it is tracked.
        if (item != null && item.related.shown) {
          item(key = "related-title") { SectionHeader("Related") }
          item(key = "related") { RelatedSection(item.related, item.eventSink) }
        }
        // AC-63: the item's own recent activity, newest first; no rows, no section.
        if (item != null && item.activity.isNotEmpty()) {
          item(key = "activity-title") { SectionHeader("Activity") }
          items(item.activity, key = { row -> "${row.timestamp}-${row.summary}" }) { row ->
            Box(Modifier.padding(bottom = 8.dp)) { ActivityRow(row) }
          }
        }
      }
    }
    TopAppBar(
      title = {
        Text(
          text = model.title,
          style = MaterialTheme.typography.titleLarge,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.alpha(titleAlpha),
        )
      },
      navigationIcon = {
        IconButton(onClick = model.onBack) {
          Icon(painterResource(R.drawable.ic_nav_back), contentDescription = "Back")
        }
      },
      actions = { if (item != null) OverflowMenu(item) },
      colors =
        TopAppBarDefaults.topAppBarColors(
          containerColor = MaterialTheme.colorScheme.background.copy(alpha = barAlpha),
        ),
      modifier = Modifier.align(Alignment.TopStart),
    )
  }
  if (item != null && trackingOpen) {
    TrackingSheet(state = item.tracking, onDismiss = { trackingOpen = false })
  }
  item?.correcting?.let { correction -> CorrectionDialog(correction, item.eventSink) }
}

/**
 * AC-63's header (`MangaInfoBox`): the cover blurred full-bleed behind — Mihon's alpha 0.2 and a
 * gradient into `background` — and, over it, the sharp `100dp` 2:3 cover beside the titles and the
 * 16dp-icon info rows. Before the page's data lands the frame draws its backdrop alone (the owner's
 * phone review of 2026-12-20, round 3).
 */
@Composable
private fun Header(model: DetailPageModel, coverPlaceholderKey: String?) {
  // Mihon hoists the gradient colors out of the draw lambda: a `drawWithContent` block is not a
  // composable context, so the background color is read here, once per draw pass.
  val backdropGradientColors = listOf(Color.Transparent, MaterialTheme.colorScheme.background)
  Box(modifier = Modifier.fillMaxWidth().heightIn(min = HeaderHeight)) {
    if (model.coverUrl != null) {
      AsyncImage(
        model =
          ImageRequest.Builder(LocalContext.current)
            .data(model.coverUrl)
            .placeholderMemoryCacheKey(coverPlaceholderKey)
            .crossfade(true)
            .build(),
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
    if (model.loaded) {
      Row(
        modifier =
          Modifier.align(Alignment.BottomStart)
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(start = 16.dp, end = 16.dp, top = 64.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Bottom,
      ) {
        Cover(
          coverUrl = model.coverUrl,
          title = model.title,
          placeholderKey = coverPlaceholderKey,
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
          Text(
            text = model.title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Medium,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
          )
          model.otherNames.take(2).forEach { other ->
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
            text = model.infoLine(),
          )
          val subject = model.subject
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
              text = "${subject.sourceName()} ${subject.score}",
            )
          }
        }
      }
    }
  }
}

private fun ItemScreen.Subject.sourceName(): String =
  when (source) {
    TrackerId.BANGUMI -> "Bangumi"
    TrackerId.ANILIST -> "AniList"
    TrackerId.HARDCOVER -> "Hardcover"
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
 * title's first letter when no cover is known.
 */
@Composable
private fun Cover(coverUrl: String?, title: String, placeholderKey: String?) {
  val coverShape = MaterialTheme.shapes.medium
  val coverKey = LocalCoverTransition.current?.activeKey
  Box(
    modifier =
      Modifier.width(CoverWidth)
        .aspectRatio(POSTER_ASPECT_RATIO)
        .sharedCover(coverKey, coverShape)
        .clip(coverShape)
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
        model =
          ImageRequest.Builder(LocalContext.current)
            .data(coverUrl)
            .memoryCacheKey(fullCoverMemoryKey(coverUrl))
            .placeholderMemoryCacheKey(placeholderKey)
            .crossfade(true)
            .build(),
        contentDescription = title,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
    }
  }
}

/**
 * AC-63's action row (`MangaActionRow`): equal-width icon-over-label buttons — on the item's page
 * Status, Tracking, Bangumi, primary where the thing they name is live (the status always is,
 * tracking once ≥ 1 tracker is linked, and Bangumi, an outward link, never); on a remote work's
 * page one primary *Add to tracking* — the owner request's "then add to tracking features" — beside
 * the same Bangumi button. The Bangumi button is hidden when the work is not one.
 */
@Composable
private fun ActionRow(model: DetailPageModel, onOpenTracking: () -> Unit) {
  val item = model.item
  val remote = model.remote
  var statusMenuOpen by remember { mutableStateOf(false) }
  val uriHandler = LocalUriHandler.current
  Row(
    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, end = 16.dp),
  ) {
    if (item != null) {
      Box(modifier = Modifier.weight(1f)) {
        ActionButton(
          title = item.status.label(),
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
                item.eventSink(ItemScreen.Event.SetStatus(status))
              },
              trailingIcon = {
                if (status == item.status) {
                  Icon(Icons.Filled.Check, contentDescription = null)
                }
              },
            )
          }
        }
      }
      ActionButton(
        title =
          if (item.trackers == 0) {
            "Tracking"
          } else {
            pluralStringResource(R.plurals.item_trackers, item.trackers, item.trackers)
          },
        color =
          if (item.trackers == 0) {
            MaterialTheme.colorScheme.onSurface.restingAction()
          } else {
            MaterialTheme.colorScheme.primary
          },
        onClick = onOpenTracking,
        modifier = Modifier.weight(1f).fillMaxWidth().testTag("item.tracking"),
      ) {
        Icon(
          imageVector = if (item.trackers == 0) Icons.Filled.Refresh else Icons.Filled.Check,
          contentDescription = null,
          tint = it,
        )
      }
    }
    if (remote != null) {
      ActionButton(
        title = "Add to tracking",
        color = MaterialTheme.colorScheme.primary,
        onClick = remote.onAdd,
        modifier = Modifier.weight(1f).fillMaxWidth().testTag("work.add"),
      ) {
        Icon(imageVector = Icons.Filled.Add, contentDescription = null, tint = it)
      }
    }
    if (model.bangumiId != null) {
      // Mihon's web action: an outlined public icon tinted like the other actions, the brand mark
      // staying on the sheet's logos — the tinted brand square read as a grey box (the owner's
      // round-2 review).
      ActionButton(
        title = "Bangumi",
        color = MaterialTheme.colorScheme.onSurface.restingAction(),
        onClick = { uriHandler.openUri("https://bgm.tv/subject/${model.bangumiId}") },
        modifier = Modifier.weight(1f).fillMaxWidth(),
      ) {
        Icon(painterResource(R.drawable.ic_action_web), "Open in browser", Modifier.size(20.dp), it)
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
 * AC-10's compact progress control — the item page's control for manga and books, and for an anime
 * whose total is unknown: the label, which opens *correct progress* (rule 4), centered with the +
 * control after it, both on the page's `40dp` grid. At a known total the + disables: the count has
 * nowhere to go. An anime with a known total draws the episode rows instead.
 */
@Composable
private fun CompactProgress(model: DetailPageModel, item: ItemPage) {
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
        text = model.progressLine(item.progress),
        style = MaterialTheme.typography.titleLarge,
        modifier =
          Modifier.clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = "Correct progress") {
              item.eventSink(ItemScreen.Event.StartCorrection)
            }
            .padding(horizontal = 8.dp, vertical = 4.dp),
      )
      Spacer(Modifier.width(8.dp))
      FilledTonalIconButton(
        onClick = { item.eventSink(ItemScreen.Event.Increment) },
        enabled = model.total?.let { total -> item.progress < total } ?: true,
        modifier = Modifier.size(ControlHeight).testTag("item.increment"),
      ) {
        Icon(Icons.Filled.Add, contentDescription = "Add one")
      }
    }
    if (model.total != null) {
      LinearProgressIndicator(
        progress = { (item.progress.toFloat() / model.total.toFloat()).coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
      )
    }
  }
}

/**
 * docs/spec.md's description section (`ExpandableMangaDescription`): the subject's summary — 3
 * lines collapsed, the cut faded under a gradient and a chevron in its own row *below* the text
 * (Mihon's `MangaSummary`; the owner's round-2 review had the chevron sitting on the third line's
 * glyphs), tap to expand — and the tags as `bodySmall` chips, a scrolling row collapsed and a flow
 * expanded. Drawn only once the subject read landed: no section, no placeholder, until its first
 * data.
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
      Column(modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }) {
        Text(
          text = subject.summary,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = SecondaryAlpha),
          maxLines = if (expanded) Int.MAX_VALUE else CollapsedLines,
          overflow = TextOverflow.Clip,
          modifier = Modifier.fillMaxWidth(),
        )
        if (!expanded) {
          // The cut, Mihon's way: the gradient fades the third line's tail into the page while the
          // chevron keeps to the reserved row under it — never on a glyph.
          Box(modifier = Modifier.height(ChevronRow)) {
            Box(
              modifier =
                Modifier.offset(y = -ChevronFade)
                  .fillMaxWidth()
                  // `required`, not plain: the row's own 24dp cap would clamp this band and ride
                  // the chevron back onto the text's last line.
                  .requiredHeight(ChevronRow + ChevronFade)
                  .background(
                    Brush.verticalGradient(
                      0f to Color.Transparent,
                      FadeFraction to MaterialTheme.colorScheme.background,
                      1f to MaterialTheme.colorScheme.background,
                    ),
                  ),
              contentAlignment = Alignment.BottomCenter,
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
 * Mihon's chapter list, as the episode list: one header — "N episodes" — then one row per episode.
 * On the item's page each tap sets progress there and the watched rows are checked and dimmed; on a
 * remote work's page the rows are the count made visible, and neither applies yet.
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
private fun EpisodeRow(number: Int, watched: Boolean, onClick: (() -> Unit)?) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 40.dp)
        .then(
          if (onClick != null) {
            Modifier.clickable(onClickLabel = "Set progress to $number", onClick = onClick)
          } else {
            Modifier
          },
        )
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
private fun OverflowMenu(item: ItemPage) {
  var open by remember { mutableStateOf(false) }
  Box {
    IconButton(onClick = { open = true }, modifier = Modifier.testTag("item.overflow")) {
      Icon(Icons.Filled.MoreVert, contentDescription = "More options")
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      if (item.merged) {
        DropdownMenuItem(
          text = { Text("Split into two works") },
          onClick = {
            open = false
            item.eventSink(ItemScreen.Event.Split)
          },
        )
      }
      DropdownMenuItem(
        text = { Text("Remove from Collection") },
        onClick = {
          open = false
          item.eventSink(ItemScreen.Event.Remove)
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
 * The header's first info row: on the item's page the kind and how far the item is, in the kind's
 * own unit (`Anime · Episode 5 / 12`); on a remote work's page the kind and the episode count the
 * row or the subject carries (`Anime · 12 episodes`), or the kind alone when nothing is known.
 */
private fun DetailPageModel.infoLine(): String {
  val item = item
  val counts =
    when {
      item != null ->
        when {
          total != null -> "${kind.unit()} ${item.progress} / $total"
          item.progress > 0 -> "${kind.unit()} ${item.progress}"
          else -> null
        }
      total != null -> "$total ${kind.unit().lowercase()}s"
      else -> null
    }
  return listOf(kind.label(), counts).filterNotNull().joinToString(" · ")
}

/**
 * AC-31: `Episode 12 / 24`, `Chapter 3` — the kind's own unit, and the total only when it is known.
 */
private fun DetailPageModel.progressLine(progress: Int): String {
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

/** The description's collapsed shape: three lines, then the chevron's own row under the cut. */
private const val CollapsedLines = 3
private val ChevronRow: Dp = 24.dp

/** How much of the chevron band rides up onto the text's tail, fading it into the page. */
private val ChevronFade: Dp = 12.dp

/** Where the fade reaches full `background` inside the chevron band, as a gradient stop. */
private val FadeFraction = ChevronFade.value / (ChevronRow + ChevronFade).value
