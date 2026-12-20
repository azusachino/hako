package com.azusachino.hako.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.azusachino.hako.R
import com.azusachino.hako.search.SearchScreen
import com.azusachino.hako.ui.components.SysAppBar
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.foundation.NavigableCircuitContent
import com.slack.circuit.foundation.rememberCircuitNavigator
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.navigation.isAtRoot
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-57's adaptive shell over the selected tab's content, drawn edge-to-edge. Below `600dp` a
 * five-tab [NavigationBar]; at `600dp` and wider a [NavigationRail] with the same five destinations
 * beside a `16dp` left-rounded content surface. While a tab shows its own root, both widths draw
 * the flat top bar — the tab's title, the tab's own action (Explore's search glyph, design.md §5)
 * and the AC-37 tonal Sync pill; while a screen sits above the root, the shell draws no bar,
 * because that screen carries its own title and back arrow and nothing renders under another title
 * (the owner's decision of 2026-12-19). The content is Circuit's own [NavigableCircuitContent] over
 * the stack the presenter owns, so back presses and pop results are Circuit's, not a copy of them.
 */
@CircuitInject(ShellScreen::class, AppScope::class)
@Inject
class ShellUi : Ui<ShellScreen.State> {
  @Composable
  override fun Content(state: ShellScreen.State, modifier: Modifier) {
    val navigator = rememberCircuitNavigator(state.navStack)
    BoxWithConstraints(modifier.fillMaxSize()) {
      if (maxWidth >= EXPANDED) {
        WideShell(state, navigator)
      } else {
        CompactShell(state, navigator)
      }
    }
  }
}

/** AC-57: the rail takes over at and above 600dp of width. */
private val EXPANDED = 600.dp

@Composable
private fun CompactShell(state: ShellScreen.State, navigator: Navigator) {
  Scaffold(
    modifier = Modifier.fillMaxSize(),
    // The bottom bar pads for the navigation bar and the top bar on screen — the shell's at a tab's
    // root, the pushed screen's own above it — pads for the status bar, so the scaffold adds
    // neither a second time (AC-35).
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
    topBar = { ShellTopBarAtRoot(state, navigator) },
    bottomBar = { ShellNavigationBar(state) },
  ) { innerPadding ->
    NavigableCircuitContent(
      navigator = navigator,
      navStack = state.navStack,
      modifier = Modifier.fillMaxSize().padding(innerPadding),
      decoratorFactory = HakoNavDecoratorFactory,
    )
  }
}

/**
 * The shell's top bar, drawn only while the tab shows its root. A pushed screen brings its own bar
 * through [HakoScreenScaffold] (or its own back arrow, as the Detail page does), so a second one
 * here would stack a tab's title over that screen's — the defect the owner saw.
 */
@Composable
private fun ShellTopBarAtRoot(state: ShellScreen.State, navigator: Navigator) {
  if (state.navStack.isAtRoot) ShellTopBar(state, navigator)
}

@Composable
private fun WideShell(state: ShellScreen.State, navigator: Navigator) {
  Scaffold(
    modifier = Modifier.fillMaxSize(),
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
    topBar = { ShellTopBarAtRoot(state, navigator) },
  ) { innerPadding ->
    Row(Modifier.fillMaxSize().padding(innerPadding)) {
      NavigationRail(
        modifier = Modifier.testTag("shell.navigationRail"),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
      ) {
        Destination.entries.forEach { destination ->
          NavigationRailItem(
            selected = state.selected == destination,
            onClick = { state.eventSink(ShellScreen.Event.Select(destination)) },
            label = { Text(destination.label) },
            icon = { DestinationIcon(destination) },
          )
        }
      }
      // AC-57: the tab content beside the rail is a 16dp left-rounded surface.
      NavigableCircuitContent(
        navigator = navigator,
        navStack = state.navStack,
        modifier =
          Modifier.weight(1f)
            .fillMaxSize()
            .clip(RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp))
            .background(MaterialTheme.colorScheme.surface),
        decoratorFactory = HakoNavDecoratorFactory,
      )
    }
  }
}

/** The flat top bar over a tab's root: its title, the tab's own action, and AC-37's Sync pill. */
@Composable
private fun ShellTopBar(state: ShellScreen.State, navigator: Navigator) {
  SysAppBar(title = state.selected.label, modifier = Modifier.testTag("shell.topBar")) {
    // design.md §5: Explore keeps search reachable from the tab's top-bar glyph. It pushes the
    // existing Global Search onto the Explore tab's own stack — nothing above another tab — so the
    // bar steps aside (this screen is no longer at the root) and the system back returns here.
    if (state.selected == Destination.EXPLORE) {
      IconButton(
        onClick = { navigator.goTo(SearchScreen) },
        modifier = Modifier.testTag("shell.search"),
      ) {
        Icon(painterResource(R.drawable.ic_nav_search), contentDescription = "Search")
      }
    }
    SyncPill(
      sync = state.sync,
      onClick = { state.eventSink(ShellScreen.Event.Sync) },
      modifier = Modifier.testTag("shell.syncPill"),
    )
  }
}

/** AC-37's tonal Sync pill: overall sync state, tapped to pull and drain now. */
@Composable
private fun SyncPill(sync: SyncPill, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val (container, content) =
    when (sync) {
      SyncPill.SYNCED ->
        MaterialTheme.colorScheme.secondaryContainer to
          MaterialTheme.colorScheme.onSecondaryContainer
      SyncPill.PENDING ->
        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
      SyncPill.FAILED ->
        MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
  Surface(
    onClick = onClick,
    modifier = modifier,
    shape = RoundedCornerShape(24.dp),
    color = container,
    contentColor = content,
  ) {
    Text(
      sync.label,
      modifier =
        Modifier.padding(horizontal = 12.dp, vertical = 6.dp).semantics {
          contentDescription = "Sync: ${sync.label}"
        },
      style = MaterialTheme.typography.labelLarge,
    )
  }
}

@Composable
private fun ShellNavigationBar(state: ShellScreen.State) {
  NavigationBar(modifier = Modifier.testTag("shell.navigationBar")) {
    Destination.entries.forEach { destination ->
      NavigationBarItem(
        selected = state.selected == destination,
        onClick = { state.eventSink(ShellScreen.Event.Select(destination)) },
        label = { Text(destination.label) },
        icon = { DestinationIcon(destination) },
      )
    }
  }
}

@Composable
private fun DestinationIcon(destination: Destination) {
  Icon(painter = painterResource(destination.icon), contentDescription = null)
}
