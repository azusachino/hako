package com.azusachino.hako.search

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.azusachino.hako.R
import com.azusachino.hako.add.label
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.shell.LocalCoverTransition
import com.azusachino.hako.ui.CoverImage
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-59's screen, the root of AC-57's Explore tab: the shell's top bar titles the tab, so the
 * screen draws no bar of its own. Below it the stock M3 search field at its standard height (the
 * default `surfaceContainerHigh` pill — see [SearchField]), the kind chips, and — pre-search — the
 * recent queries and *Create local item*. A query's answers stream in per pinned plugin: each
 * result row carries its plugin, its total when the tracker sent one and, when the collection
 * already links it, the `In Collection` badge that opens the item instead of the Add & Track sheet.
 * A later slice adds the popular and calendar sections around the bar.
 */
@CircuitInject(SearchScreen::class, AppScope::class)
@Inject
class SearchUi : Ui<SearchScreen.State> {
  @Composable
  override fun Content(state: SearchScreen.State, modifier: Modifier) {
    // The screen is pushed above the Explore root (the shell's top bar steps aside), so it starts
    // at the window's very top: the status-bar padding here is what keeps the bar and everything
    // below it off the clock and status icons.
    Column(modifier = modifier.fillMaxSize().statusBarsPadding().imePadding()) {
      SearchField(state)
      KindChips(state)
      if (state.searching) {
        LinearProgressIndicator(
          modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("search.progress"),
        )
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

/**
 * AC-59's pinned search bar: the stock M3 `SearchBarDefaults.InputField` on the standard 56dp
 * `surfaceContainerHigh` pill with no outline, which stays above the results once submitted. The
 * pill is a plain `Surface` and not the state-based `SearchBar`: that one is only the collapsed
 * half of an expanding search and blocks the soft keyboard for its field (material3 1.5.0's
 * `DisableSoftKeyboard`), so a tap here focused the field and no keyboard came. It replaces the
 * hand-built outlined pill whose focused border ran under the status bar (the owner's phone review
 * of 2026-12-20); the screen pads the status bar above, so the bar sits inside the insets. A
 * leading search glyph, and a trailing clear once there is text to clear — the clear empties the
 * query and the results and keeps the focus in the field. The typed query lives in a
 * [TextFieldState], the component's own store: every edit echoes to the presenter as `ChangeQuery`
 * (the debounced search-as-you-type reads it, and the IME search reads it), and a query set outside
 * the field — a recents tap — is written back into the field. The keyboard rises over the screen
 * (`Modifier.imePadding()`), the documented way to keep a text field above the IME edge-to-edge.
 * Sources: <https://developer.android.com/develop/ui/compose/components/search-bar>,
 * <https://developer.android.com/reference/kotlin/androidx/compose/material3/SearchBarDefaults>.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun SearchField(state: SearchScreen.State) {
  val barState = rememberSearchBarState()
  val fieldState = remember { TextFieldState(state.query) }
  val fieldFocus = remember { FocusRequester() }
  val keyboard = LocalSoftwareKeyboardController.current
  // Search opens ready to type: focus, and the keyboard with it, once; the saved flag keeps Back
  // from a result or a rotation from raising the keyboard over the results again.
  var autoFocused by rememberSaveable { mutableStateOf(false) }
  LaunchedEffect(Unit) {
    if (!autoFocused) {
      autoFocused = true
      fieldFocus.requestFocus()
    }
  }
  // A query the field did not type — a recents tap fills it — is written into the field.
  LaunchedEffect(state.query) {
    if (fieldState.text.toString() != state.query) {
      fieldState.edit { replace(0, length, state.query) }
    }
  }
  // Every edit echoes to the presenter: the IME search action and the trailing clear both read
  // `State.query`, and the presenter's own search reads the query it was last told.
  LaunchedEffect(fieldState) {
    snapshotFlow { fieldState.text.toString() }
      .collect { state.eventSink(SearchScreen.Event.ChangeQuery(it)) }
  }
  Surface(
    shape = SearchBarDefaults.inputFieldShape,
    color = SearchBarDefaults.colors().containerColor,
    content = {
      SearchBarDefaults.InputField(
        textFieldState = fieldState,
        searchBarState = barState,
        onSearch = {
          state.eventSink(SearchScreen.Event.Search)
          // Compose leaves the keyboard up on the Search key; the results are under it.
          keyboard?.hide()
        },
        placeholder = { Text("Search titles or ISBNs") },
        leadingIcon = {
          Icon(painterResource(R.drawable.ic_nav_search), contentDescription = "Search")
        },
        trailingIcon = {
          if (state.query.isNotEmpty()) {
            IconButton(
              onClick = {
                // The clear empties the query (the presenter clears the results with it) and
                // keeps the focus in the field, so the next query costs no tap on the field.
                state.eventSink(SearchScreen.Event.ChangeQuery(""))
                fieldFocus.requestFocus()
              },
            ) {
              Icon(Icons.Filled.Close, contentDescription = "Clear")
            }
          }
        },
        modifier = Modifier.focusRequester(fieldFocus).testTag("search.field"),
      )
    },
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
  )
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
  val coverTransition = LocalCoverTransition.current
  LazyColumn(
    modifier = Modifier.fillMaxWidth(),
    contentPadding = PaddingValues(bottom = 24.dp),
  ) {
    items(state.results, key = { "${it.tracker.name}:${it.remoteId}" }) { row ->
      val coverKey = "search:${row.tracker.name}:${row.remoteId}"
      ResultRow(row, coverKey = coverKey) {
        coverTransition?.arm(coverKey)
        state.eventSink(SearchScreen.Event.Open(row.tracker, row.remoteId))
      }
    }
  }
}

@Composable
private fun ResultRow(row: SearchScreen.Row, coverKey: String, onClick: () -> Unit) {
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
      sharedCoverKey = coverKey,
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
