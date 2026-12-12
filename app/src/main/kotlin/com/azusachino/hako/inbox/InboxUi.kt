package com.azusachino.hako.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.azusachino.hako.add.label
import com.azusachino.hako.shell.HakoScreenScaffold
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-22's screen as AC-28's Inbox tab: one row per unmatched pulled entry, with link targets, *make
 * a new item* and *ignore* — the three answers that take it out of the inbox. It is a tab root, so
 * it has no back arrow; the badge on the bar counts what is here.
 */
@CircuitInject(InboxScreen::class, AppScope::class)
@Inject
class InboxUi : Ui<InboxScreen.State> {
  @Composable
  override fun Content(state: InboxScreen.State, modifier: Modifier) {
    HakoScreenScaffold(title = "Inbox", modifier = modifier) { innerPadding ->
      Column(modifier = Modifier.fillMaxSize().padding(innerPadding).padding(16.dp)) {
        state.message?.let { message ->
          Text(text = message, style = MaterialTheme.typography.bodySmall)
        }
        if (state.entries.isEmpty()) {
          Text(
            text = "Nothing to sort. A pull puts an unmatched collection entry here.",
            style = MaterialTheme.typography.bodyMedium,
          )
        }
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(state.entries, key = { "${it.tracker}-${it.remoteId}" }) { row ->
            Column(modifier = Modifier.fillMaxWidth()) {
              Text(text = row.label, style = MaterialTheme.typography.bodyLarge)
              Text(
                text = "${row.tracker.label()} · ${row.detail}",
                style = MaterialTheme.typography.bodySmall,
              )
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.targets.take(3).forEach { target ->
                  TextButton(
                    onClick = {
                      state.eventSink(
                        InboxScreen.Event.Link(row.tracker, row.remoteId, target.itemId),
                      )
                    },
                  ) {
                    Text("Link: ${target.title}")
                  }
                }
                OutlinedButton(
                  onClick = {
                    state.eventSink(InboxScreen.Event.MakeItem(row.tracker, row.remoteId))
                  },
                ) {
                  Text("Make item")
                }
                TextButton(
                  onClick = {
                    state.eventSink(InboxScreen.Event.Ignore(row.tracker, row.remoteId))
                  },
                ) {
                  Text("Ignore")
                }
              }
            }
            HorizontalDivider()
          }
        }
      }
    }
  }
}
