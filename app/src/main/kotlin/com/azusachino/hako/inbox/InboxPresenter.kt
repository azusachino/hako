package com.azusachino.hako.inbox

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.add.label
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.InboxEntry
import com.azusachino.hako.data.Library
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * AC-22: the inbox the repository persists, with each row's three answers. A row's link targets are
 * the owner's items of the entry's own kind, so an AniList anime is never offered a book.
 */
@AssistedInject
class InboxPresenter(
  @Assisted private val navigator: Navigator,
  private val repository: HakoRepository,
) : Presenter<InboxScreen.State> {
  @CircuitInject(InboxScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): InboxPresenter
  }

  @Composable
  override fun present(): InboxScreen.State {
    val read by
      combine(repository.inbox(), repository.library()) { inbox, library -> inbox to library }
        .collectAsState(emptyList<InboxEntry>() to Library())
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val (inbox, library) = read

    return InboxScreen.State(
      entries = inbox.map { it.row(library) },
      message = message,
      eventSink = { event ->
        when (event) {
          is InboxScreen.Event.Link ->
            scope.launch {
              val linked = repository.linkInboxEntry(event.tracker, event.remoteId, event.itemId)
              message =
                if (linked == null) "That entry is no longer in the inbox."
                else "Linked ${library.title(event.itemId)}."
            }
          is InboxScreen.Event.MakeItem ->
            scope.launch {
              val created = repository.newItemFromInbox(event.tracker, event.remoteId)
              message =
                if (created == null) "That entry is no longer in the inbox."
                else "Added a title from ${event.tracker.label()}."
            }
          is InboxScreen.Event.Ignore ->
            scope.launch {
              repository.ignoreInboxEntry(event.tracker, event.remoteId)
              message = "Ignored; the next pull leaves it alone."
            }
          InboxScreen.Event.Back -> navigator.pop()
        }
      },
    )
  }

  private fun InboxEntry.row(library: Library): InboxScreen.Row =
    InboxScreen.Row(
      tracker = tracker,
      remoteId = remoteId,
      label = label,
      detail =
        buildString {
          append(kind.name.lowercase())
          append(" · ")
          append(status.name.lowercase())
          append(" · ")
          append(if (progress == null) "no progress" else "$progress")
        },
      targets =
        library.items
          .filter { item -> kind == item.kind && kind.allows(tracker) }
          .map { InboxScreen.Target(it.id, library.title(it.id)) },
    )
}
