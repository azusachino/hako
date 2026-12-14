package com.azusachino.hako.shell

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.azusachino.hako.home.HomePresenter
import com.azusachino.hako.home.HomeScreen
import com.azusachino.hako.home.HomeUi
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.runtime.ui.Ui
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.Inject
import kotlinx.serialization.Serializable

/**
 * AC-57's Collection tab until slice 7 builds the full shelf. The brief keeps the existing library
 * screen on this tab meanwhile, so the screen's own state carries [HomeScreen.State] and both the
 * presenter and the Ui delegate to the home ones — the same grid, rooted on this tab's own stack.
 * Slice 7 replaces this whole file with `collection/` and the shell drops it.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object CollectionScreen : Screen {
  data class State(
    /** The library grid's state, presented by [HomePresenter] and drawn by [HomeUi]. */
    val home: HomeScreen.State,
  ) : CircuitUiState
}

/** The Collection tab's presenter while it hosts the existing library screen. */
@AssistedInject
class CollectionPresenter(
  @Assisted private val navigator: Navigator,
  private val homePresenterFactory: HomePresenter.Factory,
) : Presenter<CollectionScreen.State> {
  @Composable
  override fun present(): CollectionScreen.State =
    CollectionScreen.State(homePresenterFactory.create(navigator).present())

  @CircuitInject(CollectionScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): CollectionPresenter
  }
}

/** The Collection tab's Ui while it hosts the existing library screen. */
@CircuitInject(CollectionScreen::class, AppScope::class)
@Inject
class CollectionUi : Ui<CollectionScreen.State> {
  @Composable
  override fun Content(state: CollectionScreen.State, modifier: Modifier) {
    HomeUi().Content(state.home, modifier)
  }
}
