package com.azusachino.hako.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.azusachino.hako.core.model.TrackerId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * AC-46: the one door to the settings file. A screen or the Library reads [settings] as a `Flow`,
 * so a write reaches a running composition without a restart, and writes through [update] rather
 * than replacing the whole model, so two sections cannot undo each other's keys.
 */
interface SettingsStore {
  /** AC-44 to AC-55: every key, each at its default until the owner changes it. */
  val settings: Flow<Settings>

  /**
   * AC-45 and AC-47: one transactional read-modify-write. The transform sees the stored model, so a
   * key nobody touched keeps its value and an empty file still writes every key.
   */
  suspend fun update(transform: (Settings) -> Settings)
}

/**
 * [SettingsStore] over a Preferences DataStore
 * (`docs/decisions/0004-settings-appearance-and-backup.md`). A Preferences DataStore needs no
 * schema and no Room version, which is what keeps the settings out of the library's migrations.
 * Source: <https://developer.android.com/topic/libraries/architecture/datastore>.
 */
class PreferencesSettingsStore(private val dataStore: DataStore<Preferences>) : SettingsStore {
  override val settings: Flow<Settings> = dataStore.data.map { it.toSettings() }

  override suspend fun update(transform: (Settings) -> Settings) {
    dataStore.edit { preferences -> preferences.toSettings().let(transform).writeTo(preferences) }
  }
}

/**
 * AC-46: the app's settings file, created once at the top of this file. DataStore refuses a second
 * instance for the same file in one process, so every caller takes this one through the graph.
 * Source: <https://developer.android.com/topic/libraries/architecture/datastore#create-datastore>.
 */
val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Every key the model maps to. Names are stable: a stored file outlives a rename of a field. */
private object Keys {
  val themePreset = stringPreferencesKey("appearance.preset")
  val themeMode = stringPreferencesKey("appearance.mode")
  val dynamicColor = booleanPreferencesKey("appearance.dynamic")
  val pureBlack = booleanPreferencesKey("appearance.pureBlack")
  val gridSize = stringPreferencesKey("library.gridSize")
  val libraryTab = stringPreferencesKey("library.tab")
  val collectionTab = stringPreferencesKey("collection.tab")
  val sortOrder = stringPreferencesKey("library.sortOrder")
  val progressBadges = booleanPreferencesKey("library.progressBadges")
  val collectionViewMode = stringPreferencesKey("collection.viewMode")
  val enabledPlugins = stringSetPreferencesKey("trackers.enabledPlugins")
  val pinnedSearchPlugins = stringSetPreferencesKey("trackers.pinnedSearchPlugins")
  val syncInterval = stringPreferencesKey("sync.interval")
  val wifiOnly = booleanPreferencesKey("sync.wifiOnly")
  val syncOnOpen = booleanPreferencesKey("sync.onOpen")
  val importOfferAnswered = stringSetPreferencesKey("trackers.importOfferAnswered")
  val autoBackup = stringPreferencesKey("backup.auto")
  val autoBackupKeep = intPreferencesKey("backup.keep")
  val autoBackupFolder = stringPreferencesKey("backup.folder")
}

/** AC-44 to AC-55: the stored keys as the model, every absent key at its default. */
internal fun Preferences.toSettings(): Settings {
  val defaults = Settings()
  return Settings(
    themePreset = this[Keys.themePreset] ?: defaults.themePreset,
    themeMode = storedEnum(this, Keys.themeMode, defaults.themeMode),
    dynamicColor = this[Keys.dynamicColor] ?: defaults.dynamicColor,
    pureBlack = this[Keys.pureBlack] ?: defaults.pureBlack,
    gridSize = storedEnum(this, Keys.gridSize, defaults.gridSize),
    libraryTab = storedEnum(this, Keys.libraryTab, defaults.libraryTab),
    collectionTab = storedEnum(this, Keys.collectionTab, defaults.collectionTab),
    sortOrder = storedEnum(this, Keys.sortOrder, defaults.sortOrder),
    progressBadges = this[Keys.progressBadges] ?: defaults.progressBadges,
    collectionViewMode = storedEnum(this, Keys.collectionViewMode, defaults.collectionViewMode),
    // An absent set key reads as the default set: a file from before a key existed is the old
    // default, which for both plugin keys is every registered plugin.
    enabledPlugins =
      this[Keys.enabledPlugins]?.let { names -> names.mapNotNull(::trackerId).toSet() }
        ?: defaults.enabledPlugins,
    pinnedSearchPlugins =
      this[Keys.pinnedSearchPlugins]?.let { names -> names.mapNotNull(::trackerId).toSet() }
        ?: defaults.pinnedSearchPlugins,
    syncInterval = storedEnum(this, Keys.syncInterval, defaults.syncInterval),
    wifiOnly = this[Keys.wifiOnly] ?: defaults.wifiOnly,
    syncOnOpen = this[Keys.syncOnOpen] ?: defaults.syncOnOpen,
    importOfferAnswered = this[Keys.importOfferAnswered].orEmpty().mapNotNull(::trackerId).toSet(),
    autoBackup = storedEnum(this, Keys.autoBackup, defaults.autoBackup),
    autoBackupKeep = autoBackupKeep(this[Keys.autoBackupKeep], defaults.autoBackupKeep),
    autoBackupFolder = this[Keys.autoBackupFolder]?.takeIf { it.isNotBlank() },
  )
}

/**
 * AC-44 to AC-55: every key written, so a value set back to its default is stored as that value.
 */
internal fun Settings.writeTo(target: MutablePreferences) {
  target[Keys.themePreset] = themePreset
  target[Keys.themeMode] = themeMode.name
  target[Keys.dynamicColor] = dynamicColor
  target[Keys.pureBlack] = pureBlack
  target[Keys.gridSize] = gridSize.name
  target[Keys.libraryTab] = libraryTab.name
  target[Keys.collectionTab] = collectionTab.name
  target[Keys.sortOrder] = sortOrder.name
  target[Keys.progressBadges] = progressBadges
  target[Keys.collectionViewMode] = collectionViewMode.name
  target[Keys.enabledPlugins] = enabledPlugins.map { it.name }.toSet()
  target[Keys.pinnedSearchPlugins] = pinnedSearchPlugins.map { it.name }.toSet()
  target[Keys.syncInterval] = syncInterval.name
  target[Keys.wifiOnly] = wifiOnly
  target[Keys.syncOnOpen] = syncOnOpen
  target[Keys.importOfferAnswered] = importOfferAnswered.map { it.name }.toSet()
  target[Keys.autoBackup] = autoBackup.name
  target[Keys.autoBackupKeep] = autoBackupKeep.keep
  if (autoBackupFolder == null) {
    target.remove(Keys.autoBackupFolder)
  } else {
    target[Keys.autoBackupFolder] = autoBackupFolder
  }
}

/**
 * A stored enum's name, or the default when the file holds a name this build does not know — a file
 * written by a newer build must not crash an older one (AC-52's version rule, read narrowly).
 */
private inline fun <reified T : Enum<T>> storedEnum(
  preferences: Preferences,
  key: Preferences.Key<String>,
  default: T,
): T =
  preferences[key]?.let { stored -> enumValues<T>().firstOrNull { it.name == stored } } ?: default

/** A tracker named by the file, or `null` when this build does not know that name. */
private fun trackerId(name: String): TrackerId? = TrackerId.entries.firstOrNull { it.name == name }

/** The stored retention, or the default when no known count was written. */
private fun autoBackupKeep(stored: Int?, default: AutoBackupKeep): AutoBackupKeep =
  stored?.let { count -> AutoBackupKeep.entries.firstOrNull { it.keep == count } } ?: default
