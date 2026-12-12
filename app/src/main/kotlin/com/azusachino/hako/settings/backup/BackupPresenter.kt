package com.azusachino.hako.settings.backup

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.core.backup.BackupCodec
import com.azusachino.hako.core.backup.BackupDocument
import com.azusachino.hako.core.backup.BackupRead
import com.azusachino.hako.data.BackupLibrary
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.launch

/**
 * AC-53 and AC-54's presenter: one row writes a file, one row restores one, and every decision
 * between them is here rather than in the screen.
 *
 * - *Create backup* builds the document through [BackupLibrary], encodes it with
 *   [BackupCodec.encode] and hands the UI an `ACTION_CREATE_DOCUMENT` intent carrying both, so the
 *   picker's answer is one write and the snackbar's count is the document's own.
 * - *Restore* opens `ACTION_OPEN_DOCUMENT`; the text that comes back is decoded by the same
 *   [BackupCodec] slice 30 landed, and a refusal — most of all a newer `version` — stops here: the
 *   library is not touched, and the refusal's message is the whole outcome.
 * - A readable file becomes a [BackupScreen.RestoreConfirmation] naming its item count and its own
 *   date. Only [BackupScreen.Event.ConfirmRestore] reaches [BackupLibrary.restore], which replaces
 *   the library in one Room transaction.
 *
 * The confirmed document is held in [pending] rather than in the state: it is the one thing the
 * dialog needs across recompositions, and putting a whole backup in the UI state would make every
 * equality check compare it.
 */
@AssistedInject
class BackupPresenter(
  @Assisted private val navigator: Navigator,
  private val library: BackupLibrary,
) : Presenter<BackupScreen.State> {
  @CircuitInject(BackupScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): BackupPresenter
  }

  /** AC-54: the file the dialog is about, and nothing while no dialog is open. */
  private var pending: BackupDocument? = null

  /** AC-53: how many items the document handed to the create picker carried. */
  private var writing: Int = 0

  @Composable
  override fun present(): BackupScreen.State {
    var itemCount by remember { mutableStateOf(0) }
    var request by remember { mutableStateOf<BackupScreen.BackupRequest?>(null) }
    var confirmation by remember { mutableStateOf<BackupScreen.RestoreConfirmation?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { itemCount = library.itemCount() }

    return BackupScreen.State(
      itemCount = itemCount,
      request = request,
      confirmation = confirmation,
      notice = notice,
      eventSink = { event ->
        when (event) {
          BackupScreen.Event.CreateBackup ->
            scope.launch {
              val document = library.capture()
              writing = document.data.items.size
              request =
                BackupScreen.BackupRequest.Create(
                  intent = createIntent(document),
                  document = BackupCodec.encode(document),
                )
            }

          BackupScreen.Event.RestoreBackup -> {
            pending = null
            confirmation = null
            request = BackupScreen.BackupRequest.Open(openIntent())
          }

          BackupScreen.Event.RequestLaunched -> request = null

          is BackupScreen.Event.CreateFinished ->
            notice =
              if (event.written) {
                "Backed up ${itemCountText(writing)}."
              } else {
                "The backup could not be written. Nothing changed."
              }

          is BackupScreen.Event.Picked -> {
            request = null
            val text = event.text
            if (text == null) {
              pending = null
              confirmation = null
              notice = "That file could not be read. Nothing was restored."
            } else {
              when (val read = BackupCodec.decode(text)) {
                is BackupRead.Accepted -> {
                  pending = read.document
                  confirmation =
                    BackupScreen.RestoreConfirmation(
                      itemCount = read.document.data.items.size,
                      backupDate = read.document.createdAt,
                    )
                }
                // AC-52 and AC-54: a newer file — or any other refusal — is answered with its
                // message, and the library is left exactly as it was.
                is BackupRead.Refused -> {
                  pending = null
                  confirmation = null
                  notice = refusalMessage(read)
                }
              }
            }
          }

          BackupScreen.Event.ConfirmRestore ->
            scope.launch {
              val document = pending ?: return@launch
              pending = null
              confirmation = null
              library.restore(document)
              itemCount = library.itemCount()
              notice = "Restored ${itemCountText(document.data.items.size)}."
            }

          BackupScreen.Event.CancelRestore -> {
            pending = null
            confirmation = null
          }

          // The picker came back with nothing: no file was written and none was read, so there is
          // nothing to report and nothing to change.
          BackupScreen.Event.PickerDismissed -> {
            request = null
            pending = null
            confirmation = null
          }

          BackupScreen.Event.NoticeShown -> notice = null
          BackupScreen.Event.Back -> navigator.pop()
        }
      },
    )
  }

  /**
   * AC-53: `ACTION_CREATE_DOCUMENT` with the document's type and a name the owner can accept or
   * change. The category is the documented one for a document a caller opens by its content
   * (`CATEGORY_OPENABLE`). Source:
   * <https://developer.android.com/training/data-storage/shared/documents-files#create-file>.
   */
  private fun createIntent(document: BackupDocument): Intent =
    Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
      addCategory(Intent.CATEGORY_OPENABLE)
      type = BACKUP_MIME_TYPE
      putExtra(Intent.EXTRA_TITLE, backupFileName(document.createdAt))
    }

  /**
   * AC-54: `ACTION_OPEN_DOCUMENT` for the same type, so the picker offers the files this app wrote.
   * Source: <https://developer.android.com/training/data-storage/shared/documents-files#open-file>.
   */
  private fun openIntent(): Intent =
    Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
      addCategory(Intent.CATEGORY_OPENABLE)
      type = BACKUP_MIME_TYPE
    }
}
