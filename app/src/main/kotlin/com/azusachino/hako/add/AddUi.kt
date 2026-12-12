package com.azusachino.hako.add

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.shell.HakoScreenScaffold
import com.azusachino.hako.ui.CoverImage
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-5 to AC-8's screen. The result row is where AC-5's two names show; AC-34's prefill arrives as
 * the picked row, so the owner sees what the Search tab handed over; the suggestion block is AC-6's
 * and AC-7's confirm-or-skip; the link block is AC-8's re-search, remove and offset. The app bar
 * carries the title and the back arrow, so the body has neither.
 *
 * The keyboard rises over the content rather than under it: the scrolling body is padded with
 * `Modifier.imePadding()`, the documented way to keep a text field above the IME in an edge-to-edge
 * Compose window. Source: <https://developer.android.com/develop/ui/compose/system/insets>.
 */
@CircuitInject(AddScreen::class, AppScope::class)
@Inject
class AddUi : Ui<AddScreen.State> {
  @Composable
  override fun Content(state: AddScreen.State, modifier: Modifier) {
    HakoScreenScaffold(
      title = if (state.links.isNotEmpty() || state.picked != null) "Add and link" else "Add",
      modifier = modifier,
      onBack = { state.eventSink(AddScreen.Event.Back) },
    ) { innerPadding ->
      Column(
        modifier =
          Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(innerPadding)
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (state.links.isNotEmpty()) LinkBlock(state)
        KindRow(state)
        SourceRow(state)
        OutlinedTextField(
          value = state.query,
          onValueChange = { state.eventSink(AddScreen.Event.ChangeQuery(it)) },
          modifier = Modifier.fillMaxWidth(),
          label = { Text("Title or ISBN") },
          singleLine = true,
        )
        Button(
          onClick = { state.eventSink(AddScreen.Event.Search) },
          enabled = state.query.isNotBlank(),
        ) {
          Text("Search ${state.source.label()}")
        }
        state.message?.let { message ->
          Text(
            text = message,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
          )
        }
        // AC-34: a pick that came with the screen (a Search result) has no first-search rows, so
        // the row says what is being added; a pick made here already shows among those rows.
        if (state.picked != null && state.candidates.isEmpty()) {
          PickedRow(state.picked, state.source)
        }
        state.candidates.forEach { row ->
          CandidateRow(row) { state.eventSink(AddScreen.Event.Pick(row.remoteId)) }
        }
        if (state.counterpart != null) {
          HorizontalDivider()
          Text(
            text = "On ${state.counterpart.label()}: confirm the counterpart or skip it.",
            style = MaterialTheme.typography.titleSmall,
          )
          state.suggestions.forEach { row ->
            CandidateRow(row) {
              state.eventSink(AddScreen.Event.Confirm(row.remoteId))
            }
          }
          OutlinedButton(onClick = { state.eventSink(AddScreen.Event.Skip) }) {
            Text("Skip ${state.counterpart.label()}")
          }
        }
      }
    }
  }
}

@Composable
private fun KindRow(state: AddScreen.State) {
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Kind.entries.forEach { kind ->
      FilterChip(
        selected = state.kind == kind,
        onClick = { state.eventSink(AddScreen.Event.ChooseKind(kind)) },
        label = { Text(kind.label()) },
      )
    }
  }
}

/** AC-8: only the kind's trackers are offered, so a disallowed one cannot be chosen. */
@Composable
private fun SourceRow(state: AddScreen.State) {
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    state.sources.forEach { tracker ->
      FilterChip(
        selected = state.source == tracker,
        onClick = { state.eventSink(AddScreen.Event.ChooseSource(tracker)) },
        label = { Text(tracker.label()) },
      )
    }
  }
}

/**
 * AC-5, AC-26 and AC-36: the candidate's cover, its names, and — when it is the pre-selected best
 * match — the word that says so. The row itself is the confirm tap the owner needs after a pick.
 */
@Composable
private fun CandidateRow(row: AddScreen.Row, onClick: () -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    CoverImage(
      url = row.coverUrl,
      contentDescription = row.title,
      modifier = Modifier.width(CoverWidth),
    )
    TextButton(onClick = onClick, modifier = Modifier.weight(1f)) {
      Column {
        Text(text = row.title, style = MaterialTheme.typography.bodyLarge)
        row.alternateTitle?.let { alternate ->
          Text(text = alternate, style = MaterialTheme.typography.bodySmall)
        }
        (row.titles - setOfNotNull(row.title, row.alternateTitle)).forEach { name ->
          Text(text = name, style = MaterialTheme.typography.bodySmall)
        }
        row.total?.let { total ->
          Text(text = "/ $total", style = MaterialTheme.typography.bodySmall)
        }
        if (row.selected) {
          Text(
            text = "Best match. This row is the confirm tap.",
            style = MaterialTheme.typography.titleSmall,
          )
        }
      }
    }
  }
}

/** AC-34: the pick a search result handed over, so the owner sees what this journey is adding. */
@Composable
private fun PickedRow(row: AddScreen.Row, source: TrackerId) {
  Column {
    Text(
      text = "Adding ${row.title} from ${source.label()}",
      style = MaterialTheme.typography.titleSmall,
    )
    row.alternateTitle?.let { alternate ->
      Text(text = alternate, style = MaterialTheme.typography.bodySmall)
    }
  }
}

/** AC-8: each link can be re-searched, removed, and an anime one's offset set. */
@Composable
private fun LinkBlock(state: AddScreen.State) {
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    state.links.forEach { link ->
      Column {
        Text(
          text =
            "${link.tracker.label()} · ${link.remoteId}" + if (link.missing) " · missing" else "",
          style = MaterialTheme.typography.titleSmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          OutlinedButton(onClick = { state.eventSink(AddScreen.Event.ReSearch(link.tracker)) }) {
            Text("Re-search")
          }
          OutlinedButton(onClick = { state.eventSink(AddScreen.Event.RemoveLink(link.tracker)) }) {
            Text("Remove")
          }
        }
        if (link.editableOffset)
          OffsetField(link) { offset ->
            state.eventSink(AddScreen.Event.SetOffset(link.tracker, offset))
          }
      }
      HorizontalDivider()
    }
  }
}

@Composable
private fun OffsetField(link: AddScreen.LinkRow, onSet: (Int) -> Unit) {
  var offset by remember(link.remoteId, link.offset) { mutableStateOf(link.offset.toString()) }
  OutlinedTextField(
    value = offset,
    onValueChange = { text ->
      offset = text
      text.toIntOrNull()?.takeIf { it >= 0 }?.let(onSet)
    },
    label = { Text("Episode offset") },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
  )
}

internal fun Kind.label(): String =
  when (this) {
    Kind.ANIME -> "Anime"
    Kind.MANGA -> "Manga"
    Kind.BOOK -> "Book"
  }

/** The cover's width on a candidate row; [CoverImage] keeps the 2:3 portrait shape from it. */
private val CoverWidth = 56.dp
