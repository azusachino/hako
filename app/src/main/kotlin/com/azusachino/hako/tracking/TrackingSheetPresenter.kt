package com.azusachino.hako.tracking

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.add.ItemSetup
import com.azusachino.hako.add.SearchOutcome
import com.azusachino.hako.add.bestMatch
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.CandidateFacts
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.sync.SyncEngine
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.Library
import com.azusachino.hako.data.LinkSync
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.plugin.TrackerPluginRegistry
import dev.zacsweers.metro.Inject
import java.time.Instant
import kotlinx.coroutines.launch

/**
 * AC-64's sheet state: every *enabled* plugin supporting the item's kind — the registry answers,
 * never a hard list (AC-72) — each with what its link holds and AC-64's answers. Every write goes
 * through the repository and `:core`'s own engine entries: `Retry` is [SyncEngine.retry] plus the
 * repository's drain (AC-37), bind and re-match are [SyncEngine.bindLink] — rule 2's best-effort
 * remote read first, so a read entry merges through rules 6–8 and an unreadable one owes the
 * initial write — then the drain; `Unlink` is the repository's `removeLink` (rule 11), and the
 * anime offset is [SyncEngine.changeOffset], which recomputes that link's owed write (rule 2). The
 * Detail page hosts this presenter while its `Tracking` button is tapped.
 */
@Inject
class TrackingSheetPresenter(
  private val repository: HakoRepository,
  private val registry: TrackerPluginRegistry,
  /** The searches and the one `queryFor` answer the bind flow is asked by. */
  private val setup: ItemSetup,
  private val trackers: Map<TrackerId, Tracker>,
  private val tokens: TokenStore,
  /** The clock the engine's bind and offset steps stamp (the repository's terms). */
  private val clock: () -> Instant = Instant::now,
) {
  @Composable
  fun present(itemId: String): TrackingSheet.State {
    val library by repository.library().collectAsState(Library())
    val enabled by registry.enabled.collectAsState(initial = emptyList())
    var picking by remember { mutableStateOf<AddScreen.Counterpart?>(null) }
    val scope = rememberCoroutineScope()
    val item = library.item(itemId)

    fun sink(event: TrackingSheet.Event) {
      when (event) {
        TrackingSheet.Event.Retry ->
          scope.launch {
            // AC-37: the engine clears rule 10's backoff; the drain then runs the write now, and
            // a write it leaves owed waits on rule 10's next attempt (AC-17).
            repository.update { SyncEngine.retry(it, itemId) }
            repository.rescheduleOwed(repository.drain())
          }
        is TrackingSheet.Event.Bind ->
          scope.launch {
            picking = null
            bind(itemId, event.tracker, event.remoteId)
          }
        is TrackingSheet.Event.Unlink ->
          scope.launch {
            picking = null
            repository.removeLink(itemId, event.tracker)
          }
        is TrackingSheet.Event.SetOffset ->
          scope.launch {
            // Rule 2: the offset recomputes that link's owed write; the drain sends it, and a
            // write it leaves owed waits on rule 10's next attempt (AC-17).
            repository.update {
              SyncEngine.changeOffset(it, itemId, event.tracker, event.offset, clock())
            }
            repository.rescheduleOwed(repository.drain())
          }
        is TrackingSheet.Event.OpenSearch ->
          if (picking?.plugin != event.tracker) {
            picking =
              AddScreen.Counterpart(
                plugin = event.tracker,
                query = item?.queryFor(event.tracker, library, setup).orEmpty(),
                candidates = emptyList(),
                selected = null,
                searching = false,
                message = null,
              )
          }
        is TrackingSheet.Event.ChangeQuery -> {
          val current = picking
          if (current != null && current.plugin == event.tracker) {
            picking = current.copy(query = event.query)
          }
        }
        is TrackingSheet.Event.Search ->
          scope.launch {
            val current = picking ?: return@launch
            picking = current.copy(searching = true, message = null)
            picking = current.searched(event.query, item, library.title(itemId))
          }
        TrackingSheet.Event.CloseSearch -> picking = null
      }
    }

    return TrackingSheet.State(
      itemId = itemId,
      kind = item?.kind ?: Kind.ANIME,
      rows =
        if (item == null) {
          emptyList()
        } else {
          val syncs = library.trackers(item).associate { it.tracker to it.state }
          enabled
            .filter { it.supports(item.kind) }
            .map { plugin -> plugin.row(item, syncs[plugin.id] ?: LinkSync.Synced) }
        },
      picking = picking,
      eventSink = ::sink,
    )
  }

  /**
   * AC-64's bind (and re-match — [SyncEngine.bindLink] replaces the link per tracker): rule 2's
   * best-effort remote read first (`null` when offline, unsigned-in, or failed), then the engine's
   * bind in one repository transaction — a read entry merges through rules 6–8, an unreadable one
   * owes the initial write — and the drain it owes, immediately, rescheduling rule 10's next
   * attempt when that drain leaves a write owed (AC-17).
   */
  private suspend fun bind(itemId: String, tracker: TrackerId, remoteId: String) {
    val remote = readRemote(tracker, remoteId)
    repository.update {
      SyncEngine.bindLink(it, itemId, Link(tracker, remoteId), remote, clock())
    }
    repository.rescheduleOwed(repository.drain())
  }

  /** The entry as the tracker holds it now, best-effort (rule 2): `null` unread or offline. */
  private suspend fun readRemote(tracker: TrackerId, remoteId: String): RemoteEntry? {
    val client = trackers[tracker] ?: return null
    val token = tokens.token(tracker) ?: return null
    return when (val read = client.read(token, remoteId)) {
      is TrackerResult.Failed -> null
      is TrackerResult.Ok -> read.value
    }
  }

  /** One enabled plugin as a row: the link's own numbers, or the unbound offer. */
  private fun com.azusachino.hako.core.model.TrackerPlugin.row(
    item: Item,
    sync: LinkSync,
  ): TrackingSheet.Row {
    val link = item.link(id)
    val confirmed = link?.confirmed
    val owed = link?.owed
    return TrackingSheet.Row(
      tracker = id,
      displayName = displayName,
      bound = link != null,
      remoteId = link?.remoteId,
      remoteTitle = confirmed?.titles?.display(preferLocalized = true, fallback = confirmed.title),
      status = confirmed?.status ?: owed?.status,
      progress = confirmed?.progress ?: owed?.progress,
      total = confirmed?.total,
      offset = link?.offset.takeIf { item.kind == Kind.ANIME },
      sync = sync,
    )
  }

  /**
   * US-3's inline search: [ItemSetup.search] — the add flow's own seam — runs the query, and
   * `bestMatch` pre-selects the one candidate that shares the item's name (or ISBN) and leads the
   * list. A failed search is this row's message alone.
   */
  private suspend fun AddScreen.Counterpart.searched(
    query: String,
    item: Item?,
    displayTitle: String,
  ): AddScreen.Counterpart {
    val kind = item?.kind ?: return copy(searching = false, message = "The item is gone.")
    return when (val answer = setup.search(kind, plugin, query)) {
      is SearchOutcome.Failed -> copy(searching = false, message = answer.message)
      is SearchOutcome.Found -> {
        val pick = item?.let {
          Candidate(
            remoteId = it.link(plugin)?.remoteId ?: "",
            // The pick is the item as the counterpart side should know it: the app's title (or
            // the item's own display name, which a renamed row would carry).
            title = it.titles.display(preferLocalized = true) ?: displayTitle,
            alternateTitle = it.titles.original,
            isbn = it.isbn,
          )
        }
        val match = pick?.let { bestMatch(it, answer.candidates, kind, pick.isbn) }
        val ordered =
          if (match == null) {
            answer.candidates
          } else {
            listOf(match) + answer.candidates.filter { it.remoteId != match.remoteId }
          }
        copy(
          query = query,
          candidates = ordered.map { candidate -> candidate.row(plugin) },
          selected = match?.remoteId,
          searching = false,
          message = null,
        )
      }
    }
  }

  /** One candidate as the picking dialog's row — `AddScreen.Row`, so the shapes stay shared. */
  private fun Candidate.row(plugin: TrackerId): AddScreen.Row =
    AddScreen.Row(
      tracker = plugin,
      remoteId = remoteId,
      title = titles.display(preferLocalized = true) ?: title,
      alternateTitle = alternateTitle,
      total = total,
      coverUrl = coverUrl,
      titles = listOfNotNull(titles.original, titles.romaji, titles.english, titles.localized),
    )
}

/**
 * US-3's prefilled query, through [ItemSetup.queryFor] — the one place the answer is made: the
 * item's ISBN when it learned one, else a Bangumi plugin is asked by the original-language name
 * (the name the counterpart side holds) and every other plugin by the app's title.
 */
private fun Item.queryFor(tracker: TrackerId, library: Library, setup: ItemSetup): String =
  setup.queryFor(
    tracker,
    Candidate(
      remoteId = link(tracker)?.remoteId ?: "",
      title = library.title(id),
      alternateTitle = titles.original,
      isbn = isbn,
    ),
    CandidateFacts(isbn = isbn),
  )
