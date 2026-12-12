package com.azusachino.hako.settings.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.azusachino.hako.settings.GridSize
import com.azusachino.hako.settings.LibraryTab
import com.azusachino.hako.settings.SortOrder
import com.azusachino.hako.shell.HakoScreenScaffold
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-47: the grid size as three choices, the opening tab as five, the sort order as three, and
 * progress badges as a switch — each drawn from the stored value the presenter read.
 */
@CircuitInject(LibrarySettingsScreen::class, AppScope::class)
@Inject
class LibrarySettingsUi : Ui<LibrarySettingsScreen.State> {
  @Composable
  override fun Content(state: LibrarySettingsScreen.State, modifier: Modifier) {
    HakoScreenScaffold(
      title = "Library",
      modifier = modifier,
      onBack = { state.eventSink(LibrarySettingsScreen.Event.Back) },
    ) { innerPadding ->
      Column(
        modifier =
          Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(innerPadding),
      ) {
        Heading("Grid size")
        GridSize.entries.forEach { gridSize ->
          Choice(
            title = gridSize.title(),
            chosen = state.gridSize == gridSize,
            onChoose = { state.eventSink(LibrarySettingsScreen.Event.SetGridSize(gridSize)) },
          )
        }
        HorizontalDivider()
        Heading("Open on")
        LibraryTab.entries.forEach { tab ->
          Choice(
            title = tab.title(),
            chosen = state.libraryTab == tab,
            onChoose = { state.eventSink(LibrarySettingsScreen.Event.SetLibraryTab(tab)) },
          )
        }
        HorizontalDivider()
        Heading("Sort by")
        SortOrder.entries.forEach { order ->
          Choice(
            title = order.title(),
            chosen = state.sortOrder == order,
            onChoose = { state.eventSink(LibrarySettingsScreen.Event.SetSortOrder(order)) },
          )
        }
        HorizontalDivider()
        ListItem(
          headlineContent = { Text("Progress badges") },
          supportingContent = { Text("Show each title's progress on its cover") },
          trailingContent = {
            Switch(
              checked = state.progressBadges,
              onCheckedChange = {
                state.eventSink(LibrarySettingsScreen.Event.SetProgressBadges(it))
              },
            )
          },
        )
      }
    }
  }
}

@Composable
private fun Heading(text: String) {
  Text(
    text = text,
    style = MaterialTheme.typography.titleSmall,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
  )
}

/** One choice of a group: the row and its radio button send the same event. */
@Composable
private fun Choice(title: String, chosen: Boolean, onChoose: () -> Unit) {
  ListItem(
    headlineContent = { Text(title) },
    trailingContent = { RadioButton(selected = chosen, onClick = onChoose) },
    modifier = Modifier.semantics { selected = chosen }.clickable(onClick = onChoose),
  )
}

/** AC-47: the density's name on the screen. */
internal fun GridSize.title(): String =
  when (this) {
    GridSize.COMPACT -> "Compact"
    GridSize.COMFORTABLE -> "Comfortable"
    GridSize.LARGE -> "Large"
  }

/** AC-47: the tab's name on the screen, which is the Library's own tab label. */
internal fun LibraryTab.title(): String =
  when (this) {
    LibraryTab.CURRENT -> "Current"
    LibraryTab.PLANNING -> "Planning"
    LibraryTab.COMPLETED -> "Completed"
    LibraryTab.PAUSED -> "Paused"
    LibraryTab.DROPPED -> "Dropped"
  }

/** AC-47: the order's name on the screen. */
internal fun SortOrder.title(): String =
  when (this) {
    SortOrder.TITLE -> "Title"
    SortOrder.LAST_UPDATED -> "Last updated"
    SortOrder.PROGRESS -> "Progress"
  }
