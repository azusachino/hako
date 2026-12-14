package com.azusachino.hako.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.Library
import com.azusachino.hako.search.SearchScreen
import com.azusachino.hako.settings.SettingsScreen
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.foundation.Navigator as newNavigator
import com.slack.circuit.foundation.navstack.rememberSaveableNavStack
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.launch

/**
 * AC-57: one Circuit `NavStack` whose root is the selected tab, switched with `resetRoot` and
 * Circuit's multiple-back-stacks options — the pattern Circuit documents for a bottom navigation
 * bar, in `Navigator.resetRoot`'s "Multiple back stacks" section and in the library's
 * `samples/bottom-navigation`: <https://slackhq.github.io/circuit/navigation/>.
 *
 * The stack is created here rather than in the activity because the shell's Ui draws the tabs' own
 * content: the presenter hands the same stack to that Ui, which wraps it in Circuit's interactive
 * navigator (the one that pops on the system back press). This presenter's own navigator only
 * resets the root and pushes the top bar's Search and Settings, so the two never disagree about a
 * screen.
 */
@AssistedInject
class ShellPresenter(private val repository: HakoRepository) : Presenter<ShellScreen.State> {
  @Composable
  override fun present(): ShellScreen.State {
    val navStack = rememberSaveableNavStack(root = Destination.HOME.screen)
    val navigator = remember(navStack) { newNavigator(navStack) {} }
    val library by repository.library().collectAsState(Library())
    val selected = Destination.of(navStack.rootRecord?.screen) ?: Destination.HOME
    val scope = rememberCoroutineScope()

    return ShellScreen.State(
      selected = selected,
      sync = SyncPill.of(library),
      navStack = navStack,
      eventSink = { event ->
        when (event) {
          is ShellScreen.Event.Select -> {
            // The tab is read from the stack at event time, not captured from the composition
            // that built this sink: a state handed out before the last re-composition would
            // otherwise name the wrong tab, and a same-tab answer would clear the stacks.
            val current = Destination.of(navStack.rootRecord?.screen) ?: Destination.HOME
            navigator.resetRoot(event.destination.screen, optionsFor(current, event.destination))
          }
          ShellScreen.Event.OpenSearch -> navigator.goTo(SearchScreen)
          ShellScreen.Event.OpenSettings -> navigator.goTo(SettingsScreen)
          // AC-37's Sync surface: the tap runs pull + outbox drain now, best effort offline.
          ShellScreen.Event.Sync -> scope.launch { repository.pull() }
        }
      },
    )
  }

  /**
   * AC-57: a new tab saves the one leaving and restores the one arriving, so each keeps its stack;
   * a tab tapped again drops what it had pushed and clears its saved state, landing on its root.
   */
  private fun optionsFor(current: Destination, next: Destination): Navigator.StateOptions =
    if (current == next) {
      Navigator.StateOptions(clear = true)
    } else {
      Navigator.StateOptions.SaveAndRestore
    }

  @CircuitInject(ShellScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(): ShellPresenter
  }
}
