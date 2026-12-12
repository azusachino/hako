package com.azusachino.hako.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.azusachino.hako.add.label
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.data.TrackedRow
import com.azusachino.hako.shell.HakoScreenScaffold
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-10 to AC-12's screen: the item's status, its progress with +1, *correct progress* behind a
 * confirmation (rule 4), and one row per linked tracker saying what its last read or write did. The
 * item's title is the app bar's, and the back arrow returns to whatever pushed it.
 */
@CircuitInject(ItemScreen::class, AppScope::class)
@Inject
class ItemUi : Ui<ItemScreen.State> {
  @Composable
  override fun Content(state: ItemScreen.State, modifier: Modifier) {
    HakoScreenScaffold(
      title = state.title,
      modifier = modifier,
      onBack = { state.eventSink(ItemScreen.Event.Back) },
    ) { innerPadding ->
      Column(
        modifier =
          Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(innerPadding)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        if (state.gone) {
          Text(
            text = "This item is no longer in the library.",
            style = MaterialTheme.typography.bodyMedium,
          )
        } else {
          Text(
            text = "${state.kind.label()} · ${state.progressLine(state.total)}",
            style = MaterialTheme.typography.bodyLarge,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { state.eventSink(ItemScreen.Event.Increment) }) { Text("+1") }
            OutlinedButton(onClick = { state.eventSink(ItemScreen.Event.StartCorrection) }) {
              Text("Correct progress")
            }
          }
          StatusRow(state.status, state.eventSink)
          HorizontalDivider()
          Text(text = "Trackers", style = MaterialTheme.typography.titleSmall)
          state.trackers.forEach { row -> TrackerRow(row) }
        }
      }
    }
    state.correcting?.let { correction -> CorrectionDialog(correction, state.eventSink) }
  }
}

/** AC-10: the local status, one chip each; a change owes every link its new target (rule 2). */
@Composable
private fun StatusRow(current: Status, sink: (ItemScreen.Event) -> Unit) {
  Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    Status.entries.forEach { status ->
      FilterChip(
        selected = current == status,
        onClick = { sink(ItemScreen.Event.SetStatus(status)) },
        label = { Text(status.label()) },
      )
    }
  }
}

/** AC-12: one linked tracker and its state, e.g. `Bangumi · failed: episode out of range`. */
@Composable
private fun TrackerRow(row: TrackedRow) {
  Text(
    text = "${row.tracker.label()} · ${row.state.label}",
    style = MaterialTheme.typography.bodyMedium,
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

private fun ItemScreen.State.progressLine(total: Int?): String =
  if (total == null) "$progress" else "$progress / $total"

private fun Kind.label(): String =
  when (this) {
    Kind.ANIME -> "Anime"
    Kind.MANGA -> "Manga"
    Kind.BOOK -> "Book"
  }

private fun Status.label(): String =
  when (this) {
    Status.PLANNING -> "Planning"
    Status.CURRENT -> "Current"
    Status.COMPLETED -> "Completed"
    Status.PAUSED -> "Paused"
    Status.DROPPED -> "Dropped"
  }
