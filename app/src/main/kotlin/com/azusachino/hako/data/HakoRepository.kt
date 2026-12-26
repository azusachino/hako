package com.azusachino.hako.data

import androidx.room3.withWriteTransaction
import com.azusachino.hako.add.label
import com.azusachino.hako.core.activity.Action
import com.azusachino.hako.core.activity.ActivityEvent
import com.azusachino.hako.core.activity.ActivityLog
import com.azusachino.hako.core.backup.BackupCodec
import com.azusachino.hako.core.backup.BackupMerge
import com.azusachino.hako.core.mapping.ProgressMapping
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.sync.AutoMerge
import com.azusachino.hako.core.sync.AutoMergeDecision
import com.azusachino.hako.core.sync.Duplicate
import com.azusachino.hako.core.sync.ItemMerge
import com.azusachino.hako.core.sync.RemoteKey
import com.azusachino.hako.core.sync.RemotePair
import com.azusachino.hako.core.sync.SyncDriver
import com.azusachino.hako.core.sync.SyncEngine
import com.azusachino.hako.core.sync.repeats
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.azusachino.hako.sync.SyncScheduler
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Rule 14's collection order (AC-68, the owner's decision of 2026-12-20): Bangumi first, then
 * AniList, then Hardcover, so a work one tracker's entry creates is on the shelf — a candidate —
 * before the other trackers' entries for it are planned, and those link onto it (guards 1–6,
 * matching every title language both ways) instead of creating a duplicate. Within one pull, an
 * item created earlier is a candidate for the later trackers' entries.
 */
private val rule14CollectionOrder =
  listOf(TrackerId.BANGUMI, TrackerId.ANILIST, TrackerId.HARDCOVER)

/**
 * The one place the app reads and writes hako's state. Every step loads a [SyncState], runs one
 * [SyncEngine] or [SyncDriver] step and saves the result inside a single Room write transaction, so
 * a crash never leaves half an item, its links and their owed writes behind.
 *
 * Room 3's transaction API (`withWriteTransaction`) is documented at
 * <https://developer.android.com/jetpack/androidx/releases/room3> and
 * <https://developer.android.com/training/data-storage/room>.
 */
/** One planned, unapplied Rule 14 decision, with the tracker and batch kind it came from. */
private data class PlannedDecision(
  val tracker: TrackerId,
  val kind: Kind,
  val decision: AutoMergeDecision,
)

class HakoRepository(
  private val database: HakoDatabase,
  private val driver: SyncDriver,
  private val tokenStore: TokenStore,
  private val scheduler: SyncScheduler,
  /**
   * AC-72: the enabled plugins, read at each pull and drain — a disabled plugin's links and owed
   * writes are skipped by holding its token back from the driver, so nothing is asked of it while
   * its stored rows stay exactly as they were.
   */
  private val plugins: TrackerPluginRegistry,
  /**
   * AC-22: a pull reads each tracker's collection to find the entries no link matches, so the
   * repository holds the same client map the driver does.
   */
  private val trackers: Map<TrackerId, Tracker> = emptyMap(),
  private val clock: () -> Instant = Instant::now,
) {
  private val dao = database.hakoDao()

  /**
   * AC-80: in-memory `Retry-After` deadlines per tracker. Any tracker whose deadline has not yet
   * passed is skipped by pulls, drains, and best-effort reads until that instant.
   */
  private val rateLimitedUntil = ConcurrentHashMap<TrackerId, Instant>()

  /** Rule 1's list source: every write lands in Room and the new list arrives as an emission. */
  fun items(): Flow<List<Item>> = dao.observeItemsWithRelations().map { rows -> rows.toItems() }

  /**
   * AC-74 (#1): the list the screens read — the engine's items, the app-owned display title and
   * rule 10's signed-out trackers. The items, their links and their owed writes arrive from one
   * joined SQL statement, a plain read that needs no writer connection; statement-level atomicity
   * gives the observer the post-commit state whole — a multi-table write is one emission, never a
   * half-applied frame. The sign-in state is the one other table, and a sign-in flips no item.
   */
  fun library(): Flow<Library> =
    combine(dao.observeItemsWithRelations(), dao.observeSignInState()) { rows, signIn ->
      val items = rows.toItems()
      Library(
        items = items,
        // The owner's title preference (design.md §5.1): the display title reads the item's own
        // `titles` native-first and falls back to the stored title an older add picked
        // localized-first — no stored row is rewritten. The stored titles stay beside them as
        // AC-65's match key. The stored-title fallback answers even when the titles field itself
        // is null, so the declared-nullable column can never drop an item into (untitled).
        titles =
          rows
            .mapNotNull { row ->
              (row.item.titles?.display(fallback = row.item.title) ?: row.item.title)?.let {
                row.item.id to it
              }
            }
            .toMap(),
        storedTitles = rows.mapNotNull { row -> row.item.title?.let { row.item.id to it } }.toMap(),
        signedOut = signIn.filter { it.signedOut }.map { it.tracker }.toSet(),
      )
    }

  suspend fun state(): SyncState = dao.readState()

  /** AC-22: the entries that still match no link, which is also the home badge's count. */
  fun inbox(): Flow<List<InboxEntry>> = dao.observeInbox().map { rows -> rows.map { it.toModel() } }

  /**
   * Rule 13's log (AC-67), newest first: the Stats tab's Recent log reads it (AC-71), and a Room
   * flow keeps every append arriving without a poll.
   */
  fun activityLog(): Flow<List<ActivityEvent>> =
    dao.observeActivityLog().map { rows -> rows.map { it.toModel() } }

  /** AC-63's Detail slice: one item's rows, newest first. */
  fun itemActivity(itemId: String): Flow<List<ActivityEvent>> =
    dao.observeItemActivity(itemId).map { rows -> rows.map { it.toModel() } }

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
      // AC-58 and AC-69: the cover and names the pull stored with the row travel onto the item,
      // written beside the title, so a triage add displays its own data at once.
      dao.setItemDisplayData(itemId, entry.coverUrl, entry.titles)
      dao.forgetInbox(tracker, remoteId)
      next.item(itemId)
    }
  }

  /** AC-22's third answer: the row stays, marked, so a later pull leaves the entry alone. */
  suspend fun ignoreInboxEntry(tracker: TrackerId, remoteId: String) {
    database.withWriteTransaction { dao.markInboxIgnored(tracker, remoteId) }
  }

  /**
   * Rule 14 (AC-68): the collections a pull reads run through `:core`'s [AutoMerge]. An entry
   * passing all six guards links onto its one matching item and merges through rules 6 to 8
   * ([SyncEngine.hydrate]) — silently, because rule 13 gives a Rule 14 hydration zero rows. An
   * entry with no local match founds its own item — the entry's kind, status, progress, `total`,
   * linked born confirmed so rule 9 owes the tracker it came from nothing — unless the create forms
   * of guards 2 and 6 make it ambiguous; the collections are planned in [rule14CollectionOrder] so
   * a work one tracker's entry creates is a candidate for the later trackers' entries, which link
   * onto it instead of duplicating it. Only what remains ambiguous persists in `inbox` with its
   * cover and names (AC-69); an entry already there — pending or ignored — is left exactly as it
   * is, so ignoring survives the next pull, and a row left open by an earlier pull drains once its
   * entry passes here, created or linked like a fresh one. Rule 14's input is the *unlinked*
   * entries: one already a link somewhere is nobody's candidate, whatever the guards would say. The
   * reads are best effort: a tracker that fails here costs its entries this pull, never the pull
   * itself. AC-72: [tokens] is the enabled plugins' tokens only, so a disabled plugin's collection
   * is never read here either.
   */
  private suspend fun rule14(
    collections: Map<TrackerId, Map<Kind, List<RemoteEntry>>>,
    state: SyncState,
    now: Instant,
  ): SyncState {
    // Planning uses the collection snapshot already read by SyncDriver.readAll before any
    // transaction opened, so one pull reads each tracker's collection at most once per kind.
    // What it decides is applied below to the commit-time state so mid-pull edits survive
    // (MidPullChangeTest).
    var planned = state
    val different = dao.different().toPairs()
    val decisions = mutableListOf<PlannedDecision>()
    val triage = mutableListOf<InboxEntity>()
    for (tracker in rule14CollectionOrder) {
      if (tracker in state.signedOut) continue
      val perKind = collections[tracker] ?: continue
      // Guard 3: the ids this tracker carries marked ignored, which plan() reads.
      val ignored = dao.ignoredInboxIds(tracker).mapTo(mutableSetOf()) { tracker to it }
      val already = dao.inboxIds(tracker).toSet()
      val rows = mutableListOf<InboxEntity>()
      for (kind in Kind.entries.filter { tracker in it.trackers }) {
        val entries = perKind[kind] ?: continue
        val linked = planned.items.flatMap { item -> item.links.map { it.tracker to it.remoteId } }
        val batch =
          entries.filter { (tracker to it.remoteId) !in linked.toSet() }.distinctBy { it.remoteId }
        for (decision in AutoMerge.plan(planned.items, tracker, kind, batch, ignored, different)) {
          when (decision) {
            is AutoMergeDecision.Link -> {
              planned = SyncEngine.hydrate(planned, tracker, decision, now)
              decisions += PlannedDecision(tracker, kind, decision)
            }
            is AutoMergeDecision.Create -> {
              planned =
                created(
                  planned,
                  tracker,
                  kind,
                  decision.entry,
                  java.util.UUID.randomUUID().toString(),
                  now,
                )
              decisions += PlannedDecision(tracker, kind, decision)
            }
            is AutoMergeDecision.Triage ->
              if (decision.entry.remoteId !in already)
                rows += inboxRow(tracker, kind, decision.entry)
          }
        }
      }
      // One entry may answer for two kinds (AniList's anime and manga lists); it is one row.
      triage += rows.distinctBy { it.remoteId }
    }
    var next = state
    database.withWriteTransaction {
      // The snapshot the reads planned against is stale by now: everything committed while they
      // ran is in the database and nowhere else. Re-read it, apply only the decisions' own work —
      // a hydration whose target item went away or was linked meanwhile is skipped, and a create
      // whose entry was linked, or became matchable or ambiguous in between, re-resolves through
      // its guards — leaving every row the owner added, edited or linked in between exactly as the
      // database holds it.
      next = dao.readState()
      val linked = next.items.flatMap { item -> item.links.map { it.tracker to it.remoteId } }
      val hydrated = mutableListOf<Link>()
      val founded = mutableListOf<Triple<String, TrackerId, RemoteEntry>>()
      val resolved = mutableListOf<InboxEntity>()
      for (held in decisions) {
        val tracker = held.tracker
        when (val decision = held.decision) {
          is AutoMergeDecision.Link -> {
            val entry = decision.entry
            // The planned target is usually an item the database already holds; it can also be one
            // the planning itself founded — which lives only in `planned` until the create decision
            // above was applied — so a missing target re-resolves against the commit state, where
            // the founded item now stands (or the owner's own mid-pull add that took its place).
            val target =
              next.item(decision.item.id)
                ?: AutoMerge.rematch(next.items, tracker, held.kind, entry, different)
                  .singleOrNull()
            if (target == null) continue
            if (target.link(tracker) != null) continue
            next = SyncEngine.hydrate(next, tracker, AutoMergeDecision.Link(entry, target), now)
            hydrated += Link(tracker, entry.remoteId)
          }
          is AutoMergeDecision.Create -> {
            val entry = decision.entry
            if ((tracker to entry.remoteId) in linked) continue
            when (AutoMerge.rematch(next.items, tracker, held.kind, entry, different).size) {
              1 -> {
                // An item the owner added while the reads ran matches: link it, not a duplicate.
                val target =
                  AutoMerge.rematch(next.items, tracker, held.kind, entry, different).single()
                next = SyncEngine.hydrate(next, tracker, AutoMergeDecision.Link(entry, target), now)
                hydrated += Link(tracker, entry.remoteId)
              }
              0 -> {
                val id = java.util.UUID.randomUUID().toString()
                next = created(next, tracker, held.kind, entry, id, now)
                founded += Triple(id, tracker, entry)
              }
              // The mid-pull add made it ambiguous: triage decides, as ever.
              else -> resolved += inboxRow(tracker, held.kind, entry)
            }
          }
          // Triage rows were collected during planning; nothing to apply.
          is AutoMergeDecision.Triage -> {}
        }
      }
      dao.save(next)
      // The founded items' display data is app data beside the engine's state, written after the
      // save exactly as an add's is (AC-9, AC-58): the tracker's stored title, the cover and names.
      for ((id, tracker, entry) in founded) {
        dao.setTitle(
          id,
          entry.title?.takeIf { it.isNotBlank() } ?: ("${tracker.label()} #${entry.remoteId}"),
        )
        dao.setItemDisplayData(id, entry.coverUrl, entry.titles)
      }
      // An entry this pull placed — linked or founded — is no longer unmatched, so its open triage
      // row goes; an entry the owner linked while the reads ran matches a link now and takes none.
      dao.forgetLinked(hydrated + founded.map { Link(it.second, it.third.remoteId) })
      // An empty insert still prepares its statement, which a no-change pull must not do.
      val rows = (triage + resolved).filter { (it.tracker to it.remoteId) !in linked }
      if (rows.isNotEmpty()) dao.insertInbox(rows)
    }
    return next
  }

  /** One triage row for an entry a guard failed (AC-69): the cover and names stored with it. */
  private fun inboxRow(tracker: TrackerId, kind: Kind, entry: RemoteEntry): InboxEntity =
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
      coverUrl = entry.coverUrl,
      titles = entry.titles,
    )

  /**
   * Rule 14's create (AC-68): one local item founded by a pulled entry no local item matched — the
   * entry's kind, status, progress and `total` — linked to the tracker it came from and born
   * confirmed from the entry, so rule 9 owes the source tracker nothing: the fan-out rules 6 to 8
   * run on it exactly as on any linked item, starting from what the tracker itself holds. The item
   * carries its entry's own time for both stamps (AC-58's import rule), clamped to the pull's
   * clock. The display data (the stored title, the cover, the names) is app data the caller writes
   * beside the save, exactly as an add's is. Both planning and the commit-time transaction build it
   * this way, so what a later tracker's entries match in planning is what the transaction applies.
   */
  private fun created(
    state: SyncState,
    tracker: TrackerId,
    kind: Kind,
    entry: RemoteEntry,
    itemId: String,
    now: Instant,
  ): SyncState =
    state.copy(
      items =
        state.items +
          Item(
            id = itemId,
            kind = kind,
            status = entry.status,
            progress = entry.progress ?: 0,
            total = entry.total,
            // AC-58's import rule: a founded item is born at its entry's own time — both stamps,
            // clamped to the pull's clock — so Home and Collection order it by the tracker's own
            // update, not by the import instant (the owner's phone: 575 items carrying the import
            // instant, three distinct values, reading alphabetically).
            statusChangedAt = minOf(entry.updatedAt, now),
            // Guard 4 reads the app-owned names and ISBN: the founded item carries the entry's, so
            // a later tracker's entry for the same work — in this pull's later batches and in
            // every pull after — matches it instead of founding a duplicate.
            isbn = entry.isbn,
            titles = entry.titles,
            updatedAt = minOf(entry.updatedAt, now),
            links = listOf(Link(tracker, entry.remoteId, confirmed = entry)),
          ),
    )

  /** One pure engine step (rules 1, 2, 5, 6 to 9 and 11), saved with its result. */
  suspend fun update(step: (SyncState) -> SyncState): SyncState = database.withWriteTransaction {
    val next = step(dao.readState())
    dao.save(next)
    next
  }

  /**
   * Rule 13's local rows (AC-67), appended in the same transaction that saves [step]'s result, so a
   * crash loses neither or both. A [com.azusachino.hako.core.activity.Action] that appends nothing
   * — an import, a Rule 14 hydration — never goes through this.
   */
  private suspend fun updateLogging(
    action: Action,
    step: (SyncState) -> SyncState,
  ): SyncState = database.withWriteTransaction {
    val before = dao.readState()
    val next = step(before)
    dao.save(next)
    dao.insertActivityLog(activityRows(action, before, next, clock()))
    next
  }

  /**
   * Rule 13's rows as stored, with the names and stored display title the item had when the action
   * ran. The engine's state carries no display data — an add's names and title are app data written
   * beside the save, after the state was built — so the rows read them back from the rows this
   * transaction just wrote, and carry the stored title too (rule 13's `itemTitle`): a row keeps
   * naming the work once the item is renamed, removed, or lost to a lost update (the owner's 02:00
   * add read "(untitled)" from a row whose names the state never had).
   */
  private suspend fun activityRows(
    action: Action,
    before: SyncState,
    after: SyncState,
    now: Instant,
  ): List<ActivityEventEntity> {
    val stored = dao.items().associateBy { it.id }
    return ActivityLog.log(action, before, after, now).map { event ->
      val row = stored[event.itemId]
      event.copy(itemTitles = row?.titles ?: event.itemTitles, itemTitle = row?.title).row()
    }
  }

  /**
   * Rules 1 and 2: log lands at once, and the drain it owes is queued behind any running one.
   * [exact] is *Correct progress* (rule 4), and rule 13 classifies a row by its action, not by the
   * diff: the correct appends a `CORRECTION` row — its downward use is the one the spec names —
   * while every other log action appends a `LOCAL` one.
   */
  suspend fun log(
    itemId: String,
    progress: Int? = null,
    status: Status? = null,
    exact: Boolean = false,
  ): SyncState {
    val next =
      updateLogging(if (exact) Action.Correction else Action.LocalLog) { state ->
        SyncEngine.log(state, itemId, clock(), progress, status, exact)
      }
    scheduler.enqueueDrain()
    return next
  }

  /**
   * AC-88: the works the owner confirmed as finished, each logged `COMPLETED` the way [log] does,
   * in one transaction with one drain. One that no longer looks finished is left alone.
   */
  suspend fun completeFinished(itemIds: Set<String>): SyncState {
    val next =
      updateLogging(Action.LocalLog) { state ->
        state.items
          .filter { it.id in itemIds && it.looksFinished() }
          .fold(state) { all, item ->
            SyncEngine.setStatus(all, item.id, Status.COMPLETED, clock())
          }
      }
    scheduler.enqueueDrain()
    return next
  }

  suspend fun increment(itemId: String): SyncState {
    val next =
      updateLogging(Action.LocalLog) { state -> SyncEngine.increment(state, itemId, clock()) }
    scheduler.enqueueDrain()
    return next
  }

  /**
   * Rule 13's Undo (AC-62): after a local `+1` / `Finish`, one call restores the item's prior
   * status and progress, gives every link back the owed write that prior state owes — rule 2
   * recomputed against what the tracker last confirmed, so a tracker that already agreed owes
   * nothing again — and deletes the action's transient `activity_log` row, leaving every older row
   * untouched. The answer is `null` and nothing changes once the item has moved on (a pull adopted
   * a newer progress): the row is transient only while the item stands where the action left it,
   * and restoring behind a pull would clobber rule 6. The restored owed writes drain like any log
   * action's, so the undo reaches the tracker too.
   */
  suspend fun undoLastLog(itemId: String): Item? {
    val restored = database.withWriteTransaction {
      val state = dao.readState()
      val item = state.item(itemId) ?: return@withWriteTransaction null
      val row = dao.latestLocalActivity(itemId) ?: return@withWriteTransaction null
      if (row.newStatus != item.status || row.newProgress != item.progress) {
        return@withWriteTransaction null
      }
      val restoredItem =
        item.copy(
          status = row.previousStatus,
          progress = row.previousProgress,
          // The model's invariants: a status change re-stamps `statusChangedAt`, every state
          // change re-stamps `updatedAt`, on the same clock a log action would have used.
          statusChangedAt =
            if (row.previousStatus != item.status) clock() else item.statusChangedAt,
          updatedAt = clock(),
        )
      val withOwed =
        restoredItem.copy(
          links =
            restoredItem.links.map { link ->
              val known = link.confirmed
              val target =
                ProgressMapping.toRemote(
                  link.tracker,
                  restoredItem.kind,
                  restoredItem.progress,
                  link.offset,
                )
              val agrees =
                known != null &&
                  known.status == restoredItem.status &&
                  (target == null || known.progress == target)
              link.copy(
                owed =
                  if (agrees) null
                  else OwedWrite(status = restoredItem.status, progress = restoredItem.progress),
              )
            },
        )
      dao.save(state.withItem(withOwed))
      dao.deleteActivityLog(row.id)
      withOwed
    }
    if (restored != null) scheduler.enqueueDrain()
    return restored
  }

  /**
   * AC-5 to AC-8 and AC-61: one new item and the links the owner confirmed, saved through the same
   * [SyncEngine] steps a log goes through, in one step. Rule 2: each link's remote entry is read
   * first (best-effort, `null` when offline or unreadable) and [SyncEngine.bindLink] owes the
   * initial write where the remote differs, so an add whose tracker is behind drains at once; rule
   * 9 keeps a link whose tracker already agrees from writing. The caller's [itemId] is the
   * identity: a second call for an already-tracked item updates it in place instead of inserting
   * again. Rule 13 (AC-61): the add appends its one `LOCAL` row, and a repeat that changes nothing
   * appends none. [title] is AC-9's display title, which the engine never reads. [progress] is the
   * *initial* progress: a new item starts at it (`0` when omitted), and an already-tracked item's
   * progress moves only when a progress is explicitly supplied — a repeat add that omits it (Add to
   * Collection) is idempotent, while Mark Finished supplies `total ?: 0`. [isbn] is AC-58's
   * app-owned ISBN (Rule 14's guard 4 reads it), initial-only like [progress]: `save` writes it on
   * the insert and a repeat add's null keeps the stored one. [coverUrl] and [titles] are AC-58's
   * app-owned display data, written once beside the title; a repeat add's absent or blank value
   * keeps what the item already has.
   */
  suspend fun addItem(
    itemId: String,
    title: String,
    kind: Kind,
    status: Status,
    total: Int?,
    links: List<Link>,
    isbn: String? = null,
    coverUrl: String? = null,
    titles: Titles? = null,
    progress: Int? = null,
    now: Instant = clock(),
  ): Item {
    // Rule 2's reads take the network, so they run before the transaction opens — an add's reads
    // are best-effort and bounded (one per confirmed link), but inside the write transaction
    // each one still held the one writer for its duration (the pullstall report of 2026-12-20).
    val readEntries = links.associate { link ->
      link.tracker to (readRemote(link) ?: link.confirmed)
    }
    val (item, owed) =
      database.withWriteTransaction {
        val before = dao.readState()
        var next = before
        val existing = before.item(itemId)
        if (existing == null) {
          next =
            next.copy(
              items =
                next.items +
                  Item(
                    id = itemId,
                    kind = kind,
                    status = status,
                    // US-2's Mark Finished: the add carries its initial progress (total ?: 0);
                    // an omitted progress starts a new item at zero.
                    progress = (progress ?: 0).coerceAtLeast(0),
                    total = total,
                    // AC-58: the add's own ISBN, app-owned, read back by Rule 14's guard 4 —
                    // `save` stores it on the insert and keeps the stored one on a repeat.
                    isbn = isbn,
                    statusChangedAt = now,
                  ),
            )
        } else if (
          existing.status != status ||
            existing.total != total ||
            (progress != null && progress != existing.progress)
        ) {
          // AC-61's idempotent add: an already-tracked item takes the owner's choice in place,
          // status and initial progress both — but only what the caller explicitly supplied, so a
          // repeat that omits the progress leaves an already-progressed item's progress alone
          // (rule 13 appends the one row the change owes, and a no-op repeat appends none).
          next =
            SyncEngine.log(
              next,
              itemId,
              now,
              progress = progress.takeIf { it != existing.progress },
              status = status.takeIf { it != existing.status },
            )
          next = next.withItem(next.item(itemId)!!.copy(total = total))
        }
        for (link in links) {
          // Rule 2 (AC-61): the link's remote entry was read first (best-effort; `null` when
          // offline or unreadable, as the link's own confirmation stands in), and the add owes
          // the initial write only where what the tracker holds differs from the target. Rule 9
          // keeps an agreeing tracker from an echo; a link nothing is known for owes the write
          // outright, whose drain's read (rule 3) decides.
          val state = next.item(itemId)!!
          val known = readEntries[link.tracker]
          val target = ProgressMapping.toRemote(link.tracker, kind, state.progress, link.offset)
          val agrees =
            known != null &&
              known.status == state.status &&
              (target == null || known.progress == target)
          val owed =
            if (agrees) null else OwedWrite(status = state.status, progress = state.progress)
          next = SyncEngine.addLink(next, itemId, link.copy(confirmed = known, owed = owed))
        }
        dao.save(next)
        // AC-22: an entry this item now links is no longer unmatched, whoever linked it.
        dao.forgetLinked(links)
        // AC-9: the title is app data beside the engine's state, so it is written after the save.
        dao.setTitle(itemId, title)
        // AC-58: the cover and names the add learned are app data too, written once the same way.
        // A repeat add that learned none keeps the stored ones, as it keeps the progress.
        val known = before.item(itemId)
        dao.setItemDisplayData(
          itemId,
          coverUrl ?: known?.coverUrl,
          titles?.takeIf { it != Titles() } ?: known?.titles,
        )
        // Rule 13 (AC-61): one `LOCAL` row for the add; a repeat on the same item appends none.
        dao.insertActivityLog(activityRows(Action.LocalLog, before, next, now))
        val saved =
          checkNotNull(next.item(itemId)) { "the item $itemId did not survive its own insert" }
        saved to next.items.any { it.links.any { link -> link.owed != null } }
      }
    // Rule 2: the initial writes the add owed drain immediately.
    if (owed) scheduler.enqueueDrain()
    return item
  }

  /** A link's entry as the tracker holds it now, best-effort (rule 2): `null` unread or offline. */
  private suspend fun readRemote(link: Link): RemoteEntry? {
    if (rateLimitedUntil[link.tracker]?.isAfter(clock()) == true) return null
    val tracker = trackers[link.tracker] ?: return null
    val token = tokenStore.all()[link.tracker] ?: return null
    return when (val read = tracker.read(token, link.remoteId)) {
      is TrackerResult.Failed -> {
        val limited = read.failure as? TrackerFailure.RateLimited
        if (limited != null) {
          val receivedAt = clock()
          recordRateLimits(
            mapOf(link.tracker to receivedAt.plusMillis(limited.retryAfter.inWholeMilliseconds)),
          )
        }
        null
      }
      is TrackerResult.Ok -> read.value
    }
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
    // AC-58's import rule: an imported item is born at its entries' own newest `updatedAt`, not
    // at the import instant — clamped to the import's clock — falling back to that clock only
    // when a link brings no confirmed entry (nothing was read of it).
    val born =
      links.mapNotNull { it.confirmed?.updatedAt }.maxOrNull()?.let { minOf(it, now) } ?: now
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
                statusChangedAt = born,
                updatedAt = born,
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
  suspend fun drain(now: Instant = clock()): SyncState {
    // The reads and writes the drain owes take the network — a read and at most one write per
    // owed link — so they run before any transaction opens: inside one, the drain held the one
    // writer for the whole exchange, and the screens' read starved behind it (the pullstall
    // report of 2026-12-20). What the run decided is applied onto the state as it stands at
    // commit time, so anything the owner changed while it ran keeps the database's own rows.
    val stored = dao.readState()
    // AC-72: a disabled plugin's token is held back, so the driver skips its links and its owed
    // writes stay queued untouched; re-enabling resumes them exactly as they were.
    val tokens = tokenStore.all().filterKeys { it in enabledPlugins() }
    // AC-26: a drained write stores the entry it re-read whole, so what that read did not carry
    // is put back before the result is saved, exactly as a pull puts it back.
    val result = driver.drainResult(stored, tokens, now, activeRateLimits(now), clock = clock)
    recordRateLimits(result.rateLimitedUntil)
    val drained = result.state.keepingDisplayDataOf(stored)
    return database.withWriteTransaction {
      val signedInTrackers = tokenStore.all().keys
      val next = dao.readState().applyingDrain(drained, from = stored, signedInTrackers)
      dao.save(next)
      next
    }
  }

  /**
   * AC-14 and rules 6 to 9: pull, merge, then drain whatever the merge owes. Rule 13's rows are
   * appended inside the same transaction (AC-67): `ActivityLog` answers with a `REMOTE_PULL` row
   * only where local progress or status actually advanced, and an import or a Rule 14 hydration
   * would answer with none — which is why the rows are written before Rule 14 runs. The pull's last
   * transaction also runs AC-58's backfill: an item the owner never edited takes its linked
   * entries' newest `updatedAt`, so a library an earlier build imported reads by the trackers' own
   * times instead of the import instant. An entry that only repeats what its link had confirmed
   * never moves the item forward.
   */
  suspend fun pull(now: Instant = clock()): SyncState {
    // AC-72: one read of the enabled set for the whole pull — the merge, the drain and Rule 14 all
    // skip a disabled plugin, and re-enabling it resumes its reads and writes on the next one.
    val tokens = tokenStore.all().filterKeys { it in enabledPlugins() }
    // The pull's reads take the network — one read per link, minutes under the phone's 429s — so
    // they run before any transaction opens (the pullstall report of 2026-12-20: held inside one,
    // they kept the write lock for `operation elapsed time: 65551 ms` and the screens' read never
    // got a connection). What they decide is only *decided* here; the transaction below applies
    // the decisions onto the state as it stands at commit time, the way rule14's transaction
    // applies its own planned decisions (MidPullChangeTest).
    // Rule 10: a pull retries what waits out a backoff. The cleared backoff is saved before the
    // reads start, so the drain's outcomes land on the state it saw; nothing to clear, no write.
    val held = dao.readState()
    val stored = if (SyncEngine.retry(held) == held) held else update(SyncEngine::retry)
    val runStopped = mutableSetOf<TrackerId>()
    val fetch = driver.readAll(stored, tokens, now, activeRateLimits(now), clock = clock)
    recordRateLimits(fetch.rateLimitedUntil)
    runStopped += fetch.stopped
    val readFrom = fetch.state
    val readings = fetch.readings
    // AC-26: the merge replaces each link's confirmed entry with what the pull read, so what the
    // read did not carry is put back from what was stored before anything is decided or drained.
    val pulled = SyncEngine.mergePull(readFrom, readings, now).keepingDisplayDataOf(stored)
    // AC-26: the drain re-reads each owed link and stores that fresh entry in place of the merged
    // one, so the step runs again on what the merge produced, from the state it saw.
    val drainLimits = activeRateLimits(maxOf(now, clock())) + fetch.rateLimitedUntil
    val drainResult =
      driver.drainResult(pulled, tokens, now, drainLimits, stopped = runStopped, clock = clock)
    recordRateLimits(drainResult.rateLimitedUntil)
    runStopped += drainResult.stopped
    val drained = drainResult.state.keepingDisplayDataOf(pulled)
    // AC-58: what each link had confirmed before this pull, which tells a change from a repeat.
    var before = stored
    val merged = database.withWriteTransaction {
      val current = dao.readState()
      before = current
      // Rules 6 to 9's merge is pure, so it re-runs on the commit-time state: an edit the owner
      // logged while the reads ran keeps rule 6's max against what the pull adopted, never the
      // snapshot the reads planned against.
      val withPull = SyncEngine.mergePull(current, readings, now).keepingDisplayDataOf(current)
      val signedInTrackers = tokenStore.all().keys
      // The drain ran against `pulled`: its per-link outcomes land on the merged state, keeping
      // a link the gap replaced to the database's own write.
      val next =
        withPull
          .applyingDrain(drained, from = pulled, signedInTrackers)
          // The 401s the pull's reads and the drain marked, onto whatever the database holds now:
          // a sign-in that cleared a flag in the gap stands (a flag in both `drained` and
          // `stored` contributes nothing), a flag this pull earned arrives whole, and a tracker
          // the owner signed out of in the gap (no token stored now) is never flagged.
          .let {
            it.copy(
              signedOut =
                it.signedOut + ((drained.signedOut - stored.signedOut).intersect(signedInTrackers)),
            )
          }
      dao.save(next)
      // Rule 13 (AC-67): the rows read the commit-time state, so an advance the owner's own log
      // action already claimed is not claimed twice — `ActivityLog` answers only where local
      // progress or status actually advanced against what the database held. An empty insert
      // still prepares its statement, which a no-change pull must not do.
      val rows = activityRows(Action.RemotePull, current, next, now)
      if (rows.isNotEmpty()) dao.insertActivityLog(rows)
      next
    }
    // Rule 14 (AC-68): reuse the collection snapshot already read above — zero extra collection
    // requests — to auto-link what passes the six guards and triage the rest.
    val autoMerged = rule14(fetch.collections, merged, now)
    // Rule 8: the fan-out a hydration owes drains like the pull's own merges, and rule 13 keeps
    // the drain silent — a drain that only writes appends nothing. The drain's reads and writes
    // take the network, so they run before the transaction applies their outcomes onto the state
    // rule14 committed — anything committed between the two transactions is in the database
    // only, so its per-link outcomes are applied onto the state as it stands at commit time,
    // never saved over it (MidPullChangeTest).
    val finalLimits =
      activeRateLimits(maxOf(now, clock())) + fetch.rateLimitedUntil + drainResult.rateLimitedUntil
    val finalDrainResult =
      driver.drainResult(autoMerged, tokens, now, finalLimits, stopped = runStopped, clock = clock)
    recordRateLimits(finalDrainResult.rateLimitedUntil)
    val finalDrained = finalDrainResult.state.keepingDisplayDataOf(autoMerged)
    return database.withWriteTransaction {
      val signedInTrackers = tokenStore.all().keys
      val next = dao.readState().applyingDrain(finalDrained, from = autoMerged, signedInTrackers)
      dao.save(next)
      // AC-58's backfill (the owner's phone, 2026-12-20): the library an earlier build
      // imported carries the import instant on every item — 3 distinct values over 575 items — so
      // Home and Collection, sorting by `updatedAt`, read alphabetically. An item the owner has
      // never edited (no `LOCAL` or `CORRECTION` row in `activity_log`) takes its linked entries'
      // newest `updatedAt` ([activityTime]), clamped to the pull's clock and only where it differs
      // —
      // so the move is once, and the next pull finds nothing to write. The app-owned column is
      // written beside the save, the way a title
      // is, because `save` only ever moves the stored `updatedAt` forward — the backfill's repairs
      // mostly move it back off an import instant, which only a direct write can do.
      val edited = dao.locallyEditedItemIds().toSet()
      val previous = before.items.associateBy { it.id }
      val moved = mutableMapOf<String, Instant>()
      val snapped =
        next.copy(
          items =
            next.items.map { item ->
              if (item.id in edited) return@map item
              val time = item.activityTime(previous[item.id], now) ?: return@map item
              if (time == item.updatedAt) {
                item
              } else {
                moved[item.id] = time
                item.copy(updatedAt = time)
              }
            },
        )
      // #75's contract holds: only the rows that actually move are written.
      for ((itemId, updatedAt) in moved) dao.setItemUpdatedAt(itemId, updatedAt)
      snapped
    }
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

  /**
   * Rule 10: a write still owed after a drain schedules the next attempt at its due time. A
   * disabled plugin's owed writes are not on the timer (AC-72): nothing sends them until the plugin
   * is re-enabled, and scheduling them would re-enqueue the drain with no delay and spin for as
   * long as the pause held.
   */
  suspend fun rescheduleOwed(state: SyncState) {
    val delay = SyncScheduler.nextRetryDelay(state, clock(), enabledPlugins()) ?: return
    scheduler.enqueueDrain(delay)
  }

  /** The next owed write's delay, or `null` when nothing is owed. */
  suspend fun owedRetryDelay(state: SyncState): kotlin.time.Duration? =
    SyncScheduler.nextRetryDelay(state, clock(), enabledPlugins())

  /** AC-72: the plugin ids whose pull, drain and search run, read once per step. */
  private suspend fun enabledPlugins(): Set<TrackerId> =
    plugins.enabled.first().map { it.id }.toSet()

  private fun activeRateLimits(now: Instant): Map<TrackerId, Instant> {
    rateLimitedUntil.entries.removeIf { !it.value.isAfter(now) }
    return rateLimitedUntil.toMap()
  }

  private fun recordRateLimits(limits: Map<TrackerId, Instant>) {
    for ((tracker, until) in limits) {
      rateLimitedUntil.merge(tracker, until) { a, b -> maxOf(a, b) }
    }
  }

  /** Rule 15: the works the library holds twice, for the owner to agree to or refuse. */
  fun duplicates(): Flow<List<DuplicateWork>> =
    combine(library(), dao.observeDifferent()) { library, different ->
        ItemMerge.duplicates(library.items, different.toPairs(), clock()).map { found ->
          DuplicateWork(
            found = found,
            title = library.title(found.keepId),
            otherTitle = library.title(found.dropId),
            coverUrl = library.cover(found.keepId) ?: library.cover(found.dropId),
            keep = library.item(found.keepId)!!,
            drop = library.item(found.dropId)!!,
          )
        }
      }
      .distinctUntilChanged()
      // The whole library is compared by name, which is too much for a screen's own thread.
      .flowOn(Dispatchers.Default)

  /**
   * Rule 15's merge: each pair becomes one item in one transaction, with a record that can split it
   * again. A pair that changed since the owner saw it and would now write to a tracker is skipped.
   * Answers how many were merged.
   */
  suspend fun mergeDuplicates(pairs: List<Duplicate>): Int = database.withWriteTransaction {
    val now = clock()
    val rows = dao.items().associateBy { it.id }
    val links = dao.links().groupBy { it.itemId }
    val history = dao.activityLog().groupBy { it.itemId }
    var next = dao.readState()
    val done = mutableListOf<Pair<ItemEntity, ItemEntity>>()
    for (pair in pairs) {
      val keep = next.item(pair.keepId) ?: continue
      val drop = next.item(pair.dropId) ?: continue
      val whole = ItemMerge.merged(keep, drop, now) ?: continue
      next = SyncEngine.removeItem(next, drop.id).withItem(whole)
      done += rows.getValue(keep.id) to rows.getValue(drop.id)
    }
    if (done.isEmpty()) return@withWriteTransaction 0
    dao.save(next)
    dao.upsertMerges(
      done.map { (keep, drop) ->
        val record =
          BackupMerge(
            mergedAt = now,
            kept = keep.toDocument(),
            dropped = drop.toDocument(),
            links = (links[keep.id].orEmpty() + links[drop.id].orEmpty()).map { it.toDocument() },
            movedActivity = history[drop.id].orEmpty().map { it.timestamp },
          )
        MergeEntity(drop.id, keep.id, BackupCodec.encodeMerge(record))
      },
    )
    for ((keep, drop) in done) {
      dao.moveActivity(fromId = drop.id, toId = keep.id)
      val mine = keep.titles ?: Titles()
      val theirs = drop.titles ?: Titles()
      dao.setItemDisplayData(
        keep.id,
        keep.coverUrl ?: drop.coverUrl,
        Titles(
          original = mine.original ?: theirs.original,
          localized = mine.localized ?: theirs.localized,
          romaji = mine.romaji ?: theirs.romaji,
          english = mine.english ?: theirs.english,
        ),
      )
    }
    done.size
  }

  /** Rule 15: the owner says these are two works, so neither the list nor rule 14 pairs them. */
  suspend fun markDifferent(pair: RemotePair) {
    database.withWriteTransaction { dao.upsertDifferent(listOf(pair.toEntity())) }
  }

  /** Whether [itemId] is a merge that [split] can take back. */
  fun isMerged(itemId: String): Flow<Boolean> = dao.observeMergeCount(itemId).map { it > 0 }

  /**
   * Rule 15's split: [itemId]'s newest merge is undone, and the two are remembered as different.
   */
  suspend fun split(itemId: String) {
    val owes = database.withWriteTransaction {
      val record = dao.lastMerge(itemId)?.let { BackupCodec.decodeMerge(it.record) }
      val state = dao.readState()
      val current = state.item(itemId)
      if (record == null || current == null) return@withWriteTransaction false
      val before =
        rowsToSyncState(
          listOf(record.kept.toEntity(), record.dropped.toEntity()),
          record.links.map { it.toEntity() },
          emptyList(),
          emptyList(),
        )
      val kept = before.item(record.kept.id)!!
      val dropped = before.item(record.dropped.id)!!
      val (stays, returns) = ItemMerge.split(current, kept, dropped)
      val next = state.withItem(stays)
      dao.save(next.copy(items = next.items + returns))
      // `save` only moves this date forward, and the merge may have moved it past the item's own.
      dao.setItemUpdatedAt(kept.id, stays.updatedAt)
      dao.setTitle(dropped.id, record.dropped.title)
      dao.setItemDisplayData(dropped.id, dropped.coverUrl, dropped.titles)
      dao.setItemDisplayData(kept.id, kept.coverUrl, kept.titles)
      for (at in record.movedActivity) dao.moveActivityAt(kept.id, dropped.id, at)
      dao.upsertDifferent(listOf(ItemMerge.pairOf(kept, dropped).toEntity()))
      dao.deleteMerge(dropped.id)
      returns.links.any { it.owed != null }
    }
    if (owes) scheduler.enqueueDrain()
  }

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

/**
 * A drain's per-link outcomes, applied onto [current] — the state as it stands at commit time. A
 * drain runs on a snapshot taken before its network reads, so a link the owner changed, relinked or
 * unlinked meanwhile keeps what the database holds, and an item the owner added is not in the
 * drained state at all; only the links both states hold take the drain's answer. A log action that
 * replaced a link's owed write in between keeps the newer one — the drain's answer was aimed at the
 * write it was given, not the one that replaced it — and the comparison is on the owed write
 * itself, not on there having been one: a write queued in the gap behind a null started-from write
 * (the rule14 save committed nothing owed) keeps the queued write too, where a null that stood
 * still takes the drain's answer (MidPullChangeTest). The tracker entry it read, and a tracker it
 * found signed out on the way, still move across.
 */
private fun SyncState.applyingDrain(
  drained: SyncState,
  from: SyncState,
  signedInTrackers: Set<TrackerId>,
): SyncState =
  copy(
    items =
      items.map { item ->
        val drainedItem = drained.item(item.id) ?: return@map item
        item.copy(
          links =
            item.links.map { link ->
              val drainedLink = drainedItem.link(link.tracker) ?: return@map link
              // A link the gap replaced (a relink to another entry) keeps what is stored.
              if (drainedLink.remoteId != link.remoteId) return@map link
              val startedFrom = from.item(item.id)?.link(link.tracker)?.owed
              val owed = if (link.owed != startedFrom) link.owed else drainedLink.owed
              link.copy(
                confirmed = drainedLink.confirmed,
                owed = owed,
                missing = drainedLink.missing,
              )
            },
        )
      },
    // Only the trackers *this drain* flagged — and that still carry a token — count: a sign-in
    // that cleared the flag in between stands, a sign-out in between is never overwritten with a
    // signed-out error flag, and a flag the drained snapshot carried without this drain's doing
    // changes nothing.
    signedOut = signedOut + ((drained.signedOut - from.signedOut).intersect(signedInTrackers)),
  )

/**
 * AC-58: the newest time the linked entries give an item the owner never edited, or `null` when
 * nothing was read for it. [before] is the item as it stood ahead of the pull. An entry that
 * repeats what its link had confirmed counts only up to the date the item already had, so a tracker
 * that moves its own time cannot move the work; it can still correct a date that is too late. When
 * this pull moved the item's status or progress, the result is never earlier than [before]'s own
 * `updatedAt`: a changed entry on a tracker whose clock runs behind still keeps the date the work
 * already had.
 */
private fun Item.activityTime(before: Item?, now: Instant): Instant? {
  val (repeated, changed) =
    links
      .filter { it.confirmed != null }
      .partition { link ->
        val held = before?.link(link.tracker)?.takeIf { it.remoteId == link.remoteId }
        link.confirmed!!.repeats(held?.confirmed)
      }
  // The item can move although every entry repeats (an episode offset changed): that is a change.
  val moved = before != null && (status != before.status || progress != before.progress)
  val limit = if (before == null || (moved && changed.isEmpty())) now else before.updatedAt
  val times =
    changed.map { it.confirmed!!.updatedAt } +
      repeated.map { minOf(it.confirmed!!.updatedAt, limit) }
  val best = times.maxOrNull()?.let { minOf(it, now) } ?: return null
  return if (moved) maxOf(best, before!!.updatedAt) else best
}

/** One confirmed entry, as the pull read it plus whatever only [stored] still had. */
private fun RemoteEntry.keepingDisplayDataOf(stored: RemoteEntry?): RemoteEntry =
  stored?.let { stored ->
    copy(
      coverUrl = coverUrl ?: stored.coverUrl,
      titles = titles.keepingDisplayDataOf(stored.titles),
      // AC-95: a later entry without a date keeps the known one; a reading that has a date wins.
      releaseDate = releaseDate ?: stored.releaseDate,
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

/** Rule 15: one pair as the owner reads it. */
data class DuplicateWork(
  val found: Duplicate,
  val title: String,
  val otherTitle: String,
  val coverUrl: String?,
  val keep: Item,
  val drop: Item,
)

private fun List<DifferentEntity>.toPairs(): Set<RemotePair> =
  mapTo(mutableSetOf()) {
    RemotePair.of(
      RemoteKey(it.tracker, it.remoteId),
      RemoteKey(it.otherTracker, it.otherRemoteId),
    )
  }

private fun RemotePair.toEntity(): DifferentEntity =
  DifferentEntity(first.tracker, first.remoteId, second.tracker, second.remoteId)
