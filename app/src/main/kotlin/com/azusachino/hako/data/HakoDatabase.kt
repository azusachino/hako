package com.azusachino.hako.data

import androidx.room3.ColumnInfo
import androidx.room3.ColumnTypeConverter
import androidx.room3.ColumnTypeConverters
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import androidx.room3.Upsert
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.azusachino.hako.core.activity.ActivityEvent
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.ReleaseDate
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.Flow

/**
 * Room's column converters. Enums are stored by name and instants as epoch milliseconds so the
 * schema never depends on a wire format. Source:
 * https://developer.android.com/training/data-storage/room
 */
object HakoConverters {
  @ColumnTypeConverter fun kindOf(value: String): Kind = Kind.valueOf(value)

  @ColumnTypeConverter fun kindTo(value: Kind): String = value.name

  @ColumnTypeConverter fun statusOf(value: String): Status = Status.valueOf(value)

  @ColumnTypeConverter fun statusTo(value: Status): String = value.name

  @ColumnTypeConverter fun trackerOf(value: String): TrackerId = TrackerId.valueOf(value)

  @ColumnTypeConverter fun trackerTo(value: TrackerId): String = value.name

  @ColumnTypeConverter
  fun activitySourceOf(value: String): ActivitySource = ActivitySource.valueOf(value)

  @ColumnTypeConverter fun activitySourceTo(value: ActivitySource): String = value.name

  @ColumnTypeConverter fun instantOf(value: Long): Instant = Instant.ofEpochMilli(value)

  @ColumnTypeConverter fun instantTo(value: Instant): Long = value.toEpochMilli()

  /** AC-95's partial release date as its ISO text (`2020`, `2020-04`, `2020-04-01`). */
  @ColumnTypeConverter fun releaseDateOf(value: String?): ReleaseDate? = ReleaseDate.parse(value)

  @ColumnTypeConverter fun releaseDateTo(value: ReleaseDate): String = value.text

  /**
   * AC-26's titles in one column: the four fields percent-encoded and joined by `|`, so a title
   * carrying the separator, a newline or any other punctuation reads back unchanged. An encoded
   * empty field is a missing title, which is what [Titles.display] treats as absent anyway.
   */
  @ColumnTypeConverter
  fun titlesTo(value: Titles): String =
    value.fields().joinToString("|") { URLEncoder.encode(it.orEmpty(), Charsets.UTF_8) }

  @ColumnTypeConverter
  fun titlesOf(value: String?): Titles {
    val fields = value.orEmpty().split('|', limit = TITLE_FIELD_COUNT)
    if (fields.size != TITLE_FIELD_COUNT) return Titles()
    val (original, localized, romaji, english) = fields.map { it.untitledField() }
    return Titles(original = original, localized = localized, romaji = romaji, english = english)
  }

  private fun Titles.fields(): List<String?> = listOf(original, localized, romaji, english)

  private fun String.untitledField(): String? =
    if (isEmpty()) null else URLDecoder.decode(this, Charsets.UTF_8)

  private const val TITLE_FIELD_COUNT = 4

  /** Rule 10's failure, stored as `Case` or `Case:value` (wait, status, reason). */
  @ColumnTypeConverter
  fun failureOf(value: String): TrackerFailure {
    val (case, rest) = value.split(':', limit = 2).let { it[0] to it.getOrNull(1) }
    return when (case) {
      "Transient" -> TrackerFailure.Transient
      "BadAnswer" -> TrackerFailure.BadAnswer((rest ?: "0").toInt())
      "Unauthorized" -> TrackerFailure.Unauthorized
      "RateLimited" -> TrackerFailure.RateLimited((rest ?: "0").toLong().milliseconds)
      "Rejected" -> TrackerFailure.Rejected(rest.orEmpty())
      else -> error("Unknown stored tracker failure: $case")
    }
  }

  @ColumnTypeConverter
  fun failureTo(value: TrackerFailure): String =
    when (value) {
      TrackerFailure.Transient -> "Transient"
      is TrackerFailure.BadAnswer -> "BadAnswer:${value.status}"
      TrackerFailure.Unauthorized -> "Unauthorized"
      is TrackerFailure.RateLimited -> "RateLimited:${value.retryAfter.inWholeMilliseconds}"
      is TrackerFailure.Rejected -> "Rejected:${value.reason}"
    }
}

@Entity(tableName = "items")
data class ItemEntity(
  @PrimaryKey val id: String,
  /**
   * AC-9's title. It is the app's, not the engine's: `SyncState` has no title, so [HakoDao.save]
   * reads the stored one back before it rewrites the row.
   */
  val title: String?,
  val kind: Kind,
  val status: Status,
  val progress: Int,
  val total: Int?,
  val statusChangedAt: Instant,
  /**
   * AC-58's app-owned metadata: the cover, the names per language and the last edit, beside the
   * engine's state. A 0-link item displays from these, so [HakoDao.save] preserves them exactly as
   * it preserves [title], and `MIGRATION_5_6` backfills them from the links' confirmed entries.
   */
  val coverUrl: String? = null,
  val titles: Titles? = null,
  /** The ISBN the owner's add flow learned (Rule 14's guard 4), app-owned on the same terms. */
  val isbn: String? = null,
  /** AC-65's *Last updated* sort; an older install backfills it from `statusChangedAt`. */
  val updatedAt: Instant = statusChangedAt,
)

/**
 * One item's link to one tracker. `confirmed` is the last entry that tracker confirmed (rule 9);
 * [RemoteEntry] is embedded with a prefix so a null confirmation stays null.
 */
@Entity(
  tableName = "links",
  primaryKeys = ["itemId", "tracker"],
  foreignKeys =
    [
      ForeignKey(
        entity = ItemEntity::class,
        parentColumns = ["id"],
        childColumns = ["itemId"],
        onDelete = ForeignKey.CASCADE,
      ),
    ],
  indices = [Index("itemId")],
)
data class LinkEntity(
  val itemId: String,
  val tracker: TrackerId,
  val remoteId: String,
  val offset: Int,
  val missing: Boolean,
  @Embedded(prefix = "confirmed_") val confirmed: RemoteEntry?,
)

/**
 * AC-95: one confirmed entry being stored keeps the release date already known for the same remote
 * work when the new one carries none. A link moved to another remote work keeps nothing from the
 * old work, and an entry with its own date always wins.
 */
private fun RemoteEntry.keepingKnownReleaseDateOf(
  before: LinkEntity?,
  remoteId: String,
): RemoteEntry {
  if (releaseDate != null) return this
  val stored = before?.takeIf { it.remoteId == remoteId }?.confirmed
  val known = stored?.takeIf { it.remoteId == remoteId }?.releaseDate ?: return this
  return copy(releaseDate = known)
}

/** Rule 2's outbox: at most one owed write per (item, tracker), with rule 10's bookkeeping. */
@Entity(
  tableName = "owed_writes",
  primaryKeys = ["itemId", "tracker"],
  foreignKeys =
    [
      ForeignKey(
        entity = ItemEntity::class,
        parentColumns = ["id"],
        childColumns = ["itemId"],
        onDelete = ForeignKey.CASCADE,
      ),
    ],
  indices = [Index("itemId")],
)
data class OwedWriteEntity(
  val itemId: String,
  val tracker: TrackerId,
  val status: Status?,
  val progress: Int?,
  val exact: Boolean,
  val attempts: Int,
  val dueAt: Instant?,
  val failure: TrackerFailure?,
)

/**
 * AC-22's inbox: a pulled collection entry that matches no link. It is app-owned data beside the
 * engine's state — the engine has no inbox — so [HakoDao.save] never rewrites this table, and an
 * entry the owner ignored stays with `ignored = true` so the next pull does not offer it again.
 */
@Entity(tableName = "inbox", primaryKeys = ["tracker", "remoteId"])
data class InboxEntity(
  val tracker: TrackerId,
  val remoteId: String,
  /** The name the pull knew; a collection read carries none, so this may be blank. */
  val title: String,
  val kind: Kind,
  val status: Status,
  val progress: Int?,
  val updatedAt: Instant,
  val ignored: Boolean,
  /**
   * AC-69's cover and names, stored with the row so TriageSheet can show them (AC-75 carries them
   * in a backup too).
   */
  val coverUrl: String? = null,
  val titles: Titles? = null,
)

/** Rule 10: a tracker whose token a 401 rejected, until the owner signs in again. */
@Entity(tableName = "sign_in_state")
data class SignInEntity(@PrimaryKey val tracker: TrackerId, val signedOut: Boolean)

/**
 * Rule 13's append-only row (AC-67): one activity event as Room stores it. The snapshots are the
 * row's own, so Stats and the Recent log keep describing an item the owner later renamed or
 * removed; nothing ever updates or deletes a row here except a backup restore replacing the whole
 * table. Removing an item keeps its rows (no foreign key into `items`).
 */
@Entity(tableName = "activity_log")
data class ActivityEventEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val timestamp: Instant,
  val itemId: String,
  val itemTitles: Titles,
  /** AC-9's stored display title, as it was when the row was written (rule 13's `itemTitle`). */
  val itemTitle: String? = null,
  val kind: Kind,
  val source: ActivitySource,
  val previousStatus: Status,
  val previousProgress: Int,
  val newStatus: Status,
  val newProgress: Int,
  /** Signed: a downward correction is negative, which lets Stats net it against its day. */
  val delta: Int,
)

/**
 * Rule 15: one merge that can be taken back. [record] is the backup document's own encoding of both
 * items as they were ([com.azusachino.hako.core.backup.BackupMerge]). An item that took in two
 * others has two rows, and they are taken back newest first, which is the order of `rowid`.
 */
@Entity(tableName = "merges")
data class MergeEntity(@PrimaryKey val droppedId: String, val keptId: String, val record: String)

/** Rule 15: two entries the owner called different works. */
@Entity(
  tableName = "different_works",
  primaryKeys = ["tracker", "remoteId", "otherTracker", "otherRemoteId"],
)
data class DifferentEntity(
  val tracker: TrackerId,
  val remoteId: String,
  val otherTracker: TrackerId,
  val otherRemoteId: String,
)

@Dao
interface HakoDao {
  @Query("SELECT * FROM items") suspend fun items(): List<ItemEntity>

  @Query("SELECT * FROM links") suspend fun links(): List<LinkEntity>

  @Query("SELECT * FROM owed_writes") suspend fun owedWrites(): List<OwedWriteEntity>

  @Query("SELECT * FROM sign_in_state") suspend fun signInState(): List<SignInEntity>

  /** AC-22: the entries the owner still has to answer for. */
  @Query("SELECT * FROM inbox WHERE ignored = 0 ORDER BY tracker, remoteId")
  suspend fun openInbox(): List<InboxEntity>

  /**
   * AC-53: the inbox as a backup carries it — ignored entries too, so a restored device does not
   * offer again an entry its owner already answered.
   */
  @Query("SELECT * FROM inbox ORDER BY tracker, remoteId") suspend fun inbox(): List<InboxEntity>

  @Query("SELECT remoteId FROM inbox WHERE tracker = :tracker")
  suspend fun inboxIds(tracker: TrackerId): List<String>

  /** Rule 14's guard 3: the ids this tracker's inbox rows carry marked ignored. */
  @Query("SELECT remoteId FROM inbox WHERE tracker = :tracker AND ignored = 1")
  suspend fun ignoredInboxIds(tracker: TrackerId): List<String>

  @Query("SELECT * FROM inbox WHERE ignored = 0 ORDER BY tracker, remoteId")
  fun observeInbox(): Flow<List<InboxEntity>>

  /**
   * AC-74's atomic library snapshot (#1): every item with its links and their owed writes, read in
   * **one** SQL statement — statement-level atomicity gives every observer the post-commit state
   * whole, exactly as the `@Transaction` relation query this replaces once did, without opening
   * one: Room wraps a `@Transaction` flow query in a write-mode transaction (begin immediate),
   * which waits behind the writer connection a pull holds (the pullstall report of 2026-12-20:
   * `unable to grant a connection … flags 0x2 for 60.003 seconds`), starving Home and Collection
   * into drawing zero. A plain read needs no writer, so the screens' first emission is granted
   * while a pull runs; Room re-emits it when any table the statement joins changes, and the
   * emission is the post-commit state whole.
   */
  @Query(
    "SELECT items.*, " +
      "links.itemId AS link_itemId, links.tracker AS link_tracker, " +
      "links.remoteId AS link_remoteId, links.`offset` AS link_offset, " +
      "links.missing AS link_missing, " +
      "links.confirmed_remoteId AS link_confirmed_remoteId, " +
      "links.confirmed_status AS link_confirmed_status, " +
      "links.confirmed_progress AS link_confirmed_progress, " +
      "links.confirmed_updatedAt AS link_confirmed_updatedAt, " +
      "links.confirmed_title AS link_confirmed_title, " +
      "links.confirmed_coverUrl AS link_confirmed_coverUrl, " +
      "links.confirmed_titles AS link_confirmed_titles, " +
      "links.confirmed_isbn AS link_confirmed_isbn, " +
      "links.confirmed_total AS link_confirmed_total, " +
      "links.confirmed_releaseDate AS link_confirmed_releaseDate, " +
      "owed.itemId AS owed_itemId, owed.tracker AS owed_tracker, " +
      "owed.status AS owed_status, owed.progress AS owed_progress, " +
      "owed.exact AS owed_exact, owed.attempts AS owed_attempts, " +
      "owed.dueAt AS owed_dueAt, owed.failure AS owed_failure " +
      "FROM items " +
      "LEFT JOIN links ON links.itemId = items.id " +
      "LEFT JOIN owed_writes AS owed ON owed.itemId = items.id AND owed.tracker = links.tracker " +
      // The plain table reads answered in insertion order, and the model's links keep the order
      // they were confirmed in — the rowid keeps that order under the join.
      "ORDER BY items.rowid, links.rowid",
  )
  fun observeItemsWithRelations(): Flow<List<ItemRelationRow>>

  @Insert suspend fun insertInbox(entries: List<InboxEntity>)

  @Query("DELETE FROM inbox WHERE tracker = :tracker AND remoteId = :remoteId")
  suspend fun forgetInbox(tracker: TrackerId, remoteId: String)

  /** AC-22: ignoring keeps the row, so a later pull recognises it and leaves it alone. */
  @Query("UPDATE inbox SET ignored = 1 WHERE tracker = :tracker AND remoteId = :remoteId")
  suspend fun markInboxIgnored(tracker: TrackerId, remoteId: String)

  /** The list's source of truth: every write lands here and Room pushes the new list out. */
  @Query("SELECT * FROM items") fun observeItems(): Flow<List<ItemEntity>>

  @Query("SELECT * FROM links") fun observeLinks(): Flow<List<LinkEntity>>

  @Query("SELECT * FROM owed_writes") fun observeOwedWrites(): Flow<List<OwedWriteEntity>>

  @Query("SELECT * FROM sign_in_state") fun observeSignInState(): Flow<List<SignInEntity>>

  @Insert suspend fun insertItems(items: List<ItemEntity>)

  @Insert suspend fun insertLinks(links: List<LinkEntity>)

  @Insert suspend fun insertOwedWrites(owedWrites: List<OwedWriteEntity>)

  @Insert suspend fun insertSignInState(signInState: List<SignInEntity>)

  /**
   * The pullstall report of 2026-12-20: a pull's write must be proportional to what changed, so
   * [save] upserts only new and changed rows through these, never the whole tables.
   */
  @Upsert suspend fun upsertItems(items: List<ItemEntity>)

  @Upsert suspend fun upsertLinks(links: List<LinkEntity>)

  @Upsert suspend fun upsertOwedWrites(owedWrites: List<OwedWriteEntity>)

  @Upsert suspend fun upsertSignInState(signInState: List<SignInEntity>)

  @Query("DELETE FROM items WHERE id = :id") suspend fun deleteItem(id: String)

  @Query("DELETE FROM links WHERE itemId = :itemId AND tracker = :tracker")
  suspend fun deleteLink(itemId: String, tracker: TrackerId)

  @Query("DELETE FROM owed_writes WHERE itemId = :itemId AND tracker = :tracker")
  suspend fun deleteOwedWrite(itemId: String, tracker: TrackerId)

  @Query("DELETE FROM sign_in_state WHERE tracker = :tracker")
  suspend fun deleteSignInState(tracker: TrackerId)

  /** Rule 13: activity rows are appended, never updated. */
  @Insert suspend fun insertActivityLog(events: List<ActivityEventEntity>)

  /** AC-67: the whole log, oldest first, which a backup and the Stats screens read. */
  @Query("SELECT * FROM activity_log ORDER BY timestamp, id")
  suspend fun activityLog(): List<ActivityEventEntity>

  /** AC-71's Recent log: the whole log newest first, as a Room flow every append reaches. */
  @Query("SELECT * FROM activity_log ORDER BY timestamp DESC, id DESC")
  fun observeActivityLog(): Flow<List<ActivityEventEntity>>

  /** AC-63's Detail slice: one item's rows, newest first. */
  @Query("SELECT * FROM activity_log WHERE itemId = :itemId ORDER BY timestamp DESC, id DESC")
  fun observeItemActivity(itemId: String): Flow<List<ActivityEventEntity>>

  /** Rule 13's Undo: the item's most recent `LOCAL` row, which is the transient one. */
  @Query(
    "SELECT * FROM activity_log WHERE itemId = :itemId AND source = 'LOCAL' " +
      "ORDER BY timestamp DESC, id DESC LIMIT 1",
  )
  suspend fun latestLocalActivity(itemId: String): ActivityEventEntity?

  /** AC-58's backfill: the items the owner has edited — rule 13's `LOCAL` and `CORRECTION` rows. */
  @Query("SELECT DISTINCT itemId FROM activity_log WHERE source IN ('LOCAL', 'CORRECTION')")
  suspend fun locallyEditedItemIds(): List<String>

  /**
   * AC-58's backfill's one write: the app-owned last-update time moves beside the save, the way a
   * title does — `save` itself only ever moves the stored `updatedAt` forward, and the backfill's
   * repairs mostly move it back off an import instant, which only a direct write can do.
   */
  @Query("UPDATE items SET updatedAt = :updatedAt WHERE id = :itemId")
  suspend fun setItemUpdatedAt(itemId: String, updatedAt: Instant)

  /** Rule 13's Undo: the transient row leaves, its older neighbours stay. */
  @Query("DELETE FROM activity_log WHERE id = :id") suspend fun deleteActivityLog(id: Long)

  /** AC-75: a restore replaces the log with the file's, so every row goes first. */
  @Query("DELETE FROM activity_log") suspend fun clearActivityLog()

  /** Rule 15: a merged item's history follows it. */
  @Query("UPDATE activity_log SET itemId = :toId WHERE itemId = :fromId")
  suspend fun moveActivity(fromId: String, toId: String)

  /** Rule 15's split: only the rows the merge moved go back. */
  @Query("UPDATE activity_log SET itemId = :toId WHERE itemId = :fromId AND timestamp = :timestamp")
  suspend fun moveActivityAt(fromId: String, toId: String, timestamp: Instant)

  @Query("SELECT * FROM merges ORDER BY rowid") suspend fun merges(): List<MergeEntity>

  @Query("SELECT * FROM merges WHERE keptId = :keptId ORDER BY rowid DESC LIMIT 1")
  suspend fun lastMerge(keptId: String): MergeEntity?

  @Query("SELECT COUNT(*) FROM merges WHERE keptId = :keptId")
  fun observeMergeCount(keptId: String): Flow<Int>

  @Upsert suspend fun upsertMerges(merges: List<MergeEntity>)

  @Query("DELETE FROM merges WHERE droppedId = :droppedId")
  suspend fun deleteMerge(droppedId: String)

  @Query("DELETE FROM merges") suspend fun clearMerges()

  @Query("SELECT * FROM different_works") suspend fun different(): List<DifferentEntity>

  @Query("SELECT * FROM different_works") fun observeDifferent(): Flow<List<DifferentEntity>>

  @Upsert suspend fun upsertDifferent(different: List<DifferentEntity>)

  @Query("DELETE FROM different_works") suspend fun clearDifferent()

  @Query("DELETE FROM owed_writes") suspend fun clearOwedWrites()

  @Query("DELETE FROM links") suspend fun clearLinks()

  @Query("DELETE FROM items") suspend fun clearItems()

  @Query("DELETE FROM sign_in_state") suspend fun clearSignInState()

  /** AC-54: a restore replaces the inbox with the file's, so every row goes first. */
  @Query("DELETE FROM inbox") suspend fun clearInbox()

  /** AC-9: the title is written once, when the item is added; the engine never carries it. */
  @Query("UPDATE items SET title = :title WHERE id = :itemId")
  suspend fun setTitle(itemId: String, title: String?)

  /**
   * AC-58: an add's own cover and names are app data beside the engine's state, written once like
   * [setTitle]; the engine never carries them, and [save] preserves what this writes (AC-74). The
   * caller merges: a repeat add's absent value must not blank what is stored.
   */
  @Query("UPDATE items SET coverUrl = :coverUrl, titles = :titles WHERE id = :itemId")
  suspend fun setItemDisplayData(itemId: String, coverUrl: String?, titles: Titles?)

  /**
   * Saves one whole [SyncState], writing only what changed. The caller owns the surrounding
   * transaction.
   *
   * The write is proportional to the change (the pullstall report of 2026-12-20: a pull that
   * changed nothing once cleared and rewrote every table — ~1200 rows on the owner's phone — inside
   * the transaction the screens read behind): new and changed rows are upserted, rows the state
   * dropped are deleted, and nothing else is touched. [ItemEntity.title], [ItemEntity.coverUrl],
   * [ItemEntity.titles], [ItemEntity.isbn] and [ItemEntity.updatedAt] are app-owned columns the
   * engine's state cannot carry: they are read back from the stored rows and kept — `updatedAt` is
   * the one the state can *advance*: the state's value (which `SyncEngine` stamps on a change,
   * AC-58, and on a Rule 14 hydration from the linked entries' newest time) wins whenever it is
   * newer than the stored row's, never below it — so a link's stamp survives a save whose status
   * and progress did not change, and nothing moves backwards.
   */
  @Transaction
  suspend fun save(state: SyncState) {
    val storedItems = items().associateBy { it.id }
    val storedLinks = links().associateBy { it.itemId to it.tracker }
    val storedOwed = owedWrites().associateBy { it.itemId to it.tracker }
    val storedSignIn = signInState().associateBy { it.tracker }
    val itemIds = mutableSetOf<String>()
    val nextItems =
      state.items.map { item ->
        itemIds += item.id
        val before = storedItems[item.id]
        ItemEntity(
          id = item.id,
          title = before?.title,
          kind = item.kind,
          status = item.status,
          progress = item.progress,
          total = item.total,
          statusChangedAt = item.statusChangedAt,
          coverUrl = before?.coverUrl,
          titles = before?.titles,
          isbn = item.isbn ?: before?.isbn,
          updatedAt =
            if (before == null) item.updatedAt else maxOf(item.updatedAt, before.updatedAt),
        )
      }
    // A removed item's links and owed writes go with it (the foreign keys cascade), so the item
    // deletes run first and the link diffs below see only parents the state still holds.
    val nextLinks =
      state.items.flatMap { item ->
        item.links.map { link ->
          LinkEntity(
            item.id,
            link.tracker,
            link.remoteId,
            link.offset,
            link.missing,
            link.confirmed?.keepingKnownReleaseDateOf(
              storedLinks[item.id to link.tracker],
              link.remoteId,
            ),
          )
        }
      }
    val nextOwed =
      state.items.flatMap { item ->
        item.links.mapNotNull { link ->
          link.owed?.let { owed ->
            OwedWriteEntity(
              itemId = item.id,
              tracker = link.tracker,
              status = owed.status,
              progress = owed.progress,
              exact = owed.exact,
              attempts = owed.attempts,
              dueAt = owed.dueAt,
              failure = owed.failure,
            )
          }
        }
      }
    val nextSignIn = state.signedOut.map { SignInEntity(it, signedOut = true) }

    upsertItems(nextItems.filter { it != storedItems[it.id] })
    upsertLinks(nextLinks.filter { it != storedLinks[it.itemId to it.tracker] })
    upsertOwedWrites(nextOwed.filter { it != storedOwed[it.itemId to it.tracker] })
    upsertSignInState(nextSignIn.filter { it != storedSignIn[it.tracker] })

    for (id in storedItems.keys - itemIds) deleteItem(id)
    for (key in storedLinks.keys - nextLinks.map { it.itemId to it.tracker }.toSet()) {
      deleteLink(key.first, key.second)
    }
    for (key in storedOwed.keys - nextOwed.map { it.itemId to it.tracker }.toSet()) {
      deleteOwedWrite(key.first, key.second)
    }
    for (tracker in storedSignIn.keys - state.signedOut.toSet()) deleteSignInState(tracker)
  }
}

object HakoMigrations {
  /** v2 adds the app-owned display title; every other column is unchanged. */
  val MIGRATION_1_2: Migration =
    object : Migration(1, 2) {
      override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE items ADD COLUMN title TEXT")
      }
    }

  /** v3 adds AC-22's inbox. No existing table changes, so nothing is copied. */
  val MIGRATION_2_3: Migration =
    object : Migration(2, 3) {
      override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
          "CREATE TABLE IF NOT EXISTS `inbox` (" +
            "`tracker` TEXT NOT NULL, " +
            "`remoteId` TEXT NOT NULL, " +
            "`title` TEXT NOT NULL, " +
            "`kind` TEXT NOT NULL, " +
            "`status` TEXT NOT NULL, " +
            "`progress` INTEGER, " +
            "`updatedAt` INTEGER NOT NULL, " +
            "`ignored` INTEGER NOT NULL, " +
            "PRIMARY KEY(`tracker`, `remoteId`))",
        )
      }
    }

  /**
   * v4 gives a link's confirmed entry the title a tracker reported beside it, so an item's link
   * still has its name after the app restarts. Existing links keep a null title, which is what the
   * `RemoteEntry.title` default says.
   */
  val MIGRATION_3_4: Migration =
    object : Migration(3, 4) {
      override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE links ADD COLUMN confirmed_title TEXT")
      }
    }

  /**
   * v5 gives a link's confirmed entry the cover a tracker showed and the entry's names per language
   * (AC-26). Existing links keep no cover and no titles, which is what the `RemoteEntry` defaults
   * say, and no rule reads either.
   */
  val MIGRATION_4_5: Migration =
    object : Migration(4, 5) {
      override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE links ADD COLUMN confirmed_coverUrl TEXT")
        connection.execSQL("ALTER TABLE links ADD COLUMN confirmed_titles TEXT")
      }
    }

  /**
   * v6 makes an item local-first (AC-58, AC-74): the app-owned cover, names, ISBN and last edit
   * move onto `items` (backfilled from the links' confirmed entries and `statusChangedAt`, so a
   * v0.2 library displays exactly as it did), a link's confirmed entry carries the ISBN and total
   * Rule 14's guards read, the inbox row carries its cover and names, and Rule 13's `activity_log`
   * arrives empty. No row is rewritten or dropped: every `ALTER` keeps the rows it has.
   */
  val MIGRATION_5_6: Migration =
    object : Migration(5, 6) {
      override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE items ADD COLUMN coverUrl TEXT")
        connection.execSQL("ALTER TABLE items ADD COLUMN titles TEXT")
        connection.execSQL("ALTER TABLE items ADD COLUMN isbn TEXT")
        // The column is NOT NULL, so SQLite needs a default before the rows are rewritten; the
        // backfill that follows replaces it with each item's own `statusChangedAt`.
        connection.execSQL("ALTER TABLE items ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
        // AC-58: the cover comes from the item's links, first in the Library's display order
        // (Bangumi, AniList, Hardcover) that a v0.2 grid read it in, and the last edit from
        // `statusChangedAt`, which was the only clock the old schema kept.
        connection.execSQL(
          "UPDATE items SET " +
            "coverUrl = (SELECT l.confirmed_coverUrl FROM links l " +
            "WHERE l.itemId = items.id AND l.confirmed_coverUrl IS NOT NULL " +
            "ORDER BY CASE l.tracker WHEN 'BANGUMI' THEN 0 WHEN 'ANILIST' THEN 1 ELSE 2 END LIMIT 1), " +
            "updatedAt = statusChangedAt",
        )
        // AC-58: the names merge the way v0.2's `Library.titles` read them — field by field
        // across the links in display order, the first non-empty field per name winning. One
        // whole blob would lose names: an empty `Titles()` encodes as the *non-NULL* `'|||'`,
        // which would shadow a link that carries names, and a blob with only the original name
        // would drop the romaji and english another link confirmed. That merge over the
        // `|`-encoded blobs is unreadable in SQL, so it is one pass in Kotlin through the same
        // [HakoConverters] the column reads and writes with.
        val titleBlobs =
          connection
            .prepare(
              "SELECT itemId, confirmed_titles FROM links WHERE confirmed_titles IS NOT NULL " +
                "ORDER BY itemId, CASE tracker WHEN 'BANGUMI' THEN 0 WHEN 'ANILIST' THEN 1 ELSE 2 END",
            )
            .use { read ->
              buildList {
                while (read.step()) add(read.getText(0) to read.getText(1))
              }
            }
        for ((itemId, blobs) in titleBlobs.groupBy({ it.first }, { it.second })) {
          val confirmed = blobs.map(HakoConverters::titlesOf)
          val merged =
            Titles(
              original = confirmed.firstNotNullOfOrNull { it.original },
              localized = confirmed.firstNotNullOfOrNull { it.localized },
              romaji = confirmed.firstNotNullOfOrNull { it.romaji },
              english = confirmed.firstNotNullOfOrNull { it.english },
            )
          if (merged != Titles()) {
            connection.prepare("UPDATE items SET titles = ? WHERE id = ?").use { write ->
              write.bindText(1, HakoConverters.titlesTo(merged))
              write.bindText(2, itemId)
              write.step()
            }
          }
        }
        // AC-69 and AC-75: an inbox row keeps the cover and names its pull read, so triage can
        // show them; rows already stored keep them empty, exactly as the v5 columns start.
        connection.execSQL("ALTER TABLE inbox ADD COLUMN coverUrl TEXT")
        connection.execSQL("ALTER TABLE inbox ADD COLUMN titles TEXT")
        // Slice 2's `RemoteEntry.isbn` and `RemoteEntry.total`, which Rule 14's guards 4 read:
        // existing confirmations carry neither, which the nullable columns say.
        connection.execSQL("ALTER TABLE links ADD COLUMN confirmed_isbn TEXT")
        connection.execSQL("ALTER TABLE links ADD COLUMN confirmed_total INTEGER")
        // Rule 13's append-only log (AC-67), created empty: history starts at the upgrade.
        connection.execSQL(
          "CREATE TABLE IF NOT EXISTS `activity_log` (" +
            "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`timestamp` INTEGER NOT NULL, " +
            "`itemId` TEXT NOT NULL, " +
            "`itemTitles` TEXT NOT NULL, " +
            "`kind` TEXT NOT NULL, " +
            "`source` TEXT NOT NULL, " +
            "`previousStatus` TEXT NOT NULL, " +
            "`previousProgress` INTEGER NOT NULL, " +
            "`newStatus` TEXT NOT NULL, " +
            "`newProgress` INTEGER NOT NULL, " +
            "`delta` INTEGER NOT NULL)",
        )
      }
    }

  /**
   * v7 gives Rule 13's rows the stored display title rule 13's text always promised beside the
   * names (AC-67): a row snapshots `title` too, so it still names a removed item whose titles the
   * action never learned — the owner's 02:00 add read *(untitled)* once the item was gone. Existing
   * rows arrive with it empty, exactly as the column starts; their `itemTitles` snapshots stay
   * untouched.
   */
  val MIGRATION_6_7: Migration =
    object : Migration(6, 7) {
      override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE activity_log ADD COLUMN itemTitle TEXT")
      }
    }

  /** v8: rule 15's merge records and the pairs the owner called different. */
  val MIGRATION_7_8: Migration =
    object : Migration(7, 8) {
      override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
          "CREATE TABLE IF NOT EXISTS `merges` (`droppedId` TEXT NOT NULL, " +
            "`keptId` TEXT NOT NULL, `record` TEXT NOT NULL, PRIMARY KEY(`droppedId`))",
        )
        connection.execSQL(
          "CREATE TABLE IF NOT EXISTS `different_works` (`tracker` TEXT NOT NULL, " +
            "`remoteId` TEXT NOT NULL, `otherTracker` TEXT NOT NULL, " +
            "`otherRemoteId` TEXT NOT NULL, " +
            "PRIMARY KEY(`tracker`, `remoteId`, `otherTracker`, `otherRemoteId`))",
        )
      }
    }

  /**
   * v9: AC-95 gives a link's confirmed entry the work's release date. Existing links keep a null
   * date (the `RemoteEntry.releaseDate` default), no existing value changes, and nothing syncs it.
   */
  val MIGRATION_8_9: Migration =
    object : Migration(8, 9) {
      override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE links ADD COLUMN confirmed_releaseDate TEXT")
      }
    }

  /** Every migration an existing install may need, oldest first. */
  val ALL: List<Migration> =
    listOf(
      MIGRATION_1_2,
      MIGRATION_2_3,
      MIGRATION_3_4,
      MIGRATION_4_5,
      MIGRATION_5_6,
      MIGRATION_6_7,
      MIGRATION_7_8,
      MIGRATION_8_9,
    )
}

@Database(
  entities =
    [
      ItemEntity::class,
      LinkEntity::class,
      OwedWriteEntity::class,
      SignInEntity::class,
      InboxEntity::class,
      ActivityEventEntity::class,
      MergeEntity::class,
      DifferentEntity::class,
    ],
  version = 9,
)
@ColumnTypeConverters(HakoConverters::class)
abstract class HakoDatabase : RoomDatabase() {
  abstract fun hakoDao(): HakoDao
}

/**
 * AC-74's #1: one row of the joined statement the screens read — the item, one link, that link's
 * owed write. An item with N links is N rows; one with none is a single row whose link and owed
 * write are null, and grouping by the item's id rebuilds the model whole.
 *
 * The link part is a plain [LinkRow] rather than an embedded [LinkEntity]: a LEFT JOIN makes Room
 * read every joined column as nullable, and [LinkEntity]'s embedded [RemoteEntry] carries non-null
 * status and time fields the query cannot promise — so the row carries the columns at their stored
 * nullability and [LinkRow.toLink] rebuilds the model, the same round-trip [rowsToSyncState] runs
 * on the plain table reads.
 */
data class ItemRelationRow(
  @Embedded val item: ItemEntity,
  @Embedded(prefix = "link_") val link: LinkRow?,
  @Embedded(prefix = "owed_") val owed: OwedWriteEntity?,
)

/** One joined link's columns at their stored nullability, back to a [Link] with its owed write. */
data class LinkRow(
  @ColumnInfo(name = "itemId") val itemId: String,
  @ColumnInfo(name = "tracker") val tracker: TrackerId,
  @ColumnInfo(name = "remoteId") val remoteId: String?,
  @ColumnInfo(name = "offset") val offset: Int?,
  @ColumnInfo(name = "missing") val missing: Boolean?,
  @ColumnInfo(name = "confirmed_remoteId") val confirmedRemoteId: String?,
  @ColumnInfo(name = "confirmed_status") val confirmedStatus: Status?,
  @ColumnInfo(name = "confirmed_progress") val confirmedProgress: Int?,
  @ColumnInfo(name = "confirmed_updatedAt") val confirmedUpdatedAt: Instant?,
  @ColumnInfo(name = "confirmed_title") val confirmedTitle: String?,
  @ColumnInfo(name = "confirmed_coverUrl") val confirmedCoverUrl: String?,
  @ColumnInfo(name = "confirmed_titles") val confirmedTitles: Titles?,
  @ColumnInfo(name = "confirmed_isbn") val confirmedIsbn: String?,
  @ColumnInfo(name = "confirmed_total") val confirmedTotal: Int?,
  @ColumnInfo(name = "confirmed_releaseDate") val confirmedReleaseDate: ReleaseDate?,
) {
  /** The link as the model holds it, owed write beside it; the confirmation whole or absent. */
  fun toLink(owed: OwedWrite?): Link? {
    val remoteId = remoteId ?: return null
    val offset = offset ?: return null
    val missing = missing ?: return null
    return Link(
      tracker = tracker,
      remoteId = remoteId,
      offset = offset,
      missing = missing,
      owed = owed,
      confirmed =
        confirmedRemoteId?.let { id ->
          RemoteEntry(
            remoteId = id,
            status =
              requireNotNull(confirmedStatus) { "link $itemId/$tracker confirmed no status" },
            progress = confirmedProgress,
            updatedAt =
              requireNotNull(confirmedUpdatedAt) { "link $itemId/$tracker confirmed no time" },
            title = confirmedTitle,
            coverUrl = confirmedCoverUrl,
            titles = confirmedTitles ?: Titles(),
            isbn = confirmedIsbn,
            total = confirmedTotal,
            releaseDate = confirmedReleaseDate,
          )
        },
    )
  }
}

/** The joined rows back to the model: one [Item] per id, each link carrying its owed write. */
fun List<ItemRelationRow>.toItems(): List<Item> = groupBy {
  it.item.id
}
  .map { (_, rows) ->
    rows.first().item.toModel(rows.mapNotNull { row -> row.link?.toLink(row.owed?.toModel()) })
  }

private fun ItemEntity.toModel(links: List<Link>): Item =
  Item(
    id = id,
    kind = kind,
    status = status,
    progress = progress,
    total = total,
    statusChangedAt = statusChangedAt,
    links = links,
    coverUrl = coverUrl,
    titles = titles ?: Titles(),
    isbn = isbn,
    updatedAt = updatedAt,
  )

/** Rule 13: one [ActivityEvent] as Room stores it — the snapshots copied, nothing recomputed. */
fun ActivityEvent.row(): ActivityEventEntity =
  ActivityEventEntity(
    timestamp = timestamp,
    itemId = itemId,
    itemTitles = itemTitles,
    itemTitle = itemTitle,
    kind = kind,
    source = source,
    previousStatus = previousStatus,
    previousProgress = previousProgress,
    newStatus = newStatus,
    newProgress = newProgress,
    delta = delta,
  )

/** ... and back, as Stats and the Recent log read it. */
fun ActivityEventEntity.toModel(): ActivityEvent =
  ActivityEvent(
    timestamp = timestamp,
    itemId = itemId,
    itemTitles = itemTitles,
    itemTitle = itemTitle,
    kind = kind,
    source = source,
    previousStatus = previousStatus,
    previousProgress = previousProgress,
    newStatus = newStatus,
    newProgress = newProgress,
    delta = delta,
  )

/** One [LinkEntity] back to the model, with its owed write and confirmation. */
fun LinkEntity.toModel(owed: OwedWrite?): Link =
  Link(
    tracker = tracker,
    remoteId = remoteId,
    offset = offset,
    confirmed = confirmed,
    owed = owed,
    missing = missing,
  )

fun OwedWriteEntity.toModel(): OwedWrite =
  OwedWrite(
    status = status,
    progress = progress,
    exact = exact,
    attempts = attempts,
    dueAt = dueAt,
    failure = failure,
  )

/** The stored rows as one [SyncState]; the inverse of [HakoDao.save]. */
fun rowsToSyncState(
  items: List<ItemEntity>,
  links: List<LinkEntity>,
  owedWrites: List<OwedWriteEntity>,
  signInState: List<SignInEntity>,
): SyncState {
  val owedByLink = owedWrites.associateBy { it.itemId to it.tracker }
  val linksByItem = links.groupBy { it.itemId }
  return SyncState(
    items =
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
          coverUrl = item.coverUrl,
          titles = item.titles ?: Titles(),
          isbn = item.isbn,
          updatedAt = item.updatedAt,
        )
      },
    signedOut = signInState.filter { it.signedOut }.map { it.tracker }.toSet(),
  )
}
