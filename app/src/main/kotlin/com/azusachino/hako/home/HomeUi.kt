package com.azusachino.hako.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.azusachino.hako.R
import com.azusachino.hako.add.label
import com.azusachino.hako.data.TrackedRow
import com.azusachino.hako.shell.HakoScreenScaffold
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-9's list as AC-28's Library tab: each `current` item with its title, its progress and a +1
 * control; AC-12's per-tracker states are on the row itself; AC-14's pull-to-refresh is the list's
 * own gesture. Add is the one button left, in the scaffold's floating action button; Inbox,
 * Accounts and Import are the destination and the Me tab now. PullToRefreshBox source:
 * <https://developer.android.com/develop/ui/compose/components/pull-to-refresh>.
 */
@CircuitInject(HomeScreen::class, AppScope::class)
@Inject
class HomeUi : Ui<HomeScreen.State> {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content(state: HomeScreen.State, modifier: Modifier) {
    HakoScreenScaffold(
      title = "Library",
      modifier = modifier,
      largeTitle = true,
      floatingActionButton = {
        ExtendedFloatingActionButton(
          onClick = { state.eventSink(HomeScreen.Event.OpenAdd) },
          icon = { Icon(painterResource(R.drawable.ic_nav_add), contentDescription = null) },
          text = { Text("Add") },
        )
      },
    ) { innerPadding ->
      PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = { state.eventSink(HomeScreen.Event.Refresh) },
        modifier = Modifier.fillMaxSize().padding(innerPadding),
      ) {
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          // The last row clears the floating action button rather than sitting under it.
          contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 96.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          if (state.items.isEmpty()) {
            item { EmptyLibrary { state.eventSink(HomeScreen.Event.OpenAdd) } }
          }
          items(state.items, key = { it.id }) { row -> InProgressRow(row, state.eventSink) }
        }
      }
    }
  }
}

/** AC-9: nothing in progress yet — one line, one icon, and the one action that starts a list. */
@Composable
private fun EmptyLibrary(onAdd: () -> Unit) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Icon(
      painter = painterResource(R.drawable.ic_nav_library),
      contentDescription = null,
      modifier = Modifier.size(48.dp),
      tint = MaterialTheme.colorScheme.primary,
    )
    Text(text = "Nothing in progress yet.", style = MaterialTheme.typography.bodyLarge)
    Button(onClick = onAdd) { Text("Add a title") }
  }
}

/** AC-9's row: the title opens the detail, the progress and +1 are the log action. */
@Composable
private fun InProgressRow(row: HomeScreen.Row, sink: (HomeScreen.Event) -> Unit) {
  Column(modifier = Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      TextButton(
        onClick = { sink(HomeScreen.Event.OpenItem(row.id)) },
        modifier = Modifier.weight(1f),
      ) {
        Column(modifier = Modifier.fillMaxWidth()) {
          Text(text = row.title, style = MaterialTheme.typography.bodyLarge)
          Text(text = row.progress, style = MaterialTheme.typography.bodyMedium)
          Text(text = row.trackers.describe(), style = MaterialTheme.typography.bodySmall)
        }
      }
      Button(onClick = { sink(HomeScreen.Event.Increment(row.id)) }) { Text("+1") }
    }
    HorizontalDivider()
  }
}

/** AC-12: one short line per linked tracker, e.g. `Bangumi synced · AniList pending`. */
internal fun List<TrackedRow>.describe(): String =
  joinToString(" · ") { row -> "${row.tracker.label()} ${row.state.label}" }
