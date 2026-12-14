package com.azusachino.hako.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.azusachino.hako.R
import com.azusachino.hako.add.label
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.shell.HakoScreenScaffold
import com.azusachino.hako.ui.CoverImage
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-59's screen: a pinned `64dp` `surfaceContainerHigh` pill SearchBar (Kazumi token), the kind
 * chips, and — pre-search — the recent queries and *Create local item*. A query's answers stream in
 * per pinned plugin: each result row carries its plugin, its total when the tracker sent one and,
 * when the collection already links it, the `In Collection` badge that opens the item instead of
 * the Add & Track sheet.
 */
@CircuitInject(SearchScreen::class, AppScope::class)
@Inject
class SearchUi : Ui<SearchScreen.State> {
  @Composable
  override fun Content(state: SearchScreen.State, modifier: Modifier) {
    HakoScreenScaffold(title = "Search", modifier = modifier) { innerPadding ->
      Column(modifier = Modifier.fillMaxSize().padding(innerPadding).imePadding()) {
        SearchField(state)
        KindChips(state)
        if (state.searching) {
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        state.failures.forEach { (tracker, message) ->
          Text(
            text = message,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
          )
        }
        state.signedOut.forEach { tracker ->
          Text(
            text = "${tracker.label()} needs a sign-in before it can search.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
          )
        }
        when {
          state.results.isNotEmpty() -> Results(state)
          state.searched && !state.searching ->
            Text(
              text = "No results",
              style = MaterialTheme.typography.bodyLarge,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
            )
          else -> PreSearch(state)
        }
      }
    }
  }
}

/**
 * AC-59's pinned search bar: a `64dp` `surfaceContainerHigh` pill that stays above the results once
 * submitted. The keyboard rises over the screen (`Modifier.imePadding()`), the documented way to
 * keep a text field above the IME edge-to-edge. Source:
 * <https://developer.android.com/develop/ui/compose/system/insets>.
 */
@Composable
private fun SearchField(state: SearchScreen.State) {
  Surface(
    shape = RoundedCornerShape(32.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
  ) {
    OutlinedTextField(
      value = state.query,
      onValueChange = { state.eventSink(SearchScreen.Event.ChangeQuery(it)) },
      modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
      placeholder = { Text("Search titles or ISBNs") },
      singleLine = true,
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
      keyboardActions = KeyboardActions(onSearch = { state.eventSink(SearchScreen.Event.Search) }),
      trailingIcon = {
        IconButton(onClick = { state.eventSink(SearchScreen.Event.Search) }) {
          Icon(painterResource(R.drawable.ic_nav_search), contentDescription = "Search")
        }
      },
    )
  }
}

/** AC-59: the kind the pinned plugins are asked for. */
@Composable
private fun KindChips(state: SearchScreen.State) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Kind.entries.forEach { kind ->
      FilterChip(
        selected = state.kind == kind,
        onClick = { state.eventSink(SearchScreen.Event.ChooseKind(kind)) },
        label = { Text(kind.label()) },
      )
    }
  }
}

/** AC-59's pre-search surface: the recent queries and *Create local item*. */
@Composable
private fun PreSearch(state: SearchScreen.State) {
  var creating by remember { mutableStateOf(false) }
  LazyColumn(
    modifier = Modifier.fillMaxWidth(),
    contentPadding = PaddingValues(bottom = 24.dp),
  ) {
    if (state.recents.isNotEmpty()) {
      item {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "Recent",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
          )
          TextButton(onClick = { state.eventSink(SearchScreen.Event.ClearRecents) }) {
            Text("Clear")
          }
        }
      }
      items(state.recents, key = { it }) { recent ->
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .clickable {
                state.eventSink(SearchScreen.Event.ChangeQuery(recent))
                state.eventSink(SearchScreen.Event.Search)
              }
              .padding(horizontal = 16.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = recent,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          TextButton(onClick = { state.eventSink(SearchScreen.Event.RemoveRecent(recent)) }) {
            Text("Remove")
          }
        }
      }
    }
    item(key = "create-local") {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .clickable { creating = true }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Icon(painterResource(R.drawable.ic_nav_add), contentDescription = null)
        Column {
          Text(text = "Create local item", style = MaterialTheme.typography.titleMedium)
          Text(
            text = "Track a title no ${state.kind.label()} tracker lists — it logs offline.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
  if (creating) {
    CreateLocalDialog(
      kind = state.kind.label(),
      onDismiss = { creating = false },
      onCreate = { title, total ->
        creating = false
        state.eventSink(SearchScreen.Event.CreateLocalItem(title, total, Status.PLANNING))
      },
    )
  }
}

/** AC-59: the manual title, its kind the selected chip's, its total optional, status `planning`. */
@Composable
private fun CreateLocalDialog(
  kind: String,
  onDismiss: () -> Unit,
  onCreate: (String, Int?) -> Unit,
) {
  var title by remember { mutableStateOf("") }
  var total by remember { mutableStateOf("") }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Create local item") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("A $kind only you track. It logs offline and can be linked to a tracker later.")
        OutlinedTextField(
          value = title,
          onValueChange = { title = it },
          label = { Text("Title") },
          singleLine = true,
        )
        OutlinedTextField(
          value = total,
          onValueChange = { total = it },
          label = { Text("Total (optional)") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
      }
    },
    confirmButton = {
      TextButton(
        enabled = title.isNotBlank(),
        onClick = { onCreate(title.trim(), total.toIntOrNull()) },
      ) {
        Text("Create")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

/** AC-59's results: cover, headline, the original under it, the plugin and total line. */
@Composable
private fun Results(state: SearchScreen.State) {
  LazyColumn(
    modifier = Modifier.fillMaxWidth(),
    contentPadding = PaddingValues(bottom = 24.dp),
  ) {
    items(state.results, key = { "${it.tracker.name}:${it.remoteId}" }) { row ->
      ResultRow(row) { state.eventSink(SearchScreen.Event.Open(row.tracker, row.remoteId)) }
    }
  }
}

@Composable
private fun ResultRow(row: SearchScreen.Row, onClick: () -> Unit) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    CoverImage(
      url = row.coverUrl,
      contentDescription = row.title,
      modifier = Modifier.width(56.dp),
    )
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = row.title,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      row.originalTitle?.let { original ->
        Text(
          text = original,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Text(
        text =
          buildString {
            append(row.tracker.label())
            row.total?.let { append(" · $it") }
            if (row.inCollection) append(" · In Collection")
          },
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
