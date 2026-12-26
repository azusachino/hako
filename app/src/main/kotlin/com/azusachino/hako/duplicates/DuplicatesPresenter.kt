package com.azusachino.hako.duplicates

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.data.DuplicateWork
import com.azusachino.hako.data.HakoRepository
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.launch

/** AC-87: rule 15's pairs, with the owner's ticks over each pair's own default. */
@AssistedInject
class DuplicatesPresenter(
  @Assisted private val navigator: Navigator,
  private val repository: HakoRepository,
) : Presenter<DuplicatesScreen.State> {
  @CircuitInject(DuplicatesScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): DuplicatesPresenter
  }

  @Composable
  override fun present(): DuplicatesScreen.State {
    val works by
      produceState<List<DuplicateWork>?>(null) { repository.duplicates().collect { value = it } }
    var flipped by remember { mutableStateOf(emptySet<String>()) }
    val scope = rememberCoroutineScope()
    val rows =
      works
        ?.sortedWith(compareBy({ it.keep.status == Status.COMPLETED }, { it.title.lowercase() }))
        ?.map {
          DuplicatesScreen.Row(it, (it.found.caution == null) != (it.found.dropId in flipped))
        }

    return DuplicatesScreen.State(rows) { event ->
      when (event) {
        is DuplicatesScreen.Event.Toggle ->
          flipped = if (event.dropId in flipped) flipped - event.dropId else flipped + event.dropId
        is DuplicatesScreen.Event.Different ->
          scope.launch { repository.markDifferent(event.work.found.pair) }
        DuplicatesScreen.Event.Merge ->
          scope.launch {
            repository.mergeDuplicates(rows.orEmpty().filter { it.ticked }.map { it.work.found })
          }
        DuplicatesScreen.Event.Back -> navigator.pop()
      }
    }
  }
}
