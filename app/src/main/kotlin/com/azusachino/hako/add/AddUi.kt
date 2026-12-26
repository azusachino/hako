package com.azusachino.hako.add

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.azusachino.hako.ui.CoverImage
import com.azusachino.hako.ui.components.TonalCard
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-60's sheet, pushed: the modal the related-work tap still opens as its own screen. The sheet's
 * content is [AddSheetContent], the one body the work's own page hosts over itself too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@CircuitInject(AddScreen::class, AppScope::class)
@Inject
class AddUi : Ui<AddScreen.State> {
  @Composable
  override fun Content(state: AddScreen.State, modifier: Modifier) {
    ModalBottomSheet(
      onDismissRequest = { state.eventSink(AddScreen.Event.Close) },
      modifier = modifier,
    ) {
      AddSheetContent(state)
    }
  }
}

/**
 * The add sheet hosted by a page: the same M3 modal over that page's own content, so the page stays
 * visible behind the scrim (the owner's round-2 review: the pushed sheet drew a blank grey screen
 * over the work). A tap outside is `onDismiss` — the host's word for the sheet's `Close` event.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSheet(state: AddScreen.State, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
  ModalBottomSheet(onDismissRequest = onDismiss, modifier = modifier) {
    AddSheetContent(state)
  }
}

/**
 * AC-60's sheet body: the pick's header, one suggestion row per other enabled, signed-in plugin for
 * the kind — the best match pre-selected, `Confirm`, `Change` (an inline re-search) or `Skip` — and
 * the sticky footer with `Add to Collection` and `Mark Finished` (AC-61's one-step save). A tap
 * outside is `Close`, and nothing links without a confirm.
 */
@Composable
internal fun AddSheetContent(state: AddScreen.State, modifier: Modifier = Modifier) {
  Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
    Header(state)
    if (state.loading) {
      LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
    }
    state.message?.let { message ->
      Text(
        text = message,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(vertical = 4.dp),
      )
    }
    if (state.counterparts.isNotEmpty()) {
      Text(
        text = "Track on other trackers",
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(vertical = 4.dp),
      )
    }
    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
      items(state.counterparts, key = { it.plugin.name }) { counterpart ->
        CounterpartRow(state, counterpart)
      }
    }
    Footer(state)
  }
}

/** The pick: its cover when the search carried one, its title, its kind and total. */
@Composable
private fun Header(state: AddScreen.State) {
  val pick = state.picked ?: return
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    CoverImage(
      url = pick.coverUrl,
      contentDescription = pick.title,
      modifier = Modifier.width(56.dp),
    )
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = pick.title,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      val total = state.total
      Text(
        text = pick.tracker.label() + (total?.let { " · $it" } ?: ""),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/**
 * AC-60: one plugin's suggestion row — the plugin's name, its candidates with the best match
 * pre-selected and tap-to-confirm, and its own search state. `Change` swaps the row for an inline
 * search; `Skip` removes the plugin from this save.
 */
@Composable
private fun CounterpartRow(state: AddScreen.State, counterpart: AddScreen.Counterpart) {
  var changing by remember(counterpart.plugin) { mutableStateOf(false) }
  TonalCard(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = counterpart.plugin.label(),
          style = MaterialTheme.typography.titleSmall,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { changing = !changing }) { Text("Change") }
        TextButton(onClick = { state.eventSink(AddScreen.Event.Skip(counterpart.plugin)) }) {
          Text("Skip")
        }
      }
      if (changing) {
        ChangeField(state, counterpart)
      } else if (counterpart.message != null) {
        Text(
          text = counterpart.message,
          color = MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodySmall,
        )
      } else if (counterpart.candidates.isEmpty() && !counterpart.searching) {
        Text(
          text = "No counterpart found.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        counterpart.candidates.forEach { candidate ->
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .clickable {
                  state.eventSink(AddScreen.Event.Confirm(counterpart.plugin, candidate.remoteId))
                }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            CoverImage(
              url = candidate.coverUrl,
              contentDescription = candidate.title,
              modifier = Modifier.width(40.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = candidate.title + if (candidate.selected) "  ✓" else "",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              candidate.alternateTitle?.let { alternate ->
                Text(
                  text = alternate,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Text(
                text = candidate.details(state.kind),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            if (candidate.selected) {
              Button(
                onClick = {
                  state.eventSink(AddScreen.Event.Confirm(counterpart.plugin, candidate.remoteId))
                },
              ) {
                Text("Confirm")
              }
            }
          }
        }
        if (counterpart.searching) {
          CircularProgressIndicator(modifier = Modifier.padding(vertical = 4.dp))
        }
      }
    }
  }
}

/** AC-60's Change: this plugin alone is searched again, by the query typed here. */
@Composable
private fun ChangeField(state: AddScreen.State, counterpart: AddScreen.Counterpart) {
  OutlinedTextField(
    value = counterpart.query,
    onValueChange = {
      state.eventSink(AddScreen.Event.ChangeQuery(counterpart.plugin, it))
    },
    modifier = Modifier.fillMaxWidth(),
    label = { Text("Search ${counterpart.plugin.label()}") },
    singleLine = true,
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    keyboardActions =
      KeyboardActions(
        onSearch = { state.eventSink(AddScreen.Event.SearchCounterpart(counterpart.plugin)) },
      ),
    trailingIcon = {
      TextButton(
        onClick = { state.eventSink(AddScreen.Event.SearchCounterpart(counterpart.plugin)) },
      ) {
        Text("Search")
      }
    },
  )
}

/** AC-61's sticky footer: the one-step save, either status. */
@Composable
private fun Footer(state: AddScreen.State) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (state.saving) {
      CircularProgressIndicator()
    }
    OutlinedButton(
      enabled = !state.saving && state.picked != null,
      onClick = { state.eventSink(AddScreen.Event.AddToCollection) },
      modifier = Modifier.weight(1f),
    ) {
      Text("Add to Collection")
    }
    Button(
      enabled = !state.saving && state.picked != null,
      onClick = { state.eventSink(AddScreen.Event.MarkFinished) },
      modifier = Modifier.weight(1f),
    ) {
      Text("Mark Finished")
    }
  }
}
