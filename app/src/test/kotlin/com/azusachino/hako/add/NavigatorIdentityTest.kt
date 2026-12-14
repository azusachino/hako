package com.azusachino.hako.add

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The minimal form of the nine "No value produced in 3s" hangs (diagnose-8-1): the harness is sound
 * — a write made from a task launched on `rememberCoroutineScope` reaches the next emission, nested
 * or not — and the hang is the test waiting on a [FakeNavigator] that is not the one the presenter
 * was given.
 */
@RunWith(RobolectricTestRunner::class)
class NavigatorIdentityTest {
  private data class S(val message: String?, val go: () -> Unit) : CircuitUiState

  /** AddTrackPresenter's shape: a launch inside a launch, the write made in the inner one. */
  private class Saves(private val navigator: Navigator) : Presenter<S> {
    @Composable
    override fun present(): S {
      var message by remember { mutableStateOf<String?>(null) }
      val scope = rememberCoroutineScope()
      fun save() {
        scope.launch {
          message = "saving"
          navigator.pop()
        }
      }
      return S(message) { scope.launch { save() } }
    }
  }

  /** Control, green: the presenter's own navigator sees the pop, so Molecule delivers it. */
  @Test
  fun aPopOnTheNavigatorThePresenterWasGivenIsSeen() = runTest {
    val navigator = FakeNavigator(ROOT)
    Saves(navigator).test {
      awaitItem().go()
      awaitItem()
      navigator.awaitPop()
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Red: the helper in AddTrackPresenterTest builds `AddTrackPresenter(FakeNavigator(screen), ...)`
   * while the test keeps a second `FakeNavigator(screen)`; the pop lands on the first, and
   * `awaitPop` on the second times out after 3 s.
   */
  @Test
  fun aPopOnADifferentFakeNavigatorIsNeverSeen() = runTest {
    val given = FakeNavigator(ROOT)
    val watched = FakeNavigator(ROOT)
    Saves(given).test {
      awaitItem().go()
      awaitItem()
      watched.awaitPop()
      cancelAndIgnoreRemainingEvents()
    }
  }

  private companion object {
    val ROOT = AddScreen()
  }
}
