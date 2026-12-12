package com.azusachino.hako.search

import androidx.compose.runtime.Composable
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject

/**
 * AC-28: the Search tab's placeholder. Slice 15 replaces this presenter with tracker search; the
 * shell, the tab stack and this screen's shape stay as they are.
 */
@AssistedInject
class SearchPresenter : Presenter<SearchScreen.State> {
  @Composable override fun present(): SearchScreen.State = SearchScreen.State(MESSAGE)

  @CircuitInject(SearchScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(): SearchPresenter
  }

  private companion object {
    const val MESSAGE: String = "Search comes in a later update."
  }
}
