package com.azusachino.hako.duplicates

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.azusachino.hako.add.label
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.sync.Duplicate
import com.azusachino.hako.data.DuplicateWork
import com.azusachino.hako.data.progressLabel
import com.azusachino.hako.shell.HakoScreenScaffold
import com.azusachino.hako.ui.CoverImage
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/** AC-87: the ticked list, and one button that says how many it merges. */
@CircuitInject(DuplicatesScreen::class, AppScope::class)
@Inject
class DuplicatesUi : Ui<DuplicatesScreen.State> {
  @Composable
  override fun Content(state: DuplicatesScreen.State, modifier: Modifier) {
    HakoScreenScaffold(
      title = "Duplicates",
      modifier = modifier,
      onBack = { state.eventSink(DuplicatesScreen.Event.Back) },
    ) { innerPadding ->
      val rows = state.rows ?: return@HakoScreenScaffold
      if (rows.isEmpty()) {
        Text("No duplicates.", modifier = Modifier.padding(innerPadding).padding(16.dp))
        return@HakoScreenScaffold
      }
      val ticked = rows.count { it.ticked }
      Column(Modifier.fillMaxSize().padding(innerPadding)) {
        Text(
          "Each pair looks like one work. Merging changes nothing on your trackers, and you can " +
            "split a work again from its page.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyColumn(Modifier.weight(1f).testTag("duplicates.list")) {
          items(rows, key = { it.work.found.dropId }) { DuplicateRow(it, state.eventSink) }
        }
        Button(
          onClick = { state.eventSink(DuplicatesScreen.Event.Merge) },
          enabled = ticked > 0,
          modifier = Modifier.fillMaxWidth().padding(16.dp),
        ) {
          Text("Merge $ticked")
        }
      }
    }
  }
}

@Composable
private fun DuplicateRow(row: DuplicatesScreen.Row, sink: (DuplicatesScreen.Event) -> Unit) {
  val work = row.work
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .toggleable(row.ticked, role = Role.Checkbox) {
          sink(DuplicatesScreen.Event.Toggle(work.found.dropId))
        }
        .padding(horizontal = 16.dp, vertical = 8.dp)
        .testTag("duplicates.row"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Checkbox(checked = row.ticked, onCheckedChange = null)
    if (!work.coverUrl.isNullOrBlank()) {
      CoverImage(work.coverUrl, work.title, modifier = Modifier.width(48.dp))
    }
    Column(Modifier.weight(1f)) {
      Name(work.keep.links.first().tracker.label(), work.title)
      Name(work.drop.links.first().tracker.label(), work.otherTitle)
      Text(
        "${work.keep.kind.label()} · ${work.keep.status.label()} · ${work.keep.progressLabel()}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      work.warning()?.let {
        Text(
          it,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
        )
      }
    }
    TextButton(onClick = { sink(DuplicatesScreen.Event.Different(work)) }) { Text("Different") }
  }
}

@Composable
private fun Name(tracker: String, title: String) {
  Text(
    "$tracker: $title",
    style = MaterialTheme.typography.bodyMedium,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
  )
}

private fun DuplicateWork.warning(): String? =
  when (found.caution) {
    null -> null
    Duplicate.Caution.MARKS -> "Only a mark like ! differs, which can mean a sequel"
    Duplicate.Caution.TOTALS -> "Lengths differ: ${keep.total} and ${drop.total}"
  }

private fun Status.label(): String = name.lowercase().replaceFirstChar(Char::uppercase)
