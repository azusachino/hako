package com.azusachino.hako.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.azusachino.hako.ui.components.TonalCard
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-46 and AC-92: three groups — Display, Sync and App — each a `titleSmall` `primary` w600 header
 * 8dp above one 16dp [TonalCard] of rows. Every row leads with its Material glyph, shows its title
 * and the current value, holds at least 48dp high, and opens its own screen. The index is the
 * Settings tab's root (AC-57): the shell's top bar above carries the title, so this screen draws no
 * bar of its own. The wide-screen two-pane layout in design.md §10 is not built.
 */
@CircuitInject(SettingsScreen::class, AppScope::class)
@Inject
class SettingsUi : Ui<SettingsScreen.State> {
  @Composable
  override fun Content(state: SettingsScreen.State, modifier: Modifier) {
    Column(modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
      state.groups.forEach { group ->
        Text(
          text = group.title,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.W600,
          color = MaterialTheme.colorScheme.primary,
          modifier =
            Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)
              .testTag("settings.group.${group.title}"),
        )
        TonalCard(
          modifier =
            Modifier.fillMaxWidth()
              .padding(horizontal = 16.dp)
              .testTag("settings.card.${group.title}"),
        ) {
          group.rows.forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider()
            ListItem(
              // AC-92: the row lets the group's TonalCard show through, so every row sits on the
              // card's color instead of painting a band of its own over it.
              colors = ListItemDefaults.colors(containerColor = Color.Transparent),
              supportingContent = { Text(row.value) },
              leadingContent = {
                // The title names the row, so the glyph stays decorative.
                Icon(
                  painterResource(row.section.icon),
                  contentDescription = null,
                  modifier = Modifier.testTag("settings.icon.${row.section.name}"),
                )
              },
              modifier =
                Modifier.defaultMinSize(minHeight = 48.dp)
                  .testTag("settings.row.${row.section.name}")
                  .clickable { state.eventSink(SettingsScreen.Event.Open(row.section)) },
            ) {
              Text(row.title)
            }
          }
        }
      }
      Spacer(Modifier.height(16.dp))
    }
  }
}
