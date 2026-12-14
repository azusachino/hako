package com.azusachino.hako.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.azusachino.hako.ui.components.TonalCard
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
 * AC-57's Stats tab until slice 10 builds the real one out of the activity log: the shell owns this
 * minimal placeholder so the bar has its third tab from day one. Slice 10 replaces it with `stats/`
 * and the shell drops this file.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object StatsScreen : Screen {
  data object State : CircuitUiState
}

/** The placeholder's presenter: nothing to read yet, so the state is one object. */
@AssistedInject
class StatsPresenter(@Suppress("unused") @Assisted private val navigator: Navigator) :
  Presenter<StatsScreen.State> {
  @Composable override fun present(): StatsScreen.State = StatsScreen.State

  @CircuitInject(StatsScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): StatsPresenter
  }
}

/** The placeholder's Ui: one tonal card saying what lands here with slice 10. */
@CircuitInject(StatsScreen::class, AppScope::class)
@Inject
class StatsUi : Ui<StatsScreen.State> {
  @Composable
  override fun Content(state: StatsScreen.State, modifier: Modifier) {
    HakoScreenScaffold(title = "Stats", modifier = modifier) { innerPadding ->
      TonalCard(
        modifier = Modifier.padding(innerPadding).padding(16.dp).fillMaxWidth(),
      ) {
        Column(Modifier.padding(16.dp)) {
          Text(
            "Your rhythm",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
          Text(
            "What you finished, what is active and what you logged this month lands here with the Stats slice.",
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      }
    }
  }
}
