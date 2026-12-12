package com.azusachino.hako.shell

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.foundation.NavigableCircuitContent
import com.slack.circuit.foundation.rememberCircuitNavigator
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-28 and AC-35: the bottom navigation bar over the selected tab's content, drawn edge-to-edge.
 * The content is Circuit's own [NavigableCircuitContent] over the stack the presenter owns, so back
 * presses, pop results and each tab's saved stack are Circuit's, not a copy of them.
 */
@CircuitInject(ShellScreen::class, AppScope::class)
@Inject
class ShellUi : Ui<ShellScreen.State> {
  @Composable
  override fun Content(state: ShellScreen.State, modifier: Modifier) {
    val navigator = rememberCircuitNavigator(state.navStack)
    Scaffold(
      modifier = modifier.fillMaxSize(),
      // The bottom bar pads for the navigation bar and each screen's app bar pads for the status
      // bar, so the scaffold adds neither a second time (AC-35).
      contentWindowInsets = WindowInsets(0, 0, 0, 0),
      bottomBar = { HakoNavigationBar(state) },
    ) { innerPadding ->
      NavigableCircuitContent(
        navigator = navigator,
        navStack = state.navStack,
        modifier = Modifier.fillMaxSize().padding(innerPadding),
      )
    }
  }
}

@Composable
private fun HakoNavigationBar(state: ShellScreen.State) {
  NavigationBar {
    Destination.entries.forEach { destination ->
      NavigationBarItem(
        selected = state.selected == destination,
        onClick = { state.eventSink(ShellScreen.Event.Select(destination)) },
        label = { Text(destination.label) },
        icon = {
          if (destination == Destination.INBOX && state.inboxCount > 0) {
            BadgedBox(badge = { Badge { Text(state.inboxCount.toString()) } }) {
              DestinationIcon(destination)
            }
          } else {
            DestinationIcon(destination)
          }
        },
      )
    }
  }
}

@Composable
private fun DestinationIcon(destination: Destination) {
  Icon(painter = painterResource(destination.icon), contentDescription = null)
}
