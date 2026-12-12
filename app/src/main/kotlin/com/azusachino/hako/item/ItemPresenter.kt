package com.azusachino.hako.item

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.add.AddScreen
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
import com.slack.circuit.runtime.screen.Screen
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
 *
 * AC-32's related works are read once per screen, from [RelatedWorks], as soon as the item is
 * known: the read is off the page's own path, so the header and the tracker rows draw while the
 * section still shows its placeholders. A tap on a card opens the item the library already links or
 * the add flow prefilled with that work, which is AC-34's way in.
 */
@AssistedInject
class ItemPresenter(
  @Assisted private val navigator: Navigator,
  @Assisted private val screen: ItemScreen,
  private val repository: HakoRepository,
  private val relatedWorks: RelatedWorks,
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
    // AC-32: what the section's one read left, kept with the item it was read for, so the page can
    // tell *still reading this item* from *read, and this is the answer*.
    var relatedRead by remember { mutableStateOf<RelatedRead?>(null) }
    var relatedAttempt by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val item = library.item(screen.itemId)
    val title = library.title(screen.itemId)
    // AC-12's per-link states keep their own order; a row joins on its tracker, never on position.
    val syncs =
      item?.let { library.trackers(it) }.orEmpty().associate { row -> row.tracker to row.state }

    // AC-32: one read per screen, and once more each time Retry asks. The item's first emission is
    // what makes the links known, so the read waits for it instead of racing the library.
    LaunchedEffect(item?.id, relatedAttempt) {
      val linked = item ?: return@LaunchedEffect
      relatedRead = RelatedRead(linked.id, ItemScreen.Related(loading = true))
      relatedRead = RelatedRead(linked.id, relatedWorks.of(linked))
    }

    // AC-32: an item is still reading until its own read lands; an item that is gone has no
    // relations to read, so it draws no section at all.
    val section =
      if (item == null) ItemScreen.Related()
      else
        relatedRead?.takeIf { read -> read.itemId == item.id }?.state
          ?: ItemScreen.Related(loading = true)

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
      // AC-32: *in library* is the library's answer at the moment the page draws, so a card the
      // owner just added stops offering the add flow without the section being read again.
      related =
        section.copy(
          cards = section.cards.map { card -> card.copy(inLibrary = card.linkedBy(library)) },
        ),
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
          is ItemScreen.Event.OpenRelated ->
            section.cards
              .firstOrNull { card ->
                card.tracker == event.tracker && card.remoteId == event.remoteId
              }
              ?.let { card -> navigator.goTo(card.target(library)) }
          ItemScreen.Event.RetryRelated -> relatedAttempt++
          ItemScreen.Event.Back -> navigator.pop()
        }
      },
    )
  }
}

/**
 * AC-32: the related-works section as one read left it, kept with the item it was read for so a
 * page never shows one item's relations under another item's header.
 */
private data class RelatedRead(val itemId: String, val state: ItemScreen.Related)

/**
 * AC-32: whether the library already links this related work; the item that links it, if any. A
 * link is the pair (tracker, remote id), never the card's position.
 */
private fun ItemScreen.RelatedCard.linkedBy(library: Library): Boolean =
  library.items.any { item -> item.links.any { it.tracker == tracker && it.remoteId == remoteId } }

/**
 * AC-32: where a tapped card goes — the item the library already links it to (AC-34's first case),
 * otherwise the add flow prefilled with it, which is AC-34's second case and one tap from adding.
 */
private fun ItemScreen.RelatedCard.target(library: Library): Screen {
  val owning =
    library.items.firstOrNull { item ->
      item.links.any { it.tracker == tracker && it.remoteId == remoteId }
    }
  return owning?.let { ItemScreen(it.id) }
    ?: AddScreen(
      prefill =
        AddScreen.Prefill(tracker = tracker, remoteId = remoteId, kind = kind, title = title),
    )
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
