package com.azusachino.hako.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.azusachino.hako.R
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

/**
 * AC-46: a section's screen. Trackers shows the rows that already exist — Accounts (AC-1 to AC-4)
 * and the Bangumi import (AC-19 to AC-21) — so nothing the removed Me tab reached is unreachable;
 * the other five say what their slice will put there.
 */
@CircuitInject(SettingsSectionScreen::class, AppScope::class)
@Inject
class SettingsSectionUi : Ui<SettingsSectionScreen.State> {
  @Composable
  override fun Content(state: SettingsSectionScreen.State, modifier: Modifier) {
    HakoScreenScaffold(
      title = state.section.title,
      modifier = modifier,
      onBack = { state.eventSink(SettingsSectionScreen.Event.Back) },
    ) { innerPadding ->
      Column(
        modifier =
          Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(innerPadding),
      ) {
        if (state.section == SettingsSection.TRACKERS) {
          TrackersRows(state)
        } else {
          SectionPlaceholder(state.section)
        }
      }
    }
  }

  @Composable
  private fun TrackersRows(state: SettingsSectionScreen.State) {
    ListItem(
      headlineContent = { Text("Accounts") },
      supportingContent = { Text("Sign in to Bangumi, AniList and Hardcover") },
      leadingContent = {
        Icon(painterResource(R.drawable.ic_nav_accounts), contentDescription = null)
      },
      modifier = Modifier.clickable { state.eventSink(SettingsSectionScreen.Event.OpenAccounts) },
    )
    HorizontalDivider()
    ListItem(
      headlineContent = { Text("Import from Bangumi") },
      supportingContent = { Text("Bring in your collection, and match it on AniList") },
      leadingContent = {
        Icon(painterResource(R.drawable.ic_nav_import), contentDescription = null)
      },
      modifier = Modifier.clickable { state.eventSink(SettingsSectionScreen.Event.OpenImport) },
    )
  }

  @Composable
  private fun SectionPlaceholder(section: SettingsSection) {
    Column(
      modifier = Modifier.fillMaxSize().padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(text = section.summary, style = MaterialTheme.typography.bodyLarge)
      Text(text = "Not built yet.", style = MaterialTheme.typography.bodyMedium)
    }
  }
}
