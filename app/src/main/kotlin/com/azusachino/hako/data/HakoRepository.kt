package com.azusachino.hako.data

import androidx.room3.withWriteTransaction
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.sync.SyncDriver
import com.azusachino.hako.core.sync.SyncEngine
import com.azusachino.hako.sync.SyncScheduler
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * The one place the app reads and writes hako's state. Every step loads a [SyncState], runs one
 * [SyncEngine] or [SyncDriver] step and saves the result inside a single Room write transaction, so
 * a crash never leaves half an item, its links and their owed writes behind.
 *
 * Room 3's transaction API (`withWriteTransaction`) is documented at
 * <https://developer.android.com/jetpack/androidx/releases/room3> and
 * <https://developer.android.com/training/data-storage/room>.
 */
class HakoRepository(
  private val database: HakoDatabase,
  private val driver: SyncDriver,
  private val tokenStore: TokenStore,
  private val scheduler: SyncScheduler,
  /**
   * AC-22: a pull reads each tracker's collection to find the entries no link matches, so the
   * repository holds the same client map the driver does.
   */
  private val trackers: Map<TrackerId, Tracker> = emptyMap(),
  private val clock: () -> Instant = Instant::now,
) {
  private val dao = database.hakoDao()

  /** Rule 1's list source: every write lands in Room and the new list arrives as an emission. */
  fun items(): Flow<List<Item>> =
    combine(
      dao.observeItems(),
      dao.observeLinks(),
      dao.observeOwedWrites(),
    ) { items, links, owedWrites ->
      val owedByLink = owedWrites.associateBy { it.itemId to it.tracker }
      val linksByItem = links.groupBy { it.itemId }
      items.map { item ->
        Item(
          id = item.id,
          kind = item.kind,
          status = item.status,
          progress = item.progress,
          total = item.total,
          statusChangedAt = item.statusChangedAt,
          links =
            linksByItem[item.id].orEmpty().map { link ->
              link.toModel(owedByLink[item.id to link.tracker]?.toModel())
            },
        )
      }
    }

  /**
   * AC-9: the list the in-progress screen and an item's detail read, with the app-owned title and
   * rule 10's signed-out trackers in the same emission as the items themselves.
   */
  fun library(): Flow<Library> =
    combine(items(), dao.observeItems(), dao.observeSignInState()) { items, rows, signIn ->
      Library(
        items = items,
        titles = rows.mapNotNull { row -> row.title?.let { row.id to it } }.toMap(),
        signedOut = signIn.filter { it.signedOut }.map { it.tracker }.toSet(),
      )
    }

  suspend fun state(): SyncState = dao.readState()

  /** AC-22: the entries that still match no link, which is also the home badge's count. */
  fun inbox(): Flow<List<InboxEntry>> = dao.observeInbox().map { rows -> rows.map { it.toModel() } }

  /**
   * AC-22's first answer: the entry becomes a link on an existing item, confirmed from what the
   * pull read, and leaves the inbox. Nothing is owed, so no drain is queued (rule 9).
   */
  suspend fun linkInboxEntry(tracker: TrackerId, remoteId: String, itemId: String): Item? =
    database.withWriteTransaction {
      val stored = dao.openInbox().firstOrNull { it.tracker == tracker && it.remoteId == remoteId }
      if (stored == null) {
        null
      } else {
        val next = SyncEngine.addLink(dao.readState(), itemId, stored.toModel().link())
        dao.save(next)
        dao.forgetInbox(tracker, remoteId)
        next.item(itemId)
      }
    }

  /**
   * AC-22's second answer: the entry becomes its own item, with the state the pull read, linked to
   * the tracker it came from. The item goes through the same [SyncEngine.addLink] a manual link
   * does, and the title is the app's (AC-9), written beside the engine's state.
   */
  suspend fun newItemFromInbox(
    tracker: TrackerId,
    remoteId: String,
    title: String? = null,
    itemId: String = java.util.UUID.randomUUID().toString(),
  ): Item? = database.withWriteTransaction {
    val stored = dao.openInbox().firstOrNull { it.tracker == tracker && it.remoteId == remoteId }
    if (stored == null) {
      null
    } else {
      val entry = stored.toModel()
      val named = title?.takeIf { it.isNotBlank() } ?: entry.label
      val born =
        dao.readState().let { state ->
          state.copy(
            items =
              state.items +
                Item(
                  id = itemId,
                  kind = entry.kind,
                  status = entry.status,
                  progress = entry.progress ?: 0,
                  statusChangedAt = clock(),
                ),
          )
        }
      val next = SyncEngine.addLink(born, itemId, entry.link())
      dao.save(next)
      dao.setTitle(itemId, named)
      dao.forgetInbox(tracker, remoteId)
      next.item(itemId)
    }
  }

  /** AC-22's third answer: the row stays, marked, so a later pull leaves the entry alone. */
  suspend fun ignoreInboxEntry(tracker: TrackerId, remoteId: String) {
    database.withWriteTransaction { dao.markInboxIgnored(tracker, remoteId) }
  }

  /**
   * AC-22: every pulled collection entry no link matches lands in the inbox; an entry already there
   * — pending or ignored — is left exactly as it is, so ignoring survives the next pull. The reads
   * are best effort: a tracker that fails here costs its entries this pull, never the pull itself.
   */
  private suspend fun recordUnmatched(state: SyncState) {
    val linked = state.items.flatMap { item -> item.links.map { it.tracker to it.remoteId } }
    val known = linked.toSet()
    for ((tracker, token) in tokenStore.all()) {
      val client = trackers[tracker] ?: continue
      val already = dao.inboxIds(tracker).toSet()
      val rows = mutableListOf<InboxEntity>()
      for (kind in Kind.entries.filter { tracker in it.trackers }) {
        val entries =
          when (val read = client.collection(token, kind)) {
            is TrackerResult.Failed -> continue
            is TrackerResult.Ok -> read.value
          }
        rows +=
          entries
            .filter { (tracker to it.remoteId) !in known }
            .filter { it.remoteId !in already }
            .map { entry ->
              InboxEntity(
                tracker = tracker,
                remoteId = entry.remoteId,
                // AC-22: the tracker's own name for the entry, which is what makes a row readable.
                title = entry.title.orEmpty(),
                kind = kind,
                status = entry.status,
                progress = entry.progress,
                updatedAt = entry.updatedAt,
                ignored = false,
              )
            }
      }
      // One entry may answer for two kinds (AniList's anime and manga lists); it is one row.
      val fresh = rows.distinctBy { it.remoteId }
      if (fresh.isNotEmpty()) database.withWriteTransaction { dao.insertInbox(fresh) }
    }
  }

  /** One pure engine step (rules 1, 2, 5, 6 to 9 and 11), saved with its result. */
  suspend fun update(step: (SyncState) -> SyncState): SyncState = database.withWriteTransaction {
    val next = step(dao.readState())
    dao.save(next)
    next
  }

  /** Rules 1 and 2: log lands at once, and the drain it owes is queued behind any running one. */
  suspend fun log(
    itemId: String,
    progress: Int? = null,
    status: Status? = null,
    exact: Boolean = false,
  ): SyncState {
    val next = update { state -> SyncEngine.log(state, itemId, clock(), progress, status, exact) }
    scheduler.enqueueDrain()
    return next
  }

  suspend fun increment(itemId: String): SyncState {
    val next = update { state -> SyncEngine.increment(state, itemId, clock()) }
    scheduler.enqueueDrain()
    return next
  }

  /**
   * AC-5 to AC-8: one new item and the links the owner confirmed, saved through the same
   * [SyncEngine] step a log goes through. [SyncEngine.addLink] is what refuses a tracker the kind
   * does not reach and what keeps at most one link per tracker. Nothing is owed yet: the links are
   * born confirmed from the entries [ItemSetup] read, so rule 9 has no echo to write. [title] is
   * AC-9's display title, which the engine never reads.
   */
  suspend fun addItem(
    itemId: String,
    title: String,
    kind: Kind,
    status: Status,
    total: Int?,
    links: List<Link>,
    now: Instant = clock(),
  ): Item = database.withWriteTransaction {
    var next =
      dao.readState().let { state ->
        state.copy(
          items =
            state.items +
              Item(
                id = itemId,
                kind = kind,
                status = status,
                progress = 0,
                total = total,
                statusChangedAt = now,
              ),
        )
      }
    for (link in links) next = SyncEngine.addLink(next, itemId, link)
    dao.save(next)
    // AC-22: an entry this item now links is no longer unmatched, whoever linked it.
    dao.forgetLinked(links)
    // AC-9: the title is app data beside the engine's state, so it is written after the save.
    dao.setTitle(itemId, title)
    checkNotNull(next.item(itemId)) { "the item $itemId did not survive its own insert" }
  }

  /**
   * AC-19: one item exactly as its tracker already had it — progress included, links born confirmed
   * from the pulled entries, so rule 9 owes the tracker nothing. The add journey's [addItem] starts
   * at zero because there the owner is creating the title; an import is not.
   */
  suspend fun importItem(
    itemId: String,
    title: String,
    kind: Kind,
    status: Status,
    progress: Int,
    total: Int?,
    links: List<Link>,
    now: Instant = clock(),
  ): Item = database.withWriteTransaction {
    var next =
      dao.readState().let { state ->
        state.copy(
          items =
            state.items +
              Item(
                id = itemId,
                kind = kind,
                status = status,
                progress = progress.coerceAtLeast(0),
                total = total,
                statusChangedAt = now,
              ),
        )
      }
    for (link in links) next = SyncEngine.addLink(next, itemId, link)
    dao.save(next)
    dao.forgetLinked(links)
    dao.setTitle(itemId, title)
    checkNotNull(next.item(itemId)) { "the imported item $itemId did not survive its own insert" }
  }

  /** AC-8: one link added or replaced on an existing item, through [SyncEngine.addLink]. */
  suspend fun addLink(itemId: String, link: Link): Item? = database.withWriteTransaction {
    val next = SyncEngine.addLink(dao.readState(), itemId, link)
    dao.save(next)
    dao.forgetLinked(listOf(link))
    next.item(itemId)
  }

  /** Rule 11: removing a link touches no tracker, so no drain is queued. */
  suspend fun removeLink(itemId: String, tracker: TrackerId): Item? =
    database.withWriteTransaction {
      val next = SyncEngine.removeLink(dao.readState(), itemId, tracker)
      dao.save(next)
      next.item(itemId)
    }

  /**
   * AC-8: an anime link's episode offset. Only the local link changes; the next log action or pull
   * recomputes what each tracker is owed from it, so this queues no write of its own.
   */
  suspend fun setOffset(itemId: String, tracker: TrackerId, offset: Int): Item? =
    database.withWriteTransaction {
      val state = dao.readState()
      val item = state.item(itemId) ?: return@withWriteTransaction null
      val next =
        state.withItem(
          item.copy(
            links =
              item.links.map {
                if (it.tracker == tracker) it.copy(offset = offset.coerceAtLeast(0)) else it
              },
          ),
        )
      dao.save(next)
      next.item(itemId)
    }

  /** Rules 3, 4 and 10: drain every owed write that is due, with the stored tokens. */
  suspend fun drain(now: Instant = clock()): SyncState = database.withWriteTransaction {
    val stored = dao.readState()
    // AC-26: a drained write stores the entry it re-read whole, so what that read did not carry is
    // put back before the result is saved, exactly as a pull puts it back.
    val next = driver.drain(stored, tokenStore.all(), now).keepingDisplayDataOf(stored)
    dao.save(next)
    next
  }

  /**
   * AC-14 and rules 6 to 9: pull, merge, then drain whatever the merge owes. AC-22's inbox is
   * recorded after that transaction, because finding the unmatched entries takes network reads.
   */
  suspend fun pull(now: Instant = clock()): SyncState {
    val merged = database.withWriteTransaction {
      val stored = dao.readState()
      // AC-26: the merge replaces each link's confirmed entry with what the pull read, so what the
      // read did not carry is put back before anything is saved or the drain sees it.
      val pulled = driver.pull(stored, tokenStore.all()).keepingDisplayDataOf(stored)
      // AC-26: the drain re-reads each owed link and stores that fresh entry in place of the
      // merged one, so the same step runs again on what the drain produced, from the state it saw.
      val drained = driver.drain(pulled, tokenStore.all(), now).keepingDisplayDataOf(pulled)
      dao.save(drained)
      drained
    }
    recordUnmatched(merged)
    return merged
  }

  /**
   * AC-4: a successful sign-in clears rule 10's signed-out flag and, when that flag was set, queues
   * the drain the tracker's owed writes were waiting for.
   */
  suspend fun signIn(tracker: TrackerId): SyncState {
    var wasSignedOut = false
    val next = database.withWriteTransaction {
      val current = dao.readState()
      wasSignedOut = tracker in current.signedOut
      val merged = current.copy(signedOut = current.signedOut - tracker)
      dao.save(merged)
      merged
    }
    if (wasSignedOut) scheduler.enqueueDrain()
    return next
  }

  /** AC-4: signing out deletes the token as well as the signed-out flag rule 10 had set. */
  suspend fun signOut(tracker: TrackerId): SyncState {
    tokenStore.delete(tracker)
    return update { it.copy(signedOut = it.signedOut - tracker) }
  }

  /** Rule 10: a write still owed after a drain schedules the next attempt at its due time. */
  fun rescheduleOwed(state: SyncState) {
    val delay = SyncScheduler.nextRetryDelay(state, clock()) ?: return
    scheduler.enqueueDrain(delay)
  }

  /** The next owed write's delay, or `null` when nothing is owed. */
  fun owedRetryDelay(state: SyncState): kotlin.time.Duration? =
    SyncScheduler.nextRetryDelay(state, clock())

  private suspend fun HakoDao.readState(): SyncState =
    rowsToSyncState(items(), links(), owedWrites(), signInState())

  /**
   * AC-22: a row is only there while its entry matches no link. Every path that creates a link —
   * the inbox's own two answers, an add-and-link confirm, a re-search — ends here, so the row goes
   * whichever way the entry got linked.
   */
  private suspend fun HakoDao.forgetLinked(links: Collection<Link>) {
    for (link in links) forgetInbox(link.tracker, link.remoteId)
  }

  /**
   * Round-trips a whole [SyncState]; the round-trip test uses this, the app goes through [update].
   */
  suspend fun save(state: SyncState): SyncState = database.withWriteTransaction {
    dao.save(state)
    dao.readState()
  }
}

/**
 * AC-26: the state a pull or a drain produces, with the display data its reading did not carry put
 * back from [stored]. The engine merges status, progress and time only, and a drain's write stores
 * the entry it re-read whole, so a reading that arrived without a cover or without one of the names
 * would otherwise blank what is already on screen; a reading that did carry one always wins.
 */
private fun SyncState.keepingDisplayDataOf(stored: SyncState): SyncState =
  copy(
    items =
      items.map { item ->
        val before = stored.item(item.id)
        item.copy(
          links =
            item.links.map { link ->
              val confirmed = link.confirmed ?: return@map link
              link.copy(
                confirmed = confirmed.keepingDisplayDataOf(before?.link(link.tracker)?.confirmed),
              )
            },
        )
      },
  )

/** One confirmed entry, as the pull read it plus whatever only [stored] still had. */
private fun RemoteEntry.keepingDisplayDataOf(stored: RemoteEntry?): RemoteEntry =
  stored?.let { stored ->
    copy(
      coverUrl = coverUrl ?: stored.coverUrl,
      titles = titles.keepingDisplayDataOf(stored.titles),
    )
  } ?: this

/** AC-26's names, field by field: a field the pull sent answers, otherwise the stored one stays. */
private fun Titles.keepingDisplayDataOf(stored: Titles): Titles =
  Titles(
    original = original ?: stored.original,
    localized = localized ?: stored.localized,
    romaji = romaji ?: stored.romaji,
    english = english ?: stored.english,
  )
