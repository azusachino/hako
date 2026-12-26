package com.azusachino.hako.finished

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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.azusachino.hako.shell.HakoScreenScaffold
import com.azusachino.hako.ui.CoverImage
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/** AC-88: the ticked list, and one button that says how many it marks completed. */
@CircuitInject(FinishedScreen::class, AppScope::class)
@Inject
class FinishedUi : Ui<FinishedScreen.State> {
  @Composable
  override fun Content(state: FinishedScreen.State, modifier: Modifier) {
    HakoScreenScaffold(
      title = "Looks finished",
      modifier = modifier,
      onBack = { state.eventSink(FinishedScreen.Event.Back) },
    ) { innerPadding ->
      val rows = state.rows ?: return@HakoScreenScaffold
      if (rows.isEmpty()) {
        Text("Nothing left to review.", modifier = Modifier.padding(innerPadding).padding(16.dp))
        return@HakoScreenScaffold
      }
      val ticked = rows.count { it.ticked }
      Column(Modifier.fillMaxSize().padding(innerPadding)) {
        Text(
          "You reached the end of these works, but they are still marked current. Marking them " +
            "completed also updates your trackers.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyColumn(Modifier.weight(1f).testTag("finished.list")) {
          items(rows, key = { it.id }) { FinishedRow(it, state.eventSink) }
        }
        Button(
          onClick = { state.eventSink(FinishedScreen.Event.Complete) },
          enabled = ticked > 0,
          modifier = Modifier.fillMaxWidth().padding(16.dp),
        ) {
          Text("Mark $ticked completed")
        }
      }
    }
  }
}

@Composable
private fun FinishedRow(row: FinishedScreen.Row, sink: (FinishedScreen.Event) -> Unit) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .toggleable(row.ticked, role = Role.Checkbox) { sink(FinishedScreen.Event.Toggle(row.id)) }
        .padding(horizontal = 16.dp, vertical = 8.dp)
        .testTag("finished.row"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Checkbox(checked = row.ticked, onCheckedChange = null)
    if (!row.coverUrl.isNullOrBlank()) {
      CoverImage(row.coverUrl, row.title, modifier = Modifier.width(48.dp))
    }
    Column(Modifier.weight(1f)) {
      Text(
        row.title,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        row.progressLabel,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
