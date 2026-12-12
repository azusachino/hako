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
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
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
)

/** Rule 10: a tracker whose token a 401 rejected, until the owner signs in again. */
@Entity(tableName = "sign_in_state")
data class SignInEntity(@PrimaryKey val tracker: TrackerId, val signedOut: Boolean)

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

  @Query("SELECT * FROM inbox WHERE ignored = 0 ORDER BY tracker, remoteId")
  fun observeInbox(): Flow<List<InboxEntity>>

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
   * Saves one whole [SyncState]. Rule 2 keeps at most one owed write per link, so replacing every
   * table keeps the write and the items consistent; the caller owns the surrounding transaction.
   */
  @Transaction
  suspend fun save(state: SyncState) {
    // AC-9: the title is app data, so the engine's state cannot carry it across this rewrite.
    val titles = items().associate { it.id to it.title }
    clearOwedWrites()
    clearLinks()
    clearItems()
    clearSignInState()
    insertItems(
      state.items.map {
        ItemEntity(
          it.id,
          titles[it.id],
          it.kind,
          it.status,
          it.progress,
          it.total,
          it.statusChangedAt,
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

  /** Every migration an existing install may need, oldest first. */
  val ALL: List<Migration> = listOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
}

@Database(
  entities =
    [
      ItemEntity::class,
      LinkEntity::class,
      OwedWriteEntity::class,
      SignInEntity::class,
      InboxEntity::class,
    ],
  version = 5,
)
@ColumnTypeConverters(HakoConverters::class)
abstract class HakoDatabase : RoomDatabase() {
  abstract fun hakoDao(): HakoDao
}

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
        )
      },
    signedOut = signInState.filter { it.signedOut }.map { it.tracker }.toSet(),
  )
}
