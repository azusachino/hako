package com.azusachino.hako.triage

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.azusachino.hako.add.label
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.ui.CoverImage
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState

/**
 * AC-69's `TriageSheet`: the pulled entries Rule 14 could not place, each with its three answers —
 * `Link to…` an existing item, `Add to Collection`, or `Ignore` — so the exceptions a pull raised
 * are answered in one place. Home hosts the sheet while its banner's `Review` is tapped; the state
 * comes from [TriageSheetPresenter], so the answers go through the repository like any screen's.
 */
object TriageSheet {
  data class State(
    /** AC-69: the open entries — everything the owner still has to answer for. */
    val entries: List<Entry>,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /** AC-69: one open pulled entry, with the items `Link to…` can offer for it. */
  data class Entry(
    val tracker: TrackerId,
    val remoteId: String,
    /** The entry's name as the pull knew it; a collection read without one falls back to an id. */
    val title: String,
    /** The entry's cover, when the tracker sent one — the row draws it beside the names. */
    val coverUrl: String?,
    /** The names the tracker sent for the entry, beyond [title]. */
    val titles: Titles,
    val kind: Kind,
    val status: Status,
    /** The progress the entry was pulled with, or `null` when the tracker sent none. */
    val progress: Int?,
    /** US-5: the same-kind items with a free slot for [tracker], best match first. */
    val targets: List<Target>,
  )

  /** US-5: one item a `Link to…` can bind the entry to; [suggested] is the best match's pick. */
  data class Target(val itemId: String, val title: String, val suggested: Boolean = false)

  sealed interface Event : CircuitUiEvent {
    /** AC-69: `Link to…` binds the entry to the chosen item and removes it from the open list. */
    data class Link(val tracker: TrackerId, val remoteId: String, val itemId: String) : Event

    /**
     * AC-69: `Add to Collection` makes the entry its own item and removes it from the open list.
     */
    data class Add(val tracker: TrackerId, val remoteId: String) : Event

    /** AC-69: `Ignore` marks the entry so the next pull does not offer it again. */
    data class Ignore(val tracker: TrackerId, val remoteId: String) : Event
  }
}

/** The names the sheet shows under the row's title, from the app-owned [Titles]. */
private fun Titles.lines(): List<String> =
  listOfNotNull(localized, original, romaji, english).filter { it.isNotBlank() }.distinct()

/**
 * The sheet itself: a scrim over the desk and, at the bottom, the `28dp` modal surface the visual
 * tokens name — drag handle first, then one row per open entry. Each row draws the cover and the
 * names the entry carries, the tracker and the pulled state, and the three answers: `Link to…`
 * unfolds the candidate items (best match first) when there is more than one, `Add to Collection`
 * and `Ignore` are one tap each. Tapping the scrim dismisses the sheet.
 */
@Composable
fun TriageSheet(state: TriageSheet.State, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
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
          "Triage",
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.W700,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyColumn(modifier = Modifier.fillMaxWidth()) {
          items(state.entries, key = { "${it.tracker}-${it.remoteId}" }) { entry ->
            TriageRow(entry, state.eventSink)
          }
        }
      }
    }
  }
}

/** The row's state line, in the owner's words. */
private fun Status.label(): String =
  when (this) {
    Status.PLANNING -> "Planning"
    Status.CURRENT -> "Current"
    Status.COMPLETED -> "Completed"
    Status.PAUSED -> "Paused"
    Status.DROPPED -> "Dropped"
  }

/** One open entry: cover and names, tracker and pulled state, then the three answers. */
@Composable
private fun TriageRow(entry: TriageSheet.Entry, eventSink: (TriageSheet.Event) -> Unit) {
  var choosing by remember { mutableStateOf(false) }
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    CoverImage(entry.coverUrl, entry.title, modifier = Modifier.size(56.dp, 84.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        entry.title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.W600,
        maxLines = 2,
      )
      for (name in entry.titles.lines().take(2)) {
        Text(
          name,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
      }
      Text(
        "${entry.tracker.label()} · ${entry.kind.label()} · ${entry.status.label()} · " +
          (entry.progress?.toString() ?: "no progress"),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (choosing) {
        for (target in entry.targets) {
          TextButton(
            onClick = {
              choosing = false
              eventSink(TriageSheet.Event.Link(entry.tracker, entry.remoteId, target.itemId))
            },
          ) {
            Text(if (target.suggested) "→ ${target.title}" else target.title)
          }
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (entry.targets.isNotEmpty()) {
          TextButton(
            onClick = {
              if (entry.targets.size == 1) {
                eventSink(
                  TriageSheet.Event.Link(
                    entry.tracker,
                    entry.remoteId,
                    entry.targets.single().itemId,
                  ),
                )
              } else {
                choosing = !choosing
              }
            },
          ) {
            Text("Link to…")
          }
        }
        TextButton(onClick = { eventSink(TriageSheet.Event.Add(entry.tracker, entry.remoteId)) }) {
          Text("Add to Collection")
        }
        TextButton(
          onClick = { eventSink(TriageSheet.Event.Ignore(entry.tracker, entry.remoteId)) },
        ) {
          Text("Ignore")
        }
      }
    }
  }
}
