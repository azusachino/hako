package com.azusachino.hako.data

import com.azusachino.hako.core.model.TrackerId
import java.io.File
import java.io.IOException
import java.time.Instant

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
    grantFile(tracker).delete()
    nameFile(tracker).delete()
  }

  /** AC-49: the account name the tracker last answered, shown before it is asked again. */
  fun accountName(tracker: TrackerId): String? =
    nameFile(tracker).takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

  /** AC-49: kept only beside a stored token, so a late answer cannot outlive a sign-out. */
  fun saveAccountName(tracker: TrackerId, name: String) {
    if (token(tracker) != null) nameFile(tracker).writeText(name)
  }

  /**
   * AC-39: the refresh half of a grant, stored beside the access token in the same private,
   * backup-excluded directory, or `null` when the token was pasted and nothing can renew it. The
   * file is `<tracker>.grant`: the refresh token on the first line, the access token's expiry on
   * the second, so neither value depends on a parser this store would have to version.
   */
  fun grant(tracker: TrackerId): TokenGrant? {
    val file = grantFile(tracker)
    if (!file.isFile) return null
    val lines = runCatching { file.readLines() }.getOrNull() ?: return null
    val refreshToken = lines.getOrNull(0)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val expiresAt =
      lines.getOrNull(1)?.trim()?.let { runCatching { Instant.parse(it) }.getOrNull() }
    return expiresAt?.let { TokenGrant(refreshToken, it) }
  }

  /**
   * AC-39: the refresh token and the expiry are written together, so one is never half of the
   * other.
   */
  fun saveGrant(tracker: TrackerId, grant: TokenGrant) {
    require(grant.refreshToken.isNotBlank()) {
      "Refusing to store an empty refresh token for $tracker"
    }
    if (!directory.isDirectory && !directory.mkdirs()) {
      throw IOException("Could not create the token directory")
    }
    val target = grantFile(tracker)
    val temporary = File(directory, "${target.name}.tmp")
    temporary.writeText("${grant.refreshToken}\n${grant.expiresAt}\n")
    if (!temporary.renameTo(target)) {
      target.writeText("${grant.refreshToken}\n${grant.expiresAt}\n")
      temporary.delete()
    }
  }

  /** AC-39: a refresh the token endpoint rejected leaves nothing to renew with. */
  fun deleteGrant(tracker: TrackerId) {
    grantFile(tracker).delete()
  }

  /** Every stored token, which is what the driver is handed on a drain or a pull. */
  fun all(): Map<TrackerId, String> =
    TrackerId.entries.mapNotNull { tracker -> token(tracker)?.let { tracker to it } }.toMap()

  private fun file(tracker: TrackerId) = File(directory, tracker.name.lowercase())

  private fun grantFile(tracker: TrackerId) = File(directory, "${tracker.name.lowercase()}.grant")

  private fun nameFile(tracker: TrackerId) = File(directory, "${tracker.name.lowercase()}.name")

  companion object {
    /** The directory under `getFilesDir()`; the backup rules name this exact path. */
    const val DIR_NAME: String = "tokens"
  }
}

/**
 * AC-39: what a stored OAuth grant keeps beside the access token — the refresh token that renews it
 * and when that access token stops working.
 */
data class TokenGrant(val refreshToken: String, val expiresAt: Instant)
