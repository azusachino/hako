package com.azusachino.hako.importer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.azusachino.hako.accounts.label
import com.azusachino.hako.shell.HakoScreenScaffold
import com.azusachino.hako.ui.CoverImage
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-19 to AC-21's screen: the run's progress while it reads the collection, then one row per
 * imported title with its counterpart's cover and name — AC-36's match already ticked — and the
 * bulk answers select-all / confirm. It is pushed from Settings → Trackers, so its app bar carries
 * the back arrow that returns there.
 *
 * AC-50: the run reads Bangumi's collection here and AniList's in [AniListImportUi]; the title, the
 * row label and the confirm message all come from the state's source and counterpart, so the two
 * screens are the same screen over different collections.
 */
@CircuitInject(ImportScreen::class, AppScope::class)
@Inject
class ImportUi : Ui<ImportScreen.State> {
  @Composable
  override fun Content(state: ImportScreen.State, modifier: Modifier) =
    ImportContent(state = state, modifier = modifier)
}

/** AC-50: the AniList entry point's screen — AniList's collection, with Bangumi counterparts. */
@CircuitInject(AniListImportScreen::class, AppScope::class)
@Inject
class AniListImportUi : Ui<ImportScreen.State> {
  @Composable
  override fun Content(state: ImportScreen.State, modifier: Modifier) =
    ImportContent(state = state, modifier = modifier)
}

@Composable
private fun ImportContent(state: ImportScreen.State, modifier: Modifier) {
  HakoScreenScaffold(
    title = "Import from ${state.source.label()}",
    modifier = modifier,
    onBack = { state.eventSink(ImportScreen.Event.Back) },
  ) { innerPadding ->
    Column(modifier = Modifier.fillMaxSize().padding(innerPadding).padding(16.dp)) {
      if (state.reading) {
        Text(
          text =
            if (state.total == 0) "Reading your collection…"
            else "Reading your collection: ${state.done} / ${state.total}",
          style = MaterialTheme.typography.bodyMedium,
        )
        if (state.total > 0) {
          LinearProgressIndicator(
            progress = { state.done.toFloat() / state.total.toFloat() },
            modifier = Modifier.fillMaxWidth(),
          )
        }
      } else {
        Text(
          text = "Imported ${state.created} title${if (state.created == 1) "" else "s"}.",
          style = MaterialTheme.typography.bodyMedium,
        )
      }
      state.message?.let { message ->
        Text(text = message, style = MaterialTheme.typography.bodySmall)
      }
      if (state.suggestions.isNotEmpty()) {
        Text(
          text = "Confirm the ${state.counterpart.label()} counterparts to link:",
          style = MaterialTheme.typography.titleSmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(onClick = { state.eventSink(ImportScreen.Event.SelectAll) }) {
            Text("Select all")
          }
          OutlinedButton(onClick = { state.eventSink(ImportScreen.Event.SelectNone) }) {
            Text("Select none")
          }
        }
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(state.suggestions, key = { it.itemId }) { row ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Checkbox(
                checked = row.selected,
                onCheckedChange = { state.eventSink(ImportScreen.Event.Toggle(row.itemId)) },
              )
              CoverImage(
                url = row.coverUrl,
                contentDescription = row.candidateTitle,
                modifier = Modifier.width(CandidateCoverWidth),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(text = row.title, style = MaterialTheme.typography.bodyLarge)
                Text(
                  text = "${state.counterpart.label()}: ${row.candidateTitle}",
                  style = MaterialTheme.typography.bodySmall,
                )
              }
            }
            HorizontalDivider()
          }
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { state.eventSink(ImportScreen.Event.Confirm) }) { Text("Confirm") }
      }
    }
  }
}

/** The counterpart cover's width on a suggestion row; [CoverImage] keeps its 2:3 shape. */
private val CandidateCoverWidth = 48.dp
