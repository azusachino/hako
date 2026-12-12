package com.azusachino.hako.settings.backup.auto

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.time.Instant
import java.time.format.DateTimeParseException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * AC-55: how the last automatic backup ended — the time it wrote a file, or the reason it could
 * not. One result at a time, because the Backup row states one line: a failure replaces the time
 * rather than sitting beside it, since a folder whose permission was lost is a fact about the
 * folder, not a past success.
 */
data class AutoBackupResult(val succeededAt: Instant? = null, val failure: String? = null)

/**
 * AC-55: where the last result lives, read by the Backup row and written by the worker.
 *
 * The result is app-private state rather than a preference, so it is its own DataStore file rather
 * than a key in [com.azusachino.hako.settings.Settings]: a run's outcome is not a setting the owner
 * chooses, it must not join the settings a backup file carries (AC-52's `data.settings`), and a
 * second preference there would be a change to that file's contents for no benefit. Sources:
 * <https://developer.android.com/topic/libraries/architecture/datastore> for the store and
 * <https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work>
 * for a worker writing its outcome back to app-private storage.
 */
interface AutoBackupResultStore {
  /** AC-55: the last run's outcome, read as a `Flow` so the row follows a run without a restart. */
  val result: Flow<AutoBackupResult>

  /** AC-55: a run wrote its file at [at]. */
  suspend fun recordSuccess(at: Instant)

  /** AC-55: a run failed, and this is the line the Backup row shows as its reason. */
  suspend fun recordFailure(reason: String)
}

/** [AutoBackupResultStore] over its own Preferences DataStore. */
class PreferencesAutoBackupResultStore(private val dataStore: DataStore<Preferences>) :
  AutoBackupResultStore {
  override val result: Flow<AutoBackupResult> = dataStore.data.map(::toResult)

  override suspend fun recordSuccess(at: Instant) {
    dataStore.edit { preferences ->
      preferences[SUCCEEDED_AT] = at.toString()
      preferences.remove(FAILURE)
    }
  }

  override suspend fun recordFailure(reason: String) {
    dataStore.edit { preferences ->
      preferences[FAILURE] = reason
      preferences.remove(SUCCEEDED_AT)
    }
  }

  /**
   * The stored pair as the model. A time this build cannot parse is dropped rather than thrown: a
   * file written by a later build must not crash the screen that reads it.
   */
  private fun toResult(preferences: Preferences): AutoBackupResult =
    AutoBackupResult(
      succeededAt =
        preferences[SUCCEEDED_AT]?.let { stored ->
          try {
            Instant.parse(stored)
          } catch (e: DateTimeParseException) {
            null
          }
        },
      failure = preferences[FAILURE]?.takeIf { it.isNotBlank() },
    )

  private companion object {
    val SUCCEEDED_AT = stringPreferencesKey("autoBackup.succeededAt")
    val FAILURE = stringPreferencesKey("autoBackup.failure")
  }
}

/**
 * AC-55: the automatic backup's own tiny file, separate from the settings' (`settings`), so the
 * settings document a backup carries has no run outcome in it.
 */
val Context.autoBackupDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "auto-backup")
