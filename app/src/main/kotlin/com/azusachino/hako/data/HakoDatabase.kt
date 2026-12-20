package com.azusachino.hako.data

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
import androidx.room3.Relation
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.azusachino.hako.core.activity.ActivityEvent
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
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

  /** Rule 10's failure, stored as `Case` or `Case:retryAfterMillis` or `Case:reason`. */
  @ColumnTypeConverter
  fun failureOf(value: String): TrackerFailure {
    val (case, rest) = value.split(':', limit = 2).let { it[0] to it.getOrNull(1) }
    return when (case) {
      "Transient" -> TrackerFailure.Transient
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
   * **one** `@Transaction` query, so a multi-table write cannot be observed half-applied — a
   * `combine` of three table flows emits one frame per changed table, and the frame between them
   * shows a pending write beside the stale progress. Room re-emits this flow when any table the
   * relations touch changes, and the emission is the post-commit state whole.
   */
  @Transaction
  @Query("SELECT * FROM items")
  fun observeItemsWithRelations(): Flow<List<ItemWithRelations>>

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

  /** Rule 13's Undo: the transient row leaves, its older neighbours stay. */
  @Query("DELETE FROM activity_log WHERE id = :id") suspend fun deleteActivityLog(id: Long)

  /** AC-75: a restore replaces the log with the file's, so every row goes first. */
  @Query("DELETE FROM activity_log") suspend fun clearActivityLog()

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
   * Saves one whole [SyncState]. Rule 2 keeps at most one owed write per link, so replacing every
   * table keeps the write and the items consistent; the caller owns the surrounding transaction.
   *
   * The app-owned columns — [ItemEntity.title], [ItemEntity.coverUrl], [ItemEntity.titles],
   * [ItemEntity.isbn] and [ItemEntity.updatedAt] — are read back from the stored rows and
   * rewritten: the engine's state cannot carry a display name, a cover or the names per language,
   * so preserving them here is what keeps a sync write from blanking what is on screen (AC-74).
   * `updatedAt` is the one app-owned column an edit *changes*: when the saved state's status or
   * progress differs from the stored row's, the state's value (which `SyncEngine` stamped on the
   * change, AC-58) wins, never below what was stored; when nothing changed, the stored value
   * stands.
   */
  @Transaction
  suspend fun save(state: SyncState) {
    val stored = items().associateBy { it.id }
    clearOwedWrites()
    clearLinks()
    clearItems()
    clearSignInState()
    insertItems(
      state.items.map {
        val before = stored[it.id]
        val changed =
          before != null && (before.status != it.status || before.progress != it.progress)
        ItemEntity(
          id = it.id,
          title = before?.title,
          kind = it.kind,
          status = it.status,
          progress = it.progress,
          total = it.total,
          statusChangedAt = it.statusChangedAt,
          coverUrl = before?.coverUrl,
          titles = before?.titles,
          isbn = it.isbn ?: before?.isbn,
          updatedAt =
            when {
              before == null -> it.updatedAt
              changed -> maxOf(it.updatedAt, before.updatedAt)
              else -> before.updatedAt
            },
        )
      },
    )
    insertLinks(
      state.items.flatMap { item ->
        item.links.map { link ->
          LinkEntity(
            item.id,
            link.tracker,
            link.remoteId,
            link.offset,
            link.missing,
            link.confirmed,
          )
        }
      },
    )
    insertOwedWrites(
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
      },
    )
    insertSignInState(state.signedOut.map { SignInEntity(it, signedOut = true) })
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

  /** Every migration an existing install may need, oldest first. */
  val ALL: List<Migration> =
    listOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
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
    ],
  version = 7,
)
@ColumnTypeConverters(HakoConverters::class)
abstract class HakoDatabase : RoomDatabase() {
  abstract fun hakoDao(): HakoDao
}

/**
 * AC-74's #1: one item row with its links and their owed writes, read inside one `@Transaction`, so
 * an observer never sees a pending write beside the stale progress.
 */
data class ItemWithRelations(
  @Embedded val item: ItemEntity,
  @Relation(parentColumns = ["id"], entityColumns = ["itemId"]) val links: List<LinkEntity>,
  @Relation(parentColumns = ["id"], entityColumns = ["itemId"])
  val owedWrites: List<OwedWriteEntity>,
)

/** One [ItemWithRelations] back to the model, with its owed writes and app-owned metadata. */
fun ItemWithRelations.toItem(): Item {
  val owedByLink = owedWrites.associateBy { it.tracker }
  return item.toModel(links.map { it.toModel(owedByLink[it.tracker]?.toModel()) })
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
