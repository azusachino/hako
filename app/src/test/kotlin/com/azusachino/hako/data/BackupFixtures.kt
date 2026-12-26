package com.azusachino.hako.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.backup.BackupActivityEvent
import com.azusachino.hako.core.backup.BackupData
import com.azusachino.hako.core.backup.BackupDocument
import com.azusachino.hako.core.backup.BackupEntry
import com.azusachino.hako.core.backup.BackupFailure
import com.azusachino.hako.core.backup.BackupInboxEntry
import com.azusachino.hako.core.backup.BackupItem
import com.azusachino.hako.core.backup.BackupLink
import com.azusachino.hako.core.backup.BackupOwedWrite
import com.azusachino.hako.core.backup.BackupTitles
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.ReleaseDate
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.settings.PreferencesSettingsStore
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * A real Preferences DataStore over a file in this test's own folder, so a test can read the raw
 * preference names back beside the model — which is what a "the file carries no key this build does
 * not know" assertion needs. It is the `SettingsStore` the app uses, not a stand-in, so nothing
 * about the mapping is simulated. Source:
 * <https://developer.android.com/topic/libraries/architecture/datastore>.
 */
class BackupTestSettings(private val file: File) : SettingsStore, AutoCloseable {
  private val scope = CoroutineScope(Dispatchers.IO + Job())
  private val dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
  private val store = PreferencesSettingsStore(dataStore)

  override val settings: Flow<Settings> = store.settings

  override suspend fun update(transform: (Settings) -> Settings) = store.update(transform)

  /** The preference names this file actually holds, which is what the store may write. */
  suspend fun storedNames(): Set<String> =
    dataStore.data.first().asMap().keys.map { it.name }.toSet()

  override fun close() {
    scope.coroutineContext[Job]!!.let { job ->
      job.cancel()
      runBlocking { job.join() }
    }
  }
}

/**
 * AC-52: one document whose five sections all hold a row, so a round trip through Room is checked
 * on everything a file carries rather than on an empty library. The values are placeholders: no
 * token, account name or other personal data appears here.
 */
fun backupDocument(
  createdAt: Instant = NOW,
  settings: Map<String, String> = emptyMap(),
  items: List<BackupItem> = backupItems(),
  links: List<BackupLink> = backupLinks(),
  outbox: List<BackupOwedWrite> = backupOutbox(),
  inbox: List<BackupInboxEntry> = backupInbox(),
  activityLog: List<BackupActivityEvent> = backupActivityLog(),
): BackupDocument =
  BackupDocument(
    createdAt = createdAt,
    data =
      BackupData(
        items = items,
        links = links,
        outbox = outbox,
        inbox = inbox,
        activityLog = activityLog,
        settings = settings,
      ),
  )

/**
 * Two items: one anime carrying a title and the v6 app-owned fields, and one book carrying none.
 */
fun backupItems(): List<BackupItem> =
  listOf(
    BackupItem(
      id = ANIME_ID,
      title = "First Work",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      progress = 3,
      total = 12,
      statusChangedAt = NOW,
      // AC-75: the v6 fields travel: the cover, the names per language, the last edit.
      coverUrl = "https://example.test/cover.jpg",
      titles = BackupTitles(original = "Original Name", english = "English Name"),
      updatedAt = NOW.plusSeconds(600),
      isbn = "9780000000002",
    ),
    BackupItem(
      id = BOOK_ID,
      title = null,
      kind = Kind.BOOK,
      status = Status.PLANNING,
      progress = 0,
      total = 300,
      statusChangedAt = NOW,
    ),
  )

/** The anime's one link, with the entry its tracker last confirmed and its cover and names. */
fun backupLinks(): List<BackupLink> =
  listOf(
    BackupLink(
      itemId = ANIME_ID,
      tracker = TrackerId.BANGUMI,
      remoteId = "9001",
      offset = 2,
      missing = false,
      confirmed =
        BackupEntry(
          remoteId = "9001",
          status = Status.CURRENT,
          progress = 3,
          updatedAt = NOW,
          title = "First Work",
          coverUrl = "https://example.test/cover.jpg",
          titles =
            BackupTitles(
              original = "Original Name",
              localized = "Localized Name",
              romaji = "Romaji Name",
              english = "English Name",
            ),
          isbn = "9780000000002",
          total = 12,
          // AC-95: the release date travels in the backup.
          releaseDate = ReleaseDate(2020, 4, 2),
        ),
    ),
  )

/** One owed write, with rule 10's bookkeeping and a rate-limited retry delay. */
fun backupOutbox(): List<BackupOwedWrite> =
  listOf(
    BackupOwedWrite(
      itemId = ANIME_ID,
      tracker = TrackerId.BANGUMI,
      status = Status.CURRENT,
      progress = 3,
      exact = true,
      attempts = 1,
      dueAt = NOW,
      failure = BackupFailure.RateLimited(retryAfterMillis = 1_000),
    ),
  )

/** One inbox entry, which a restore must keep so the pull does not offer it again. */
fun backupInbox(): List<BackupInboxEntry> =
  listOf(
    BackupInboxEntry(
      tracker = TrackerId.ANILIST,
      remoteId = "77",
      title = "Another Work",
      kind = Kind.ANIME,
      status = Status.PLANNING,
      progress = null,
      updatedAt = NOW,
      ignored = false,
      // AC-75: the v6 cover and names travel so triage shows them on a restored device.
      coverUrl = "https://example.test/inbox.jpg",
      titles = BackupTitles(romaji = "Romaji Name"),
    ),
  )

/** Rule 13's rows as a v3 file carries them (AC-75): the snapshots, nothing recomputed. */
fun backupActivityLog(): List<BackupActivityEvent> =
  listOf(
    BackupActivityEvent(
      timestamp = NOW.plusSeconds(60),
      itemId = ANIME_ID,
      itemTitles = BackupTitles(original = "Original Name"),
      kind = Kind.ANIME,
      source = ActivitySource.LOCAL,
      previousStatus = Status.CURRENT,
      previousProgress = 2,
      newStatus = Status.CURRENT,
      newProgress = 3,
      delta = 1,
    ),
    BackupActivityEvent(
      timestamp = NOW.plusSeconds(120),
      itemId = BOOK_ID,
      itemTitles = BackupTitles(),
      kind = Kind.BOOK,
      source = ActivitySource.CORRECTION,
      previousStatus = Status.CURRENT,
      previousProgress = 10,
      newStatus = Status.CURRENT,
      newProgress = 9,
      delta = -1,
    ),
  )

const val ANIME_ID: String = "item-anime"

const val BOOK_ID: String = "item-book"
