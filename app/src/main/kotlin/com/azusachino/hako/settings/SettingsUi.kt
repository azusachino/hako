package com.azusachino.hako.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.azusachino.hako.shell.HakoScreenScaffold
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/** AC-46: the six sections as rows, each naming what it holds and opening its own screen. */
@CircuitInject(SettingsScreen::class, AppScope::class)
@Inject
class SettingsUi : Ui<SettingsScreen.State> {
  @Composable
  override fun Content(state: SettingsScreen.State, modifier: Modifier) {
    HakoScreenScaffold(title = "Settings", modifier = modifier) { innerPadding ->
      Column(
        modifier =
          Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(innerPadding),
      ) {
        state.sections.forEachIndexed { index, section ->
          if (index > 0) HorizontalDivider()
          ListItem(
            headlineContent = { Text(section.title) },
            supportingContent = { Text(section.summary) },
            modifier = Modifier.clickable { state.eventSink(SettingsScreen.Event.Open(section)) },
          )
        }
      }
    }
  }
}
