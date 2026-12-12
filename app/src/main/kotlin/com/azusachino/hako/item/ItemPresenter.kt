package com.azusachino.hako.item

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.Library
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.launch

/**
 * AC-10 to AC-12's presenter. Each action is one [HakoRepository] call: the engine replaces the
 * item's owed write for every link and the drain is queued behind it (rules 1 and 2), so the screen
 * shows the new state from [HakoRepository.library] without waiting for any tracker.
 */
@AssistedInject
class ItemPresenter(
  @Assisted private val navigator: Navigator,
  @Assisted private val screen: ItemScreen,
  private val repository: HakoRepository,
) : Presenter<ItemScreen.State> {
  @CircuitInject(ItemScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator, @Assisted screen: ItemScreen): ItemPresenter
  }

  @Composable
  override fun present(): ItemScreen.State {
    val library by repository.library().collectAsState(Library())
    var correction by remember { mutableStateOf<ItemScreen.Correction?>(null) }
    val scope = rememberCoroutineScope()
    val item = library.item(screen.itemId)

    return ItemScreen.State(
      gone = item == null,
      title = library.title(screen.itemId),
      kind = item?.kind ?: Kind.ANIME,
      status = item?.status ?: Status.PLANNING,
      progress = item?.progress ?: 0,
      total = item?.total,
      trackers = item?.let { library.trackers(it) }.orEmpty(),
      correcting = correction,
      eventSink = { event ->
        when (event) {
          ItemScreen.Event.Increment -> scope.launch { repository.increment(screen.itemId) }
          is ItemScreen.Event.SetStatus ->
            scope.launch { repository.log(screen.itemId, status = event.status) }
          // Rule 4: the field starts at the local progress, which is what the owner is correcting.
          ItemScreen.Event.StartCorrection ->
            correction =
              ItemScreen.Correction(
                text = (item?.progress ?: 0).toString(),
                exact = item?.progress ?: 0,
              )
          is ItemScreen.Event.ChangeCorrection ->
            correction = ItemScreen.Correction(event.text, event.text.toIntOrNull())
          ItemScreen.Event.ConfirmCorrection -> {
            val exact = correction?.exact
            correction = null
            if (exact != null && exact >= 0) {
              scope.launch { repository.log(screen.itemId, progress = exact, exact = true) }
            }
          }
          ItemScreen.Event.CancelCorrection -> correction = null
          ItemScreen.Event.Back -> navigator.pop()
        }
      },
    )
  }
}
