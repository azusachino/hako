package com.azusachino.hako.settings.collection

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
import com.azusachino.hako.settings.CollectionTab
import com.azusachino.hako.settings.CollectionViewMode
import com.azusachino.hako.settings.GridSize
import com.azusachino.hako.settings.SortOrder
import com.azusachino.hako.shell.HakoScreenScaffold
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-73: the opening tab as six choices with `All` first, the view as Grid/List, the grid size as
 * three, the sort order as three, and progress badges as a switch — each drawn from the stored
 * value the presenter read.
 */
@CircuitInject(CollectionSettingsScreen::class, AppScope::class)
@Inject
class CollectionSettingsUi : Ui<CollectionSettingsScreen.State> {
  @Composable
  override fun Content(state: CollectionSettingsScreen.State, modifier: Modifier) {
    HakoScreenScaffold(
      title = "Collection",
      modifier = modifier,
      onBack = { state.eventSink(CollectionSettingsScreen.Event.Back) },
    ) { innerPadding ->
      Column(
        modifier =
          Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(innerPadding),
      ) {
        Heading("Open on")
        CollectionTab.entries.forEach { tab ->
          Choice(
            title = tab.title(),
            chosen = state.collectionTab == tab,
            onChoose = {
              state.eventSink(CollectionSettingsScreen.Event.SetCollectionTab(tab))
            },
          )
        }
        HorizontalDivider()
        Heading("View")
        CollectionViewMode.entries.forEach { mode ->
          Choice(
            title = mode.title(),
            chosen = state.viewMode == mode,
            onChoose = {
              state.eventSink(CollectionSettingsScreen.Event.SetViewMode(mode))
            },
          )
        }
        HorizontalDivider()
        Heading("Grid size")
        GridSize.entries.forEach { gridSize ->
          Choice(
            title = gridSize.title(),
            chosen = state.gridSize == gridSize,
            onChoose = { state.eventSink(CollectionSettingsScreen.Event.SetGridSize(gridSize)) },
          )
        }
        HorizontalDivider()
        Heading("Sort by")
        SortOrder.entries.forEach { order ->
          Choice(
            title = order.title(),
            chosen = state.sortOrder == order,
            onChoose = { state.eventSink(CollectionSettingsScreen.Event.SetSortOrder(order)) },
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
                state.eventSink(CollectionSettingsScreen.Event.SetProgressBadges(it))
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

/** AC-73: the tab's name on the screen, which is the Collection's own tab label. */
internal fun CollectionTab.title(): String =
  when (this) {
    CollectionTab.ALL -> "All"
    CollectionTab.CURRENT -> "Current"
    CollectionTab.PLANNING -> "Planning"
    CollectionTab.COMPLETED -> "Completed"
    CollectionTab.PAUSED -> "Paused"
    CollectionTab.DROPPED -> "Dropped"
  }

/** AC-73: the view's name on the screen. */
internal fun CollectionViewMode.title(): String =
  when (this) {
    CollectionViewMode.GRID -> "Grid"
    CollectionViewMode.LIST -> "List"
  }

/** AC-47: the density's name on the screen. */
internal fun GridSize.title(): String =
  when (this) {
    GridSize.COMPACT -> "Compact"
    GridSize.COMFORTABLE -> "Comfortable"
    GridSize.LARGE -> "Large"
  }

/** AC-47: the order's name on the screen. */
internal fun SortOrder.title(): String =
  when (this) {
    SortOrder.TITLE -> "Title"
    SortOrder.LAST_UPDATED -> "Last updated"
    SortOrder.PROGRESS -> "Progress"
  }
