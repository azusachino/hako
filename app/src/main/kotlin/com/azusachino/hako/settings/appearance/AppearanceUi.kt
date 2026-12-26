package com.azusachino.hako.settings.appearance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.azusachino.hako.settings.CollectionTab
import com.azusachino.hako.settings.ThemeMode
import com.azusachino.hako.shell.HakoScreenScaffold
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-44 and AC-45: the seed-color swatches in a grid, Dynamic (wallpaper) below them where the
 * device offers it, then the mode and the Pure black toggle. Every control sends one event; nothing
 * is held here, because the presenter reads the stored value back.
 */
@CircuitInject(AppearanceScreen::class, AppScope::class)
@Inject
class AppearanceUi : Ui<AppearanceScreen.State> {
  @Composable
  override fun Content(state: AppearanceScreen.State, modifier: Modifier) {
    HakoScreenScaffold(
      title = "Appearance",
      modifier = modifier,
      onBack = { state.eventSink(AppearanceScreen.Event.Back) },
    ) { innerPadding ->
      LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel("Theme color") }
        items(state.presets, key = { it.id }) { preset ->
          PresetCard(
            preset = preset,
            // AC-44: a preset is chosen only while Dynamic is off; choosing either clears the
            // other.
            chosen = !state.dynamic && preset.id == state.chosenPresetId,
            onClick = { state.eventSink(AppearanceScreen.Event.ChoosePreset(preset.id)) },
          )
        }
        if (state.dynamicAvailable) {
          item(span = { GridItemSpan(maxLineSpan) }) {
            // AC-44: Dynamic (wallpaper) sits below the presets, and is the offer Android 12 makes.
            ListItem(
              supportingContent = { Text("Take the colors from the wallpaper") },
              trailingContent = {
                if (state.dynamic) Icon(Icons.Filled.Check, contentDescription = "Selected")
              },
              modifier =
                Modifier.selectable(
                  selected = state.dynamic,
                  onClick = { state.eventSink(AppearanceScreen.Event.ChooseDynamic) },
                ),
            ) {
              Text("Dynamic (wallpaper)")
            }
          }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel("Theme mode") }
        item(span = { GridItemSpan(maxLineSpan) }) {
          // AC-45: Light, Dark or System, which is the default and follows the device.
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { mode ->
              FilterChip(
                selected = mode == state.mode,
                onClick = { state.eventSink(AppearanceScreen.Event.ChooseMode(mode)) },
                label = { Text(mode.label) },
              )
            }
          }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
          // AC-45: the toggle that draws the dark surfaces as #000000.
          ListItem(
            supportingContent = { Text("Draw dark surfaces as #000000") },
            trailingContent = {
              // AC-45: the row itself is the control, so the switch draws the value and is not a
              // second tap target that could disagree with it.
              Switch(checked = state.pureBlack, onCheckedChange = null)
            },
            modifier =
              Modifier.selectable(
                selected = state.pureBlack,
                onClick = {
                  state.eventSink(AppearanceScreen.Event.SetPureBlack(!state.pureBlack))
                },
              ),
          ) {
            Text("Pure black")
          }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
          // AC-92: the tab the Collection opens on, moved here from the retired Collection section.
          SectionLabel("Open Collection on")
        }
        CollectionTab.entries.forEach { tab ->
          item(span = { GridItemSpan(maxLineSpan) }) {
            val chosen = state.collectionTab == tab
            ListItem(
              trailingContent = { RadioButton(selected = chosen, onClick = null) },
              modifier =
                Modifier.selectable(
                  selected = chosen,
                  onClick = {
                    state.eventSink(AppearanceScreen.Event.SetCollectionTab(tab))
                  },
                ),
            ) {
              Text(tab.title())
            }
          }
        }
      }
    }
  }
}

/**
 * AC-44: one swatch's card. The block shows the swatch's light primary over its dark one, so both
 * variants are visible on the card; the check is drawn on the chosen swatch's card.
 */
@Composable
private fun PresetCard(
  preset: AppearanceScreen.State.Preset,
  chosen: Boolean,
  onClick: () -> Unit,
) {
  val shape = RoundedCornerShape(12.dp)
  Column(
    modifier =
      Modifier.clip(shape).selectable(selected = chosen, onClick = onClick).padding(bottom = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Box(
      modifier =
        Modifier.fillMaxWidth()
          .height(56.dp)
          .background(preset.light, shape)
          .border(
            2.dp,
            if (chosen) MaterialTheme.colorScheme.onSurface else Color.Transparent,
            shape,
          ),
      contentAlignment = Alignment.Center,
    ) {
      Box(
        modifier =
          Modifier.size(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(preset.dark, RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
      ) {
        if (chosen) {
          Icon(
            imageVector = Icons.Filled.Check,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(16.dp),
          )
        }
      }
    }
    Text(text = preset.name, style = MaterialTheme.typography.labelLarge)
  }
}

/** The picker's own headings, which separate the grid, the mode and the toggle. */
@Composable
private fun SectionLabel(text: String) {
  Text(
    text = text,
    style = MaterialTheme.typography.titleSmall,
    modifier = Modifier.padding(top = 8.dp),
  )
}

/** AC-45: the mode's own name, which is the one thing the chip shows and the index reuses. */
internal val ThemeMode.label: String
  get() =
    when (this) {
      ThemeMode.LIGHT -> "Light"
      ThemeMode.DARK -> "Dark"
      ThemeMode.SYSTEM -> "System"
    }

/** AC-92: the tab's name on the screen, which is the Collection's own tab label. */
internal fun CollectionTab.title(): String =
  when (this) {
    CollectionTab.ALL -> "All"
    CollectionTab.CURRENT -> "Current"
    CollectionTab.PLANNING -> "Planning"
    CollectionTab.COMPLETED -> "Completed"
    CollectionTab.PAUSED -> "Paused"
    CollectionTab.DROPPED -> "Dropped"
  }
