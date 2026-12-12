package com.azusachino.hako.settings

import android.net.Uri
import com.azusachino.hako.settings.backup.auto.AutoBackupFile
import com.azusachino.hako.settings.backup.auto.AutoBackupFolder
import com.azusachino.hako.settings.backup.auto.AutoBackupFolders
import com.azusachino.hako.settings.backup.auto.AutoBackupResult
import com.azusachino.hako.settings.backup.auto.AutoBackupResultStore
import com.azusachino.hako.settings.backup.auto.AutoBackupScheduling
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * AC-55's stand-ins: a folder and the persisted permission over it, the last-result file and the
 * schedule. The worker's rules — the period, the name, the retention count, the reason — are
 * checked through these, so no test needs a real document provider, a real WorkManager queue or a
 * device.
 */

/**
 * AC-55: one folder in memory. [names] is every file in it, backups and others alike, and [written]
 * keeps the text each run wrote, so a test can decode the document a run produced.
 */
class FakeAutoBackupFolder(vararg seeded: String) : AutoBackupFolder {
  val names: MutableList<String> = seeded.toMutableList()
  val written: MutableMap<String, String> = mutableMapOf()

  /** AC-55: what a lost persisted permission or an unwritable folder looks like to the worker. */
  var writeFailure: RuntimeException? = null

  override fun write(name: String, document: String) {
    writeFailure?.let { throw it }
    names += name
    written[name] = document
  }

  override fun files(): List<AutoBackupFile> = names.map { AutoBackupFile(it, "fake://$it") }

  override fun delete(file: AutoBackupFile) {
    names.remove(file.name)
  }
}

/** AC-55: the picker's answer, remembered or refused, and the one folder behind it. */
class FakeAutoBackupFolders(
  val folder: FakeAutoBackupFolder = FakeAutoBackupFolder(),
  /** AC-55: the platform refusing to persist the grant. */
  var refuse: Boolean = false,
) : AutoBackupFolders {
  var remembered: Uri? = null
  var grantedFlags: Int = 0
  var opened: String? = null

  override fun remember(uri: Uri, flags: Int): String? {
    if (refuse) return null
    remembered = uri
    grantedFlags = flags
    return uri.toString()
  }

  override fun folder(uri: String): AutoBackupFolder {
    opened = uri
    return folder
  }
}

/** AC-55: the last-run file in memory, read as the row reads it. */
class FakeAutoBackupResults(initial: AutoBackupResult = AutoBackupResult()) :
  AutoBackupResultStore {
  private val state = MutableStateFlow(initial)

  override val result: StateFlow<AutoBackupResult> = state

  override suspend fun recordSuccess(at: Instant) {
    state.value = AutoBackupResult(succeededAt = at)
  }

  override suspend fun recordFailure(reason: String) {
    state.value = AutoBackupResult(failure = reason)
  }
}

/** AC-55: the schedule, recording each apply so a test reads back what the request would be. */
class FakeAutoBackupScheduling : AutoBackupScheduling {
  val applied: MutableList<Settings> = mutableListOf()

  override fun apply(settings: Settings) {
    applied += settings
  }
}
