package com.azusachino.hako.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.azusachino.hako.R
import com.azusachino.hako.add.label
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.shell.HakoScreenScaffold
import com.azusachino.hako.ui.CoverImage
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-34's screen: a search field with the search IME action, the kind's chips and the trackers it
 * allows, then the results as cover rows. A row's cover is [CoverImage] at 2:3 and 56dp wide, the
 * headline is the name in the owner's language and the line under it the original one (AC-26).
 *
 * The keyboard rises over this screen rather than under the field: the content is padded with
 * `Modifier.imePadding()`, the documented way to keep a text field above the IME in an edge-to-edge
 * Compose window. Source: <https://developer.android.com/develop/ui/compose/system/insets>.
 */
@CircuitInject(SearchScreen::class, AppScope::class)
@Inject
class SearchUi : Ui<SearchScreen.State> {
  @Composable
  override fun Content(state: SearchScreen.State, modifier: Modifier) {
    HakoScreenScaffold(title = "Search", modifier = modifier) { innerPadding ->
      Column(modifier = Modifier.fillMaxSize().padding(innerPadding).imePadding()) {
        OutlinedTextField(
          value = state.query,
          onValueChange = { state.eventSink(SearchScreen.Event.ChangeQuery(it)) },
          modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, end = 16.dp),
          label = { Text("Title or ISBN") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
          keyboardActions =
            KeyboardActions(onSearch = { state.eventSink(SearchScreen.Event.Search) }),
          trailingIcon = {
            IconButton(onClick = { state.eventSink(SearchScreen.Event.Search) }) {
              Icon(painterResource(R.drawable.ic_nav_search), contentDescription = "Search")
            }
          },
        )
        ChoiceRows(state)
        state.message?.let { message ->
          Text(
            text = message,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp),
          )
        }
        if (state.signedOut) SignedOut(state)
        when {
          state.loading ->
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
          state.results.isEmpty() && state.searched && !state.signedOut ->
            Text(
              text = "No results",
              style = MaterialTheme.typography.bodyLarge,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
            )
          else ->
            LazyColumn(
              modifier = Modifier.fillMaxWidth(),
              contentPadding = PaddingValues(bottom = 24.dp),
            ) {
              items(state.results, key = { "${it.tracker.name}:${it.remoteId}" }) { row ->
                ResultRow(row) { state.eventSink(SearchScreen.Event.Open(row.remoteId)) }
              }
            }
        }
      }
    }
  }
}

/** AC-34: the kind, then only the trackers that kind allows (AC-8's rule, through `ItemSetup`). */
@Composable
private fun ChoiceRows(state: SearchScreen.State) {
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
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    state.sources.forEach { tracker ->
      FilterChip(
        selected = state.source == tracker,
        onClick = { state.eventSink(SearchScreen.Event.ChooseSource(tracker)) },
        label = { Text(tracker.label()) },
      )
    }
  }
}

/**
 * AC-1: a tracker with no token cannot answer a search, so the screen says which one and offers the
 * only thing that helps — its Accounts row.
 */
@Composable
private fun SignedOut(state: SearchScreen.State) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = "${state.source.label()} is signed out.",
      style = MaterialTheme.typography.bodyMedium,
      modifier = Modifier.weight(1f),
    )
    OutlinedButton(onClick = { state.eventSink(SearchScreen.Event.OpenAccounts) }) {
      Text("Sign in")
    }
  }
}

/**
 * AC-34's row: cover, headline, the original under it, and the kind. The row opens the add flow.
 */
@Composable
private fun ResultRow(row: SearchScreen.Row, onClick: () -> Unit) {
  Column {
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
          text = row.kind.label(),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    HorizontalDivider()
  }
}
