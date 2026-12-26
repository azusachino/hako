package com.azusachino.hako.finished

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.Library
import com.azusachino.hako.data.progressLabel
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.launch

/** AC-88: the finished-looking works, all ticked until the owner unticks one. */
@AssistedInject
class FinishedPresenter(
  @Assisted private val navigator: Navigator,
  private val repository: HakoRepository,
) : Presenter<FinishedScreen.State> {
  @CircuitInject(FinishedScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): FinishedPresenter
  }

  @Composable
  override fun present(): FinishedScreen.State {
    val library by produceState<Library?>(null) { repository.library().collect { value = it } }
    var unticked by remember { mutableStateOf(emptySet<String>()) }
    val scope = rememberCoroutineScope()
    val rows = library?.let { shelf ->
      shelf
        .finished()
        .map {
          FinishedScreen.Row(
            id = it.id,
            title = shelf.title(it.id),
            coverUrl = shelf.cover(it.id),
            progressLabel = it.progressLabel(),
            ticked = it.id !in unticked,
          )
        }
        .sortedBy { it.title.lowercase() }
    }

    return FinishedScreen.State(rows) { event ->
      when (event) {
        is FinishedScreen.Event.Toggle ->
          unticked =
            if (event.itemId in unticked) unticked - event.itemId else unticked + event.itemId
        FinishedScreen.Event.Complete ->
          scope.launch {
            repository.completeFinished(
              rows.orEmpty().filter { it.ticked }.mapTo(mutableSetOf()) { it.id },
            )
          }
        FinishedScreen.Event.Back -> navigator.pop()
      }
    }
  }
}
