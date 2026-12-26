package com.azusachino.hako.settings.sync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.azusachino.hako.R
import com.azusachino.hako.settings.SyncInterval
import com.azusachino.hako.shell.HakoScreenScaffold
import com.azusachino.hako.sync.PullNow
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-48: *Sync now*, the interval as five choices, then *Wi-Fi only* and *sync on app open* as
 * switches.
 */
@CircuitInject(SyncSettingsScreen::class, AppScope::class)
@Inject
class SyncSettingsUi : Ui<SyncSettingsScreen.State> {
  @Composable
  override fun Content(state: SyncSettingsScreen.State, modifier: Modifier) {
    HakoScreenScaffold(
      title = "Sync",
      modifier = modifier,
      onBack = { state.eventSink(SyncSettingsScreen.Event.Back) },
    ) { innerPadding ->
      Column(
        modifier =
          Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(innerPadding),
      ) {
        val idle = state.pullNow == PullNow.IDLE
        ListItem(
          supportingContent = { Text(state.pullNow.supporting()) },
          leadingContent = {
            Icon(painterResource(R.drawable.ic_nav_sync), contentDescription = null)
          },
          modifier =
            Modifier.clickable(enabled = idle) {
              state.eventSink(SyncSettingsScreen.Event.SyncNow)
            },
        ) {
          Text("Sync now")
        }
        HorizontalDivider()
        Text(
          text = "Automatic sync",
          style = MaterialTheme.typography.titleSmall,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        SyncInterval.entries.forEach { interval ->
          val chosen = state.interval == interval
          ListItem(
            trailingContent = {
              RadioButton(
                selected = chosen,
                onClick = { state.eventSink(SyncSettingsScreen.Event.SetInterval(interval)) },
              )
            },
            modifier =
              Modifier.semantics { selected = chosen }
                .clickable { state.eventSink(SyncSettingsScreen.Event.SetInterval(interval)) },
          ) {
            Text(interval.title())
          }
        }
        HorizontalDivider()
        ListItem(
          supportingContent = { Text("Pull only on an unmetered network") },
          trailingContent = {
            Switch(
              checked = state.wifiOnly,
              onCheckedChange = { state.eventSink(SyncSettingsScreen.Event.SetWifiOnly(it)) },
            )
          },
        ) {
          Text("Wi-Fi only")
        }
        ListItem(
          supportingContent = { Text("Pull once when hako opens") },
          trailingContent = {
            Switch(
              checked = state.syncOnOpen,
              onCheckedChange = { state.eventSink(SyncSettingsScreen.Event.SetSyncOnOpen(it)) },
            )
          },
        ) {
          Text("Sync on app open")
        }
      }
    }
  }
}

/** AC-48: the line under *Sync now*. */
internal fun PullNow.supporting(): String =
  when (this) {
    PullNow.IDLE -> "Send your changes and get theirs"
    PullNow.WAITING -> "Waiting for a network"
    PullNow.RUNNING -> "Syncing…"
  }

/** AC-48: one choice's name on the screen; the spec names the interval in hours, `off` as off. */
internal fun SyncInterval.title(): String =
  when (this) {
    SyncInterval.OFF -> "Off"
    SyncInterval.ONE_HOUR -> "Every hour"
    SyncInterval.SIX_HOURS -> "Every 6 hours"
    SyncInterval.TWELVE_HOURS -> "Every 12 hours"
    SyncInterval.TWENTY_FOUR_HOURS -> "Every 24 hours"
  }
