package com.azusachino.hako.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-46: the six sections as rows, each led by its Material glyph, naming what it holds and opening
 * its own screen. The index is the Settings tab's root (AC-57): the shell's top bar above carries
 * the title, so this screen draws no bar of its own.
 */
@CircuitInject(SettingsScreen::class, AppScope::class)
@Inject
class SettingsUi : Ui<SettingsScreen.State> {
  @Composable
  override fun Content(state: SettingsScreen.State, modifier: Modifier) {
    Column(
      modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()),
    ) {
      state.sections.forEachIndexed { index, section ->
        if (index > 0) HorizontalDivider()
        ListItem(
          headlineContent = { Text(section.title) },
          supportingContent = { Text(section.summary) },
          leadingContent = {
            // The title names the row, so the glyph stays decorative.
            Icon(
              painterResource(section.icon),
              contentDescription = null,
              modifier = Modifier.testTag("settings.icon.${section.name}"),
            )
          },
          modifier = Modifier.clickable { state.eventSink(SettingsScreen.Event.Open(section)) },
        )
      }
    }
  }
}
