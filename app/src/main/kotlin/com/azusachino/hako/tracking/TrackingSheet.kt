package com.azusachino.hako.tracking

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.add.label
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.LinkSync
import com.azusachino.hako.ui.components.TrackerLogo
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState

/**
 * AC-64's `TrackingSheet`, hosted by the Detail page while its `Tracking` button is tapped: every
 * *enabled* plugin supporting the item's kind, each with a 2-cell `[Status | Progress / Total]`
 * bar, its sync state inline, and the answers AC-64 names — a 1-tap `Retry` that clears rule 10's
 * backoff and drains now (AC-37), bind and re-match through the engine's own bind path, `Unlink`
 * (rule 11), and the anime episode offset that recomputes the link's owed write. The state comes
 * from [TrackingSheetPresenter], so every answer goes through the repository like any screen's.
 */
object TrackingSheet {
  data class State(
    val itemId: String,
    val kind: Kind,
    /** One row per enabled plugin supporting [kind], in the registry's order. */
    val rows: List<Row>,
    /**
     * US-3's inline bind search for the one plugin being matched — `null` when none is open. A
     * bound plugin re-matches through the same picking state.
     */
    val picking: AddScreen.Counterpart?,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /**
   * AC-64: one enabled plugin as the sheet draws it. A bound row carries the link's own numbers —
   * the status and progress that link last confirmed or owes (remote unit), the entry's total and
   * the anime offset — and its [LinkSync] state; an unbound row offers `+ Add tracking`.
   */
  data class Row(
    val tracker: TrackerId,
    val displayName: String,
    val bound: Boolean,
    val remoteId: String?,
    /** The name the tracker holds for the work, or `null` before anything was read from it. */
    val remoteTitle: String?,
    /** The confirmed status, or the owed write's — what the sheet's status cell shows. */
    val status: Status?,
    /** The confirmed progress, or the owed write's, in the link's remote unit. */
    val progress: Int?,
    /** The total the tracker's entry carried, when it says. */
    val total: Int?,
    /** The anime episode offset; `null` for every other kind. */
    val offset: Int?,
    val sync: LinkSync,
  )

  sealed interface Event : CircuitUiEvent {
    /**
     * AC-37: clear rule 10's backoff on the item's owed writes and drain them now. A rejected write
     * stays put (rule 10); a new log action replaces it.
     */
    data object Retry : Event

    /**
     * AC-64: bind (or re-match — same call, the link is replaced per tracker) [tracker] to
     * [remoteId], through the engine's bind path: a read remote entry merges through rules 6–8, a
     * failed or offline read owes rule 2's initial write, and both drain at once.
     */
    data class Bind(val tracker: TrackerId, val remoteId: String) : Event

    /** Rule 11: unlink the tracker; no tracker is written. */
    data class Unlink(val tracker: TrackerId) : Event

    /** Rule 2: the anime offset changed; that link's owed write is recomputed and drained. */
    data class SetOffset(val tracker: TrackerId, val offset: Int) : Event

    /** US-3: open the inline bind search on [tracker], prefilled with the item's own name. */
    data class OpenSearch(val tracker: TrackerId) : Event

    /** US-3: the inline bind search asks [tracker] by [query]. */
    data class Search(val tracker: TrackerId, val query: String) : Event

    /** US-3's Change: the query the next search on this plugin is asked by. */
    data class ChangeQuery(val tracker: TrackerId, val query: String) : Event

    /** Close the inline search; nothing is bound. */
    data object CloseSearch : Event
  }
}

/** The names the sheet's rows read under the title, in the owner's words. */
private fun Status.label(): String =
  when (this) {
    Status.PLANNING -> "Planning"
    Status.CURRENT -> "Current"
    Status.COMPLETED -> "Completed"
    Status.PAUSED -> "Paused"
    Status.DROPPED -> "Dropped"
  }

/**
 * The sheet itself: a scrim over the Detail page and, at the bottom, the `28dp` modal surface the
 * visual tokens name — drag handle first, then one Mihon-style card per plugin. A bound card draws
 * Mihon's `TrackInfoItem` shape: the `48dp` logo on the left, the tracked title beside it, then the
 * detail cells `[Status | Progress / Total]` in a `surfaceContainerHighest` box, the inline sync
 * state with `Retry` beside it when a write is waiting or failed (AC-37), and the overflow answers
 * (Re-match, Episode offset on anime, Unlink). An unbound card is Mihon's `TrackInfoItemEmpty`: the
 * logo and `+ Add tracking`, which opens the inline search. Tapping the scrim dismisses.
 */
@Composable
fun TrackingSheet(
  state: TrackingSheet.State,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier =
      modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.4f))
        .clickable(onClick = onDismiss),
    contentAlignment = Alignment.BottomCenter,
  ) {
    Surface(
      shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
      color = MaterialTheme.colorScheme.surface,
      modifier =
        Modifier.fillMaxWidth()
          .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = {},
          ),
    ) {
      Column(modifier = Modifier.padding(bottom = 16.dp)) {
        Box(
          modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
          contentAlignment = Alignment.Center,
        ) {
          Box(
            modifier =
              Modifier.width(32.dp)
                .height(4.dp)
                .background(
                  MaterialTheme.colorScheme.surfaceContainerHighest,
                  RoundedCornerShape(2.dp),
                ),
          )
        }
        Text(
          "Tracking",
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.W700,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyColumn(modifier = Modifier.fillMaxWidth()) {
          items(state.rows, key = { it.tracker.name }) { row ->
            TrackingRow(state, row)
          }
        }
      }
    }
  }
  state.picking?.let { picking -> PickingDialog(picking, state.eventSink) }
}

/**
 * One plugin's Mihon-style card: the logo and title row, and under it the detail cells, the sync
 * state and the answers it offers.
 */
@Composable
private fun TrackingRow(state: TrackingSheet.State, row: TrackingSheet.Row) {
  var menuOpen by remember { mutableStateOf(false) }
  var offsetOpen by remember { mutableStateOf(false) }
  Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      TrackerLogo(tracker = row.tracker)
      if (row.bound) {
        Box(
          modifier = Modifier.height(48.dp).weight(1f).padding(start = 16.dp),
          contentAlignment = Alignment.CenterStart,
        ) {
          Text(
            row.remoteTitle ?: row.displayName,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        VerticalDivider()
        Box(modifier = Modifier.wrapContentSize(Alignment.TopStart)) {
          IconButton(onClick = { menuOpen = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = "${row.displayName} options")
          }
          DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
              text = { Text("Re-match") },
              onClick = {
                menuOpen = false
                state.eventSink(TrackingSheet.Event.OpenSearch(row.tracker))
              },
            )
            if (state.kind == Kind.ANIME) {
              DropdownMenuItem(
                text = { Text("Episode offset") },
                onClick = {
                  menuOpen = false
                  offsetOpen = true
                },
              )
            }
            DropdownMenuItem(
              text = { Text("Unlink") },
              onClick = {
                menuOpen = false
                state.eventSink(TrackingSheet.Event.Unlink(row.tracker))
              },
            )
          }
        }
      } else {
        TextButton(
          onClick = { state.eventSink(TrackingSheet.Event.OpenSearch(row.tracker)) },
          modifier = Modifier.padding(start = 16.dp).weight(1f),
        ) {
          Text("+ Add tracking")
        }
      }
    }
    if (row.bound) {
      StatsBar(row)
      SyncLine(state, row)
    }
  }
  if (offsetOpen) {
    OffsetDialog(
      initial = row.offset ?: 0,
      onSet = {
        offsetOpen = false
        state.eventSink(TrackingSheet.Event.SetOffset(row.tracker, it))
      },
      onDismiss = { offsetOpen = false },
    )
  }
}

/**
 * AC-64's detail cells as Mihon's `TrackInfoItem` draws them: `[Status | Progress / Total]` in one
 * `surfaceContainerHighest` box, a divider between the two centered cells — the score and date
 * cells Mihon adds are out of hako's scope, so they are omitted. Nothing read yet reads as dashes,
 * so the bar is never blank.
 */
@Composable
private fun StatsBar(row: TrackingSheet.Row) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHighest,
    modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag("tracking.bar"),
  ) {
    Row(Modifier.height(IntrinsicSize.Min)) {
      TrackDetailsCell(
        text = row.status?.label() ?: "—",
        modifier = Modifier.weight(1f),
      )
      VerticalDivider()
      TrackDetailsCell(
        text = row.progressLabel(),
        modifier = Modifier.weight(1f),
      )
    }
  }
}

/** Mihon's `TrackDetailsItem`: one centered cell of the card's detail box. */
@Composable
private fun TrackDetailsCell(text: String, modifier: Modifier = Modifier) {
  Box(modifier = modifier.padding(12.dp), contentAlignment = Alignment.Center) {
    Text(
      text = text,
      style = MaterialTheme.typography.bodyMedium,
      textAlign = TextAlign.Center,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

/** The second cell's text: `progress / total` when the total is known, else the progress alone. */
private fun TrackingSheet.Row.progressLabel(): String =
  when {
    progress == null -> "—"
    total != null -> "$progress / $total"
    else -> "$progress"
  }

/**
 * The inline sync state, with the 1-tap `Retry` beside it while a write is waiting or failed
 * (AC-37): the retry clears rule 10's backoff and drains the item's owed writes now.
 */
@Composable
private fun SyncLine(state: TrackingSheet.State, row: TrackingSheet.Row) {
  if (!row.bound) return
  Row(
    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      row.sync.label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.weight(1f),
    )
    if (row.sync == LinkSync.Pending || row.sync is LinkSync.Failed) {
      TextButton(
        onClick = { state.eventSink(TrackingSheet.Event.Retry) },
        modifier = Modifier.testTag("tracking.retry"),
      ) {
        Text("Retry")
      }
    }
  }
}

/**
 * US-3's inline bind search: the query is prefilled with the item's own name, the candidates are
 * listed best match first with that match pre-selected, and confirming binds (or re-matches) the
 * plugin. The sheet hosts it as a dialog so the rows stay put behind it.
 */
@Composable
private fun PickingDialog(picking: AddScreen.Counterpart, sink: (TrackingSheet.Event) -> Unit) {
  AlertDialog(
    onDismissRequest = { sink(TrackingSheet.Event.CloseSearch) },
    title = { Text("Match on ${picking.plugin.label()}") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = picking.query,
          onValueChange = { sink(TrackingSheet.Event.ChangeQuery(picking.plugin, it)) },
          modifier = Modifier.fillMaxWidth().testTag("tracking.query"),
          label = { Text("Search") },
          singleLine = true,
          trailingIcon = {
            TextButton(
              onClick = { sink(TrackingSheet.Event.Search(picking.plugin, picking.query)) },
            ) {
              Text("Search")
            }
          },
        )
        if (picking.searching) {
          Text("Searching…", style = MaterialTheme.typography.bodySmall)
        }
        picking.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        picking.candidates.forEach { candidate ->
          TextButton(
            onClick = { sink(TrackingSheet.Event.Bind(picking.plugin, candidate.remoteId)) },
            modifier = Modifier.testTag("tracking.candidate:${candidate.remoteId}"),
          ) {
            Text(
              (if (candidate.remoteId == picking.selected) "✓ " else "") + candidate.title,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = {
      TextButton(onClick = { sink(TrackingSheet.Event.CloseSearch) }) { Text("Close") }
    },
  )
}

/**
 * AC-64's episode offset: a number, asked before anything changes. Confirming recomputes that
 * link's owed write against the new offset (rule 2) and drains it.
 */
@Composable
private fun OffsetDialog(initial: Int, onSet: (Int) -> Unit, onDismiss: () -> Unit) {
  var text by remember { mutableStateOf(initial.toString()) }
  val offset = text.toIntOrNull()
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Episode offset") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = text,
          onValueChange = { text = it },
          modifier = Modifier.fillMaxWidth().testTag("tracking.offset"),
          label = { Text("Offset") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Text(
          "Local episode = the tracker's progress plus this offset. Confirming recomputes what " +
            "the tracker is owed now.",
          style = MaterialTheme.typography.bodyMedium,
        )
      }
    },
    confirmButton = {
      TextButton(onClick = { offset?.let(onSet) }, enabled = offset != null && offset >= 0) {
        Text("Set")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}
