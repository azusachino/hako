package com.azusachino.hako.item

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.core.activity.ActivityEvent
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.sync.SyncEngine
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.Library
import com.azusachino.hako.data.LinkSync
import com.azusachino.hako.tracking.TrackingSheetPresenter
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
 * AC-63's presenter: every local action is one [HakoRepository] call (the engine replaces the
 * item's owed write for every link and the drain is queued behind it, rules 1 and 2), the header
 * and the tracker rows read off the same [Library] emission (AC-31), AC-32's related works are read
 * once per screen from [RelatedWorks], the item's own activity slice streams from
 * [HakoRepository.itemActivity] (rule 13, newest first), and AC-64's [TrackingSheetPresenter] rides
 * on the same state behind the `Tracking` button. *Remove* is rule 11: the engine's
 * [SyncEngine.removeItem] through the repository, and no tracker hears about it.
 *
 * docs/spec.md's subject display data: one read of the item's Bangumi subject, or else of its
 * Hardcover book (through [SubjectSource], asked once per screen and kept in [SubjectSessionCache]
 * for the session) feeds the description section and the header's info rows; a failed read, a
 * 0-Bangumi item or a still-loading one leaves [ItemScreen.State.subject] `null`, and the sections
 * render nothing until their first data.
 */
@AssistedInject
class ItemPresenter(
  @Assisted private val navigator: Navigator,
  @Assisted private val screen: ItemScreen,
  private val repository: HakoRepository,
  private val relatedWorks: RelatedWorks,
  private val trackingSheet: TrackingSheetPresenter,
  private val subjectSource: SubjectSource,
  private val subjectCache: SubjectSessionCache,
) : Presenter<ItemScreen.State> {
  @CircuitInject(ItemScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator, @Assisted screen: ItemScreen): ItemPresenter
  }

  @Composable
  override fun present(): ItemScreen.State {
    // The library's first emission gates the page: before it the item is unknown — not
    // "(untitled)", not gone — so the header draws its empty frame instead of a placeholder title
    // and cover (the owner's phone review of 2026-12-20, round 3). Room always emits the current
    // table first, so the first non-null value here is that first real load.
    val library by produceState<Library?>(null) { repository.library().collect { value = it } }
    // AC-63: the item's own rows, newest first — the DAO's query orders them.
    val activity by repository.itemActivity(screen.itemId).collectAsState(emptyList())
    val merged by remember { repository.isMerged(screen.itemId) }.collectAsState(false)
    var correction by remember { mutableStateOf<ItemScreen.Correction?>(null) }
    // AC-32: what the section's one read left, kept with the item it was read for, so the page can
    // tell *still reading this item* from *read, and this is the answer*.
    var relatedRead by remember { mutableStateOf<RelatedRead?>(null) }
    var relatedAttempt by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val settled = library ?: Library()
    val item = settled.item(screen.itemId)
    val title = settled.title(screen.itemId)
    // AC-31's per-link states keep their own order; a row joins on its tracker, never on position.
    val syncs =
      item?.let { settled.trackers(it) }.orEmpty().associate { row -> row.tracker to row.state }
    // The header's names: the links' confirmed names merged field by field with the item's own
    // stored ones — the names the add flow recorded (AC-58) — so a link that never confirmed a
    // name (or confirmed fewer) does not drop what the work's own page showed (the owner's
    // round-2 review: 愚者之夜 missing on the item page).
    val confirmedNames = settled.titles(screen.itemId)
    val ownNames = item?.titles ?: Titles()
    val names =
      Titles(
        original = confirmedNames.original ?: ownNames.original,
        localized = confirmedNames.localized ?: ownNames.localized,
        romaji = confirmedNames.romaji ?: ownNames.romaji,
        english = confirmedNames.english ?: ownNames.english,
      )

    // AC-32: one read per screen, and once more each time Retry asks. The item's first emission is
    // what makes the links known, so the read waits for it instead of racing the library.
    LaunchedEffect(item?.id, relatedAttempt) {
      val linked = item ?: return@LaunchedEffect
      relatedRead = RelatedRead(linked.id, ItemScreen.Related(loading = true))
      relatedRead = RelatedRead(linked.id, relatedWorks.of(linked))
    }

    // docs/spec.md's subject display data: one read per screen for one link's subject — Bangumi's,
    // or without one Hardcover's — the session's answer drawn first when it has one. A failed read
    // keeps `null` — no description section, no flash — and the next visit asks again.
    val bangumiId = item?.links?.firstOrNull { it.tracker == TrackerId.BANGUMI }?.remoteId
    val subjectLink =
      item?.links?.firstOrNull { it.tracker == TrackerId.BANGUMI }
        ?: item?.links?.firstOrNull { it.tracker == TrackerId.HARDCOVER }
    val subjectKey = subjectLink?.let { it.tracker to it.remoteId }
    var subjectRead by remember(subjectKey) { mutableStateOf<ItemScreen.Subject?>(null) }
    LaunchedEffect(subjectKey) {
      val (tracker, remoteId) = subjectKey ?: return@LaunchedEffect
      val cached = subjectCache.subject(tracker, remoteId)
      if (cached != null) {
        subjectRead = cached
        return@LaunchedEffect
      }
      when (val read = subjectSource.subject(tracker, remoteId)) {
        is TrackerResult.Failed -> Unit
        is TrackerResult.Ok -> {
          val drawn = read.value.drawn(tracker)
          subjectCache.put(tracker, remoteId, drawn)
          subjectRead = drawn
        }
      }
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
      loaded = library != null,
      title = title,
      coverUrl = settled.cover(screen.itemId),
      otherTitles = names.otherThan(title),
      kind = item?.kind ?: Kind.ANIME,
      status = item?.status ?: Status.PLANNING,
      progress = item?.progress ?: 0,
      total = item?.total,
      trackers = item?.links.orEmpty().map { link -> link.row(syncs) },
      trackingSummary = item.summary(syncs),
      // AC-64: the sheet's state rides on this page's, exactly as Home's triage sheet does.
      tracking = trackingSheet.present(screen.itemId),
      activity = activity.map { it.row() },
      subject = subjectRead,
      bangumiId = bangumiId,
      // AC-32: *in library* is the library's answer at the moment the page draws, so a card the
      // owner just added stops offering the add flow without the section being read again.
      related =
        section.copy(
          cards = section.cards.map { card -> card.copy(inLibrary = card.linkedBy(settled)) },
        ),
      correcting = correction,
      merged = merged,
      eventSink = { event ->
        when (event) {
          ItemScreen.Event.Increment -> scope.launch { repository.increment(screen.itemId) }
          is ItemScreen.Event.SetProgress ->
            scope.launch {
              val current = item?.progress ?: 0
              if (event.value < current) {
                // Only rule 4's exact write may go down; the episode row is that action.
                repository.log(screen.itemId, progress = event.value, exact = true)
              } else {
                // Home's keypad move: progress lands at the tapped episode and every link is
                // owed the difference (rules 1 and 2).
                repository.log(screen.itemId, progress = event.value)
              }
            }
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
          ItemScreen.Event.Split -> scope.launch { repository.split(screen.itemId) }
          ItemScreen.Event.Remove ->
            scope.launch {
              // Rule 11: nothing reaches a tracker; the page pops once the item is gone.
              repository.update { SyncEngine.removeItem(it, screen.itemId) }
              navigator.pop()
            }
          is ItemScreen.Event.OpenRelated ->
            section.cards
              .firstOrNull { card ->
                card.tracker == event.tracker && card.remoteId == event.remoteId
              }
              ?.let { card -> navigator.goTo(card.target(settled)) }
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
 * The card's display data rides along (AC-58): the cover the card drew and its title — the native
 * name first, the owner's title preference — so an item added from here owns what the owner saw
 * even at 0 links.
 */
private fun ItemScreen.RelatedCard.target(library: Library): Screen {
  val owning =
    library.items.firstOrNull { item ->
      item.links.any { it.tracker == tracker && it.remoteId == remoteId }
    }
  return owning?.let { ItemScreen(it.id) }
    ?: AddScreen(
      prefill =
        AddScreen.Prefill(
          tracker = tracker,
          remoteId = remoteId,
          kind = kind,
          title = title,
          coverUrl = coverUrl,
          names = AddScreen.Prefill.Names(original = title),
        ),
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
 * AC-31: one tracker's row. The title is what that tracker calls the work, the native name first
 * (the owner's title preference) and falling back to the entry's plain title. Status and progress
 * are what the tracker confirmed, or the write still owed to it, so a row shows something from the
 * first action on. [syncs] holds AC-12's state for every link, so a missing entry answers
 * [LinkSync.Synced] only if the read model stopped listing it.
 */
private fun Link.row(syncs: Map<TrackerId, LinkSync>): ItemScreen.TrackerRow {
  val entry = confirmed
  return ItemScreen.TrackerRow(
    tracker = tracker,
    title = entry?.titles?.display(fallback = entry.title),
    status = entry?.status ?: owed?.status,
    progress = entry?.progress ?: owed?.progress,
    state = syncs[tracker] ?: LinkSync.Synced,
  )
}

/**
 * AC-63's `Tracking` summary: `N trackers · Synced/Pending/Failed` — a failure or a signed-out
 * tracker reads as failed (rule 10 shows both as a failure on the item), a write still owed as
 * pending — and `Local only` for the 0-link item, which has nothing to sync.
 */
private fun Item?.summary(syncs: Map<TrackerId, LinkSync>): String {
  this ?: return "Local only"
  if (links.isEmpty()) return "Local only"
  val overall =
    when {
      syncs.values.any { it is LinkSync.Failed || it == LinkSync.SignedOut } -> "Failed"
      syncs.values.any { it == LinkSync.Pending } -> "Pending"
      else -> "Synced"
    }
  return "${links.size} trackers · $overall"
}

/**
 * AC-63: one of the item's own activity rows — the action's summary, and the badge its source
 * earns: local logging and a correction happened on the device, a pull came from the trackers.
 */
private fun ActivityEvent.row(): ItemScreen.ActivityRow =
  ItemScreen.ActivityRow(
    summary = summary(),
    badge =
      when (source) {
        ActivitySource.LOCAL,
        ActivitySource.CORRECTION -> "Local"
        ActivitySource.REMOTE_PULL -> "Pulled"
      },
    source = source,
    timestamp = timestamp,
  )

/** The move when the units moved, the status when only it did, the position otherwise. */
private fun ActivityEvent.summary(): String =
  when {
    delta > 0 -> "+$delta → $newProgress"
    delta != 0 -> "$delta → $newProgress"
    previousStatus != newStatus -> newStatus.label()
    else -> "$newProgress"
  }

private fun Status.label(): String =
  when (this) {
    Status.PLANNING -> "Planning"
    Status.CURRENT -> "Current"
    Status.COMPLETED -> "Completed"
    Status.PAUSED -> "Paused"
    Status.DROPPED -> "Dropped"
  }
