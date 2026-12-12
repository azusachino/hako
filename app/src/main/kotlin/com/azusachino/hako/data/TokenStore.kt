package com.azusachino.hako.data

import com.azusachino.hako.core.model.TrackerId
import java.io.File
import java.io.IOException

/**
 * Tracker tokens, one file per tracker in an app-private directory that the backup rules exclude.
 *
 * The directory name is [DIR_NAME]; `res/xml/data_extraction_rules.xml` and
 * `res/xml/backup_rules.xml` exclude `file`/`tokens/` in both `cloud-backup` and `device-transfer`,
 * and [com.azusachino.hako.data.BackupRulesTest] reads those files and asserts it. Sources:
 * <https://developer.android.com/identity/data/autobackup> (rules and domains) and
 * <https://developer.android.com/identity/data/autobackup#include-exclude-android-12> (the syntax).
 */
class TokenStore(private val directory: File) {
  fun token(tracker: TrackerId): String? =
    file(tracker).takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

  fun save(tracker: TrackerId, token: String) {
    val trimmed = token.trim()
    require(trimmed.isNotEmpty()) { "Refusing to store an empty token for $tracker" }
    if (!directory.isDirectory && !directory.mkdirs()) {
      throw IOException("Could not create the token directory")
    }
    val target = file(tracker)
    val temporary = File(directory, "${target.name}.tmp")
    temporary.writeText(trimmed)
    // Read the token back through a rename so a crash never leaves half a token behind.
    if (!temporary.renameTo(target)) {
      target.writeText(trimmed)
      temporary.delete()
    }
  }

  /** AC-4: signing out deletes the token rather than marking it. */
  fun delete(tracker: TrackerId) {
    file(tracker).delete()
  }

  /** Every stored token, which is what the driver is handed on a drain or a pull. */
  fun all(): Map<TrackerId, String> =
    TrackerId.entries.mapNotNull { tracker -> token(tracker)?.let { tracker to it } }.toMap()

  private fun file(tracker: TrackerId) = File(directory, tracker.name.lowercase())

  companion object {
    /** The directory under `getFilesDir()`; the backup rules name this exact path. */
    const val DIR_NAME: String = "tokens"
  }
}
