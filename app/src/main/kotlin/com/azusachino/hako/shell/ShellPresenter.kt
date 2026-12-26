package com.azusachino.hako.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.accounts.AccountSignIn
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.Library
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.sync.SyncScheduler
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.foundation.Navigator as newNavigator
import com.slack.circuit.foundation.navstack.rememberSaveableNavStack
import com.slack.circuit.retained.rememberRetained
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * AC-57: one Circuit `NavStack` whose root is the selected tab, switched with `resetRoot` — the
 * pattern Circuit documents for a bottom navigation bar, in `Navigator.resetRoot`'s "Multiple back
 * stacks" section: <https://slackhq.github.io/circuit/navigation/>.
 *
 * The stack is created here rather than in the activity because the shell's Ui draws the tabs' own
 * content: the presenter hands the same stack to that Ui, which wraps it in Circuit's interactive
 * navigator (the one that pops on the system back press). This presenter's own navigator only
 * resets the root on a tab tap; a screen inside a tab reaches another tab through [switchTab], on
 * the same stack, so no screen is ever pushed above a tab it does not belong to.
 *
 * AC-14 and AC-48: the app-open pull is here because the shell is composed for as long as the
 * activity is, whichever tab shows: one pull per app start, unless *sync on app open* is off.
 */
@AssistedInject
class ShellPresenter(
  private val repository: HakoRepository,
  private val tokenStore: TokenStore,
  private val accountSignIn: AccountSignIn,
  private val scheduler: SyncScheduler,
  private val store: SettingsStore,
) : Presenter<ShellScreen.State> {
  @Composable
  override fun present(): ShellScreen.State {
    val navStack = rememberSaveableNavStack(root = Destination.HOME.screen)
    val navigator = remember(navStack) { newNavigator(navStack) {} }
    val library by repository.library().collectAsState(Library())
    val selected = Destination.of(navStack.rootRecord?.screen) ?: Destination.HOME
    val scope = rememberCoroutineScope()
    // AC-37 (2026-12-20): the pill hides when no tracker is signed in. Tokens live in [TokenStore],
    // a plain file store with no flow, and the only writer is [AccountSignIn] — whose changes
    // counter re-reads the store here, so a sign-in or sign-out (including one whose browser
    // redirect lands on a running activity) redraws the bar with the pill shown or gone.
    val signInChanges by accountSignIn.changes.collectAsState()
    var signedIn by remember { mutableStateOf(emptySet<TrackerId>()) }
    LaunchedEffect(signInChanges) { signedIn = tokenStore.all().keys }

    // AC-14: an app start is a new activity, which is what retained state lives as long as; a
    // rotation keeps it. The flag is set only once the start has its answer, so a rotation during
    // the settings read starts the read again instead of losing the pull.
    var appOpenPulled by rememberRetained { mutableStateOf(false) }
    LaunchedEffect(Unit) {
      if (appOpenPulled) return@LaunchedEffect
      if (store.settings.first().syncOnOpen) scheduler.enqueuePullNow()
      appOpenPulled = true
    }

    return ShellScreen.State(
      selected = selected,
      sync = SyncPill.of(library),
      signedIn = signedIn,
      library = library,
      navStack = navStack,
      eventSink = { event ->
        when (event) {
          is ShellScreen.Event.Select -> {
            // The tab is read from the stack at event time, not captured from the composition
            // that built this sink: a state handed out before the last re-composition would
            // otherwise name the wrong tab, and a same-tab answer would land on the wrong root.
            val current = Destination.of(navStack.rootRecord?.screen) ?: Destination.HOME
            navigator.resetRoot(event.destination.screen, optionsFor(current, event.destination))
          }
          ShellScreen.Event.Sync -> scope.launch { repository.pull() }
        }
      },
    )
  }

  /**
   * AC-57 as the owner's phone review of 2026-12-20 reshaped it: a tab is always entered at its
   * root. A different tab lands on the arriving tab's root and its pushed screens are *not*
   * restored (Settings → Trackers → Home → Settings shows Settings, never Trackers again; the
   * root's scroll position is not kept either, which Circuit's all-or-nothing saved state makes the
   * same choice); a tab tapped again pops back to its root and clears whatever was saved for it.
   * Nothing ever restores a saved stack, so none is saved.
   */
  private fun optionsFor(current: Destination, next: Destination): Navigator.StateOptions =
    if (current == next) {
      Navigator.StateOptions(clear = true)
    } else {
      Navigator.StateOptions.Default
    }

  @CircuitInject(ShellScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(): ShellPresenter
  }
}

/**
 * AC-57: switches to [destination] from a screen inside another tab — Home's empty desk opening the
 * Explore tab, say — the way the bar's own tap does: the tab opens at its root, with nothing pushed
 * above it and nothing restored (2026-12-20). A screen's navigator is the shell's own, over the one
 * stack, so this lands the tab's root where the shell reads it; `goTo` on a tab's root screen
 * instead pushes a second root above the current tab, under its title — the defect the five tabs
 * replace.
 */
fun Navigator.switchTab(destination: Destination) {
  resetRoot(destination.screen, Navigator.StateOptions.Default)
}
