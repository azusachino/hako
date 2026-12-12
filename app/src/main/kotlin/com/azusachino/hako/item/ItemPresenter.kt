package com.azusachino.hako.item

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.Library
import com.azusachino.hako.data.LinkSync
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
 *
 * AC-31 reads its header and its tracker rows out of the same [Library] emission: the cover and the
 * merged names are the read model's ([Library.cover], [Library.titles]) and each tracker's own name
 * comes from its link's confirmed entry, so nothing here changes what is synced.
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
    val title = library.title(screen.itemId)
    // AC-12's per-link states keep their own order; a row joins on its tracker, never on position.
    val syncs =
      item?.let { library.trackers(it) }.orEmpty().associate { row -> row.tracker to row.state }

    return ItemScreen.State(
      gone = item == null,
      title = title,
      coverUrl = library.cover(screen.itemId),
      otherTitles = library.titles(screen.itemId).otherThan(title),
      kind = item?.kind ?: Kind.ANIME,
      status = item?.status ?: Status.PLANNING,
      progress = item?.progress ?: 0,
      total = item?.total,
      trackers = item?.links.orEmpty().map { link -> link.row(syncs) },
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

/**
 * AC-31: every name a tracker confirmed that is not the app's own title, in the order a missing
 * title would fall back through ([Titles.display]), trimmed, blank-free and each one once.
 */
private fun Titles.otherThan(title: String): List<String> =
  listOfNotNull(original, romaji, english, localized)
    .map { it.trim() }
    .filter { it.isNotEmpty() && it != title }
    .distinct()

/**
 * AC-31: one tracker's row. The title is what that tracker calls the work, preferring the name in
 * the owner's language and falling back to the entry's plain title. Status and progress are what
 * the tracker confirmed, or the write still owed to it, so a row shows something from the first
 * action on. [syncs] holds AC-12's state for every link, so a missing entry answers
 * [LinkSync.Synced] only if the read model stopped listing it.
 */
private fun Link.row(syncs: Map<TrackerId, LinkSync>): ItemScreen.TrackerRow {
  val entry = confirmed
  return ItemScreen.TrackerRow(
    tracker = tracker,
    title = entry?.titles?.display(preferLocalized = true, fallback = entry.title),
    status = entry?.status ?: owed?.status,
    progress = entry?.progress ?: owed?.progress,
    state = syncs[tracker] ?: LinkSync.Synced,
  )
}
