package com.azusachino.hako.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.test.test
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The minimal form of `aTrackedResultIsBadged...` (diagnose-8-1): `SearchPresenter.present` builds
 * a fresh `sink` each composition, closing over `ownedBy`, a plain `val` of that composition. A
 * test that keeps the *first* state's `eventSink` calls a sink whose `ownedBy` is still empty.
 */
@RunWith(RobolectricTestRunner::class)
class StaleSinkTest {
  private data class S(val owned: Boolean, val open: () -> String) : CircuitUiState

  private class P : Presenter<S> {
    @Composable
    override fun present(): S {
      var owned by remember { mutableStateOf(false) }
      val snapshot = owned // a composition's val, like SearchPresenter's `ownedBy`
      return S(owned) {
        owned = true
        if (snapshot) "item" else "sheet"
      }
    }
  }

  /** Green: the sink of the state the test just awaited reads the current value. */
  @Test
  fun theLatestStatesSinkSeesTheCurrentSnapshot() = runTest {
    P().test {
      awaitItem().open()
      assertEquals("item", awaitItem().open())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** Red: the first state's sink, called after the state changed, still answers from the first. */
  @Test
  fun theFirstStatesSinkKeepsTheFirstSnapshot() = runTest {
    P().test {
      val first = awaitItem()
      first.open()
      awaitItem()
      assertEquals("item", first.open())
      cancelAndIgnoreRemainingEvents()
    }
  }
}
