package com.azusachino.hako.settings.backup

import android.content.Intent
import android.net.Uri
import com.azusachino.hako.core.backup.BackupRead
import com.azusachino.hako.settings.AutoBackup
import com.azusachino.hako.settings.AutoBackupKeep
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.Serializable

/**
 * AC-53 and AC-54: Settings → Backup. One row writes a backup file through the Storage Access
 * Framework, one row restores such a file behind a confirm dialog, and AC-55's automatic backup
 * sits above them both: its schedule, the folder it writes into, how many files it keeps and how
 * its last run ended.
 *
 * The screen holds no file of its own: the [android.content.Intent] that opens the system's picker
 * travels in [State.request], the UI launches it, and the document's text comes back through
 * [Event.Picked]. That keeps every decision — what the document holds, how many items it names,
 * when it is refused — in one testable presenter, and leaves the two calls that need a
 * `ContentResolver` to the UI.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object BackupScreen : Screen {
  data class State(
    /** AC-53 and AC-54: how many items the library holds now, and so how many a file will carry. */
    val itemCount: Int = 0,
    /** AC-53 or AC-54: the picker to open, until [Event.RequestLaunched] clears it. */
    val request: BackupRequest? = null,
    /** AC-54: the file a restore is asking about, until the owner answers. */
    val confirmation: RestoreConfirmation? = null,
    /** AC-53 and AC-54: the snackbar's line, until it has been shown. */
    val notice: String? = null,
    /** AC-55: the automatic backup's schedule, folder, retention and last run. */
    val autoBackup: AutoBackupRowState = AutoBackupRowState(),
    val eventSink: (Event) -> Unit = {},
  ) : CircuitUiState

  /**
   * AC-53 and AC-54: one trip through the Storage Access Framework. The intent is built here rather
   * than in the UI so its action, its type and its suggested name are asserted in a presenter test;
   * a [Create] also carries the text to write, so nothing reads the library twice.
   */
  sealed interface BackupRequest {
    /**
     * The picker to open: `ACTION_CREATE_DOCUMENT` for a [Create], `ACTION_OPEN_DOCUMENT` for an
     * [Open].
     */
    val intent: Intent

    /** AC-53: `ACTION_CREATE_DOCUMENT`, with the file's name suggested in `EXTRA_TITLE`. */
    data class Create(override val intent: Intent, val document: String) : BackupRequest

    /** AC-54: `ACTION_OPEN_DOCUMENT`, whose result the UI reads and hands back as text. */
    data class Open(override val intent: Intent) : BackupRequest

    /**
     * AC-55: `ACTION_OPEN_DOCUMENT_TREE`, whose result the UI hands back as a tree URI with the
     * flags the picker granted, so the presenter can persist the permission.
     */
    data class Folder(override val intent: Intent) : BackupRequest
  }

  /** AC-54: what the confirm dialog states — the count it will restore and the file's own date. */
  data class RestoreConfirmation(val itemCount: Int, val backupDate: Instant)

  sealed interface Event : CircuitUiEvent {
    /** AC-53: the *Create backup* row. */
    data object CreateBackup : Event

    /** AC-54: the *Restore* row. */
    data object RestoreBackup : Event

    /** The UI launched [State.request], so it is not launched twice. */
    data object RequestLaunched : Event

    /** AC-53: whether the picker's file received the document. */
    data class CreateFinished(val written: Boolean) : Event

    /** AC-54: the picked file's text, or `null` when it could not be read. */
    data class Picked(val text: String?) : Event

    /** The owner answered the picker with nothing; no file was written and none was read. */
    data object PickerDismissed : Event

    /** AC-54: the owner confirmed, so the file replaces the library. */
    data object ConfirmRestore : Event

    /** AC-54: the owner backed out of the dialog; nothing is written. */
    data object CancelRestore : Event

    /** AC-55: the automatic backup's schedule, written as off, daily or weekly. */
    data class SetAutoBackup(val schedule: AutoBackup) : Event

    /** AC-55: how many of the newest files the folder keeps. */
    data class SetAutoBackupKeep(val keep: AutoBackupKeep) : Event

    /** AC-55: the *Choose* control beside the folder — `ACTION_OPEN_DOCUMENT_TREE`. */
    data object ChooseAutoBackupFolder : Event

    /**
     * AC-55: the tree the picker returned, with the flags it granted; the presenter persists the
     * permission and stores the folder, or says the folder could not be opened.
     */
    data class FolderPicked(val uri: Uri, val flags: Int) : Event

    /** The snackbar has been shown. */
    data object NoticeShown : Event

    data object Back : Event
  }
}

/**
 * AC-53: the name the create picker suggests. The date is the document's `createdAt` in the
 * device's own time zone, so a file is named after the day its owner wrote it.
 */
fun backupFileName(createdAt: Instant, zone: ZoneId = ZoneId.systemDefault()): String =
  "hako-backup-${DateTimeFormatter.ISO_LOCAL_DATE.format(createdAt.atZone(zone).toLocalDate())}.json"

/** AC-53: the one type a backup file is picked and saved as. */
const val BACKUP_MIME_TYPE: String = "application/json"

/**
 * AC-52 and AC-54: the message a refused file shows. The refusal is decided by
 * [com.azusachino.hako.core.backup.BackupCodec], which has already made sure nothing is written;
 * the dialog-less snackbar is what tells the owner why the library did not change.
 */
fun refusalMessage(refused: BackupRead.Refused): String =
  when (refused) {
    BackupRead.Refused.NotHako -> "That file is not a backup this app wrote. Nothing was restored."
    is BackupRead.Refused.NewerVersion ->
      "That backup was written by a newer version (${refused.fileVersion}). Nothing was restored."
    is BackupRead.Refused.Malformed -> "That backup could not be read. Nothing was restored."
  }

/** AC-53: one line for a count, so the snackbar and the dialog read the same for one item. */
fun itemCountText(count: Int): String = if (count == 1) "1 item" else "$count items"
