package com.azusachino.hako.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.azusachino.hako.data.HakoRepository
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.foundation.Navigator as newNavigator
import com.slack.circuit.foundation.navstack.rememberSaveableNavStack
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject

/**
 * AC-28: one Circuit `NavStack` whose root is the selected tab, switched with `resetRoot` and
 * Circuit's multiple-back-stacks options — the pattern Circuit documents for a bottom navigation
 * bar, in `Navigator.resetRoot`'s "Multiple back stacks" section and in the library's
 * `samples/bottom-navigation`: <https://slackhq.github.io/circuit/navigation/>.
 *
 * The stack is created here rather than in the activity because the shell's Ui draws the tabs' own
 * content: the presenter hands the same stack to that Ui, which wraps it in Circuit's interactive
 * navigator (the one that pops on the system back press). This presenter's own navigator only
 * resets the root, so the two never disagree about a screen.
 */
@AssistedInject
class ShellPresenter(private val repository: HakoRepository) : Presenter<ShellScreen.State> {
  @Composable
  override fun present(): ShellScreen.State {
    val navStack = rememberSaveableNavStack(root = Destination.LIBRARY.screen)
    val navigator = remember(navStack) { newNavigator(navStack) {} }
    val inbox by repository.inbox().collectAsState(emptyList())
    val selected = Destination.of(navStack.rootRecord?.screen) ?: Destination.LIBRARY

    return ShellScreen.State(
      selected = selected,
      inboxCount = inbox.size,
      navStack = navStack,
      eventSink = { event ->
        when (event) {
          is ShellScreen.Event.Select ->
            navigator.resetRoot(event.destination.screen, optionsFor(selected, event.destination))
        }
      },
    )
  }

  /**
   * AC-28: a new tab saves the one leaving and restores the one arriving, so each keeps its stack;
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
