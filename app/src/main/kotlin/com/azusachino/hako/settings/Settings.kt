package com.azusachino.hako.settings

import com.azusachino.hako.core.model.TrackerId

/**
 * AC-44 to AC-55: every preference the settings sections own, one value per key, each with the
 * default the spec states beside it. Settings are device preferences, not domain state
 * (`docs/decisions/0004-settings-appearance-and-backup.md`): nothing here is synced, sent to a
 * tracker or written by the merge engine, so no key is a Room column and no key is a migration.
 *
 * A section slice reads and writes its own fields through [SettingsStore]; adding a key means a
 * field here with its default, then a key in [SettingsStore]'s mapping.
 */
data class Settings(
  /** AC-44: a preset's id, not a color scheme — the appearance slice owns the preset list. */
  val themePreset: String = DEFAULT_THEME_PRESET,
  /** AC-45: Light, Dark or System, which is the default and follows the device. */
  val themeMode: ThemeMode = ThemeMode.SYSTEM,
  /** AC-44: Dynamic (wallpaper) instead of a preset, offered on Android 12 and later only. */
  val dynamicColor: Boolean = false,
  /** AC-45: dark surfaces drawn as `#000000`. */
  val pureBlack: Boolean = false,
  /** AC-47: how dense the Library's grid is. */
  val gridSize: GridSize = GridSize.COMFORTABLE,
  /** AC-47: the status tab the Library opens on, which is the tab it opens on today. */
  val libraryTab: LibraryTab = LibraryTab.CURRENT,
  /** AC-47: the Library's item order. */
  val sortOrder: SortOrder = SortOrder.LAST_UPDATED,
  /** AC-47: progress badges drawn on the grid's cards. */
  val progressBadges: Boolean = true,
  /** AC-48: the periodic pull's repeat interval; the spec's default is 6h. */
  val syncInterval: SyncInterval = SyncInterval.SIX_HOURS,
  /** AC-48: the pull waits for an unmetered network. */
  val wifiOnly: Boolean = false,
  /** AC-48: one pull when the app opens. */
  val syncOnOpen: Boolean = true,
  /** AC-50: the trackers whose first-sign-in import offer was answered, so it is offered once. */
  val importOfferAnswered: Set<TrackerId> = emptySet(),
  /** AC-55: automatic backup, off until the owner turns it on. */
  val autoBackup: AutoBackup = AutoBackup.OFF,
  /** AC-55: how many of the newest automatic backups are kept. */
  val autoBackupKeep: AutoBackupKeep = AutoBackupKeep.THREE,
  /** AC-55: the folder picked with `ACTION_OPEN_DOCUMENT_TREE`, or none yet. */
  val autoBackupFolder: String? = null,
)

/** AC-44: the default theme is one of hako's own presets, never Dynamic. */
const val DEFAULT_THEME_PRESET: String = "hako"

/** AC-45: the theme mode, following the device until the owner chooses otherwise. */
enum class ThemeMode {
  SYSTEM,
  LIGHT,
  DARK,
}

/** AC-47: the Library grid's density. */
enum class GridSize {
  COMPACT,
  COMFORTABLE,
  LARGE,
}

/** AC-47: the status tab the Library opens on, the five the grid's tabs carry. */
enum class LibraryTab {
  CURRENT,
  PLANNING,
  COMPLETED,
  PAUSED,
  DROPPED,
}

/** AC-47: the Library's item order. */
enum class SortOrder {
  TITLE,
  LAST_UPDATED,
  PROGRESS,
}

/** AC-48: the periodic pull's repeat interval, or off when no periodic work is wanted. */
enum class SyncInterval {
  OFF,
  ONE_HOUR,
  SIX_HOURS,
  TWELVE_HOURS,
  TWENTY_FOUR_HOURS,
}

/** AC-55: how often the automatic backup runs, or off. */
enum class AutoBackup {
  OFF,
  DAILY,
  WEEKLY,
}

/** AC-55: the retention bound, a count of the newest files the worker keeps. */
enum class AutoBackupKeep(val keep: Int) {
  ONE(1),
  THREE(3),
  FIVE(5),
  TEN(10),
}
