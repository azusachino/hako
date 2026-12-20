package com.azusachino.hako.item

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.azusachino.hako.R
import com.azusachino.hako.add.label
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.data.LinkSync
import com.azusachino.hako.tracking.TrackingSheet
import com.azusachino.hako.ui.CoverImage
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-10 to AC-12 and AC-31: the detail page. The header is the item's cover — blurred and dimmed
 * behind a transparent app bar, sharp and large beside the its titles and its kind and status.
 * Below it, one action row (+1, the progress label that opens *correct progress*, and a status
 * menu), the progress bar when the total is known, and one card per linked tracker with the name
 * that tracker has for the work, its status and progress, and AC-12's sync state.
 *
 * Everything scrolls as one [LazyColumn], edge to edge: the backdrop runs under the status bar and
 * the app bar while the content is inset horizontally, and the shell above already pads the bottom
 * navigation bar (AC-35). The screen draws its own transparent app bar because the shared
 * scaffold's bar is opaque, and the back arrow is the same one every other screen uses.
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

    Box(modifier = modifier.fillMaxSize()) {
      LazyColumn(
        modifier =
          Modifier.fillMaxSize()
            // The shell pads the bottom navigation bar, so only the sides are added here (AC-35).
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        item(key = "header") { Header(state) }
        if (state.loaded && state.gone) {
          item(key = "gone") { Gone() }
        } else if (state.loaded) {
          // The item is unknown until the library's first emission: nothing draws but the empty
          // header frame — not the "(untitled)" headline, not the *gone* ghost (the owner's phone
          // review of 2026-12-20, round 3).
          item(key = "actions") { ActionRow(state) }
          item(key = "status") { StatusRow(current = state.status, sink = state.eventSink) }
          item(key = "tracking") { TrackingButton(state, onOpen = { trackingOpen = true }) }
          if (state.total != null) {
            item(key = "progress") { ProgressBar(state.progress, state.total) }
          }
          item(key = "trackers-title") {
            Text(
              text = "Trackers",
              style = MaterialTheme.typography.titleMedium,
              modifier = Modifier.padding(horizontal = 16.dp),
            )
          }
          items(state.trackers, key = { row -> row.tracker.name }) { row ->
            TrackerCard(row = row, kind = state.kind)
          }
          // AC-63: the item's own recent activity, newest first; no rows, no section.
          if (state.activity.isNotEmpty()) {
            item(key = "activity-title") {
              Text(
                text = "Activity",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp),
              )
            }
            items(state.activity, key = { row -> "${row.timestamp}-${row.summary}" }) { row ->
              ActivityRow(row)
            }
          }
          // AC-32: nothing to show is nothing drawn, so an item with no relations has no section.
          if (state.related.shown) {
            item(key = "related-title") {
              Text(
                text = "Related",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp),
              )
            }
            item(key = "related") { RelatedSection(state.related, state.eventSink) }
          }
        }
      }
      TopAppBar(
        title = {},
        navigationIcon = {
          IconButton(onClick = back) {
            Icon(painterResource(R.drawable.ic_nav_back), contentDescription = "Back")
          }
        },
        actions = { OverflowMenu(state) },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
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
 * AC-63's `Tracking` summary button — `Tracking · N trackers · Synced`, or `Tracking · Local only`
 * — opening AC-64's sheet. One full-width `40dp` row, start-aligned like the status row above it:
 * the owner's phone review (2026-12-20, round 2) asked for the status and tracking controls on one
 * grid — same height, same start edge.
 */
@Composable
private fun TrackingButton(state: ItemScreen.State, onOpen: () -> Unit) {
  OutlinedButton(
    onClick = onOpen,
    modifier =
      Modifier.padding(horizontal = 16.dp)
        .fillMaxWidth()
        .height(ControlHeight)
        .testTag("item.tracking"),
  ) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = "Tracking · ${state.trackingSummary}",
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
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
 * AC-31's header: the cover behind everything when there is one — blurred, then dimmed into the
 * surface so the text stays legible — and, over it, the sharp cover with the titles.
 */
@Composable
private fun Header(state: ItemScreen.State) {
  Box(modifier = Modifier.fillMaxWidth().heightIn(min = HeaderHeight)) {
    if (state.coverUrl == null) {
      // AC-31: no cover, no backdrop; the header sits on the plain container colour instead.
      Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.surfaceContainer))
    } else {
      AsyncImage(
        model =
          ImageRequest.Builder(LocalContext.current).data(state.coverUrl).crossfade(true).build(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.matchParentSize().blur(24.dp),
      )
      Box(
        Modifier.matchParentSize()
          .background(
            Brush.verticalGradient(
              0f to Color.Transparent,
              0.45f to MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
              0.8f to MaterialTheme.colorScheme.surface,
              1f to MaterialTheme.colorScheme.surface,
            ),
          ),
      )
    }
    // Before the library's first emission the item is unknown: the frame draws its backdrop alone
    // — no title, no poster, no names, never the "(untitled)" placeholder (the owner's phone
    // review of 2026-12-20, round 3; Collection's `loaded` gate for the same pre-load ghost).
    if (state.loaded) {
      Row(
        modifier =
          Modifier.align(Alignment.BottomStart)
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(start = 16.dp, end = 16.dp, top = 64.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Bottom,
      ) {
        Cover(coverUrl = state.coverUrl, title = state.title)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
          Text(
            text = state.title,
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
          )
          state.otherTitles.forEach { other ->
            Text(
              text = other,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(state.kind.label(), MaterialTheme.colorScheme.secondaryContainer)
            Chip(state.status.label(), MaterialTheme.colorScheme.tertiaryContainer)
          }
        }
      }
    }
  }
}

/**
 * AC-63's sharp poster: the tracker's image in a `0.65`-aspect box, cropped to fill — the Kazumi
 * token's clean art, no scrim — or, when no link confirmed one, the same box holding the first
 * letter of the app's title.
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

/** AC-31: the kind and the status as small tonal chips, not buttons — the menu below changes it. */
@Composable
private fun Chip(text: String, container: Color) {
  Surface(shape = CircleShape, color = container) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelMedium,
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
    )
  }
}

/**
 * AC-10's progress on one full-width row: the label, which opens *correct progress* (rule 4),
 * centered with the + control after it, both on the page's `40dp` grid. The lone pill jammed
 * against the row's end was the owner's phone review's round-2 catch (2026-12-20). `ItemScreen` has
 * no decrement or set-progress event — rule 4's correction dialog is the one way down — so no −
 * control is invented; the + centers after the text instead. At a known total the + disables: the
 * count has nowhere to go.
 */
@Composable
private fun ActionRow(state: ItemScreen.State) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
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
}

/**
 * AC-10's status control, the page's second full-width row: one `40dp` `Status: <label> ▾` line
 * opening the menu, aligned with the Tracking row below it — same height, same start edge. The
 * header's chip stays the status *display*; this row is the control that changes it, owed to every
 * link at once (rule 2). The old bare outlined button repeated the chip's word with no function of
 * its own, the owner's round-2 review's catch.
 */
@Composable
private fun StatusRow(current: Status, sink: (ItemScreen.Event) -> Unit) {
  Box(Modifier.padding(horizontal = 16.dp)) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(
      onClick = { open = true },
      modifier = Modifier.fillMaxWidth().height(ControlHeight).testTag("item.status"),
    ) {
      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Status: ${current.label()}",
          style = MaterialTheme.typography.labelLarge,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
      }
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      Status.entries.forEach { status ->
        DropdownMenuItem(
          text = { Text(status.label()) },
          onClick = {
            open = false
            sink(ItemScreen.Event.SetStatus(status))
          },
          trailingIcon = {
            if (status == current) {
              Icon(Icons.Filled.Check, contentDescription = null)
            }
          },
        )
      }
    }
  }
}

/** AC-9 and AC-31: how far through the work the item is, when the total is known. */
@Composable
private fun ProgressBar(progress: Int, total: Int) {
  LinearProgressIndicator(
    progress = { (progress.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(8.dp).clip(CircleShape),
  )
}

/**
 * AC-12 and AC-31: one linked tracker — the name it has for the work, its status and progress, and
 * its sync state with an icon and a colour: synced, owing a write, failed with the reason, signed
 * out, or missing.
 */
@Composable
private fun TrackerCard(row: ItemScreen.TrackerRow, kind: Kind) {
  val tint = row.state.tint()
  ElevatedCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
    ListItem(
      overlineContent = {
        Text(
          text = row.title ?: "No title from this tracker yet",
          style = MaterialTheme.typography.bodySmall,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      },
      headlineContent = { Text(row.tracker.label()) },
      supportingContent = { Text(row.supportingLine(kind)) },
      leadingContent = {
        Icon(imageVector = row.state.icon(), contentDescription = null, tint = tint)
      },
      trailingContent = {
        Text(text = row.state.label, style = MaterialTheme.typography.labelMedium, color = tint)
      },
    )
  }
}

/**
 * AC-32's section, below the tracker cards: a horizontal row of related works — the cover, the
 * title and the tracker's own relation label — where a card with a check badge is already in the
 * library. While the read is in flight the row holds placeholder cards of the same size, so the
 * page does not jump when the answers arrive; a failed read is one line and one Retry.
 */
@Composable
private fun RelatedSection(related: ItemScreen.Related, sink: (ItemScreen.Event) -> Unit) {
  when {
    related.failed ->
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text("Couldn't load related works", style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { sink(ItemScreen.Event.RetryRelated) }) { Text("Retry") }
      }
    related.loading ->
      LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        items(PlaceholderCards) { RelatedPlaceholder() }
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

/** AC-32: one placeholder card, the size of a real one, while the relations are being read. */
@Composable
private fun RelatedPlaceholder() {
  Column(
    modifier = Modifier.width(RelatedCardWidth),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Box(
      modifier =
        Modifier.fillMaxWidth()
          .height(RelatedCardWidth * COVER_ASPECT_RATIO)
          .clip(MaterialTheme.shapes.medium)
          .background(MaterialTheme.colorScheme.surfaceVariant),
    )
    Box(
      modifier =
        Modifier.fillMaxWidth(0.8f)
          .height(12.dp)
          .clip(MaterialTheme.shapes.small)
          .background(MaterialTheme.colorScheme.surfaceVariant),
    )
    Box(
      modifier =
        Modifier.fillMaxWidth(0.5f)
          .height(12.dp)
          .clip(MaterialTheme.shapes.small)
          .background(MaterialTheme.colorScheme.surfaceVariant),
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
 * AC-31: `Episode 12 / 24`, `Chapter 3` — the kind's own unit, and the total only when it is known.
 */
private fun ItemScreen.State.progressLine(): String {
  val unit = kind.unit()
  return if (total == null) "$unit $progress" else "$unit $progress / $total"
}

/** AC-31: one tracker's own progress, in the same unit the local progress uses. */
private fun ItemScreen.TrackerRow.progressLine(kind: Kind): String =
  progress?.let { "${kind.unit()} $it" } ?: "No progress read yet"

/**
 * AC-31: a tracker's own status and progress in one line — `Current · Episode 4`, with the status
 * label the header's chip uses — and only the progress when the link has confirmed no status yet.
 */
private fun ItemScreen.TrackerRow.supportingLine(kind: Kind): String {
  val progress = progressLine(kind)
  val statusLabel = status?.label() ?: return progress
  return "$statusLabel · $progress"
}

/** AC-12: the colour a sync state is drawn in, so a failure is visible at a glance. */
@Composable
private fun LinkSync.tint(): Color =
  when (this) {
    LinkSync.Synced -> MaterialTheme.colorScheme.primary
    LinkSync.Pending -> MaterialTheme.colorScheme.tertiary
    LinkSync.SignedOut -> MaterialTheme.colorScheme.error
    LinkSync.Missing -> MaterialTheme.colorScheme.outline
    is LinkSync.Failed -> MaterialTheme.colorScheme.error
  }

/** AC-12: one icon per sync state, so the state reads without the word. */
private fun LinkSync.icon(): ImageVector =
  when (this) {
    LinkSync.Synced -> Icons.Filled.CheckCircle
    LinkSync.Pending -> Icons.Filled.Refresh
    LinkSync.SignedOut -> Icons.Filled.Lock
    LinkSync.Missing -> Icons.Filled.Clear
    is LinkSync.Failed -> Icons.Filled.Warning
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
private val CoverWidth: Dp = 120.dp

/** The detail page's control grid: the height the status, tracking and stepper controls share. */
private val ControlHeight: Dp = 40.dp
private val RelatedCardWidth: Dp = 110.dp
private const val COVER_ASPECT_RATIO = 1.5f

/** AC-63: the hero poster's sharp aspect (the Kazumi token's `0.65`). */
private const val POSTER_ASPECT_RATIO = 0.65f

/** AC-32: how many placeholder cards a loading row draws, so it reads as a row, not as a gap. */
private const val PlaceholderCards = 3
