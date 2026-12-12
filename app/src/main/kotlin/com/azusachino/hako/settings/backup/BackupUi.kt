package com.azusachino.hako.settings.backup

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.azusachino.hako.shell.HakoScreenScaffold
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * AC-53 and AC-54's screen: the two rows, the snackbar, the confirm dialog and the two trips
 * through the Storage Access Framework. Every decision is the presenter's; this file's whole job is
 * to open the intent the state hands it and to read or write the file the picker answers with,
 * because those two calls are the only part that needs a `ContentResolver`.
 *
 * AC-55 adds the third trip — `ACTION_OPEN_DOCUMENT_TREE` — which answers with a tree URI and the
 * flags it granted rather than a file, so the answer travels as itself.
 *
 * Source: <https://developer.android.com/training/data-storage/shared/documents-files>.
 */
@CircuitInject(BackupScreen::class, AppScope::class)
@Inject
class BackupUi : Ui<BackupScreen.State> {
  @Composable
  override fun Content(state: BackupScreen.State, modifier: Modifier) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    // The request the picker was opened with, read back when it answers: the state drops it as soon
    // as it is launched, so the answer needs its own copy of what it was for.
    var launched by remember { mutableStateOf<BackupScreen.BackupRequest?>(null) }
    val picker =
      rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result
        ->
        val request = launched
        launched = null
        val uri = result.data?.data
        when {
          uri == null -> state.eventSink(BackupScreen.Event.PickerDismissed)
          request is BackupScreen.BackupRequest.Create ->
            state.eventSink(
              BackupScreen.Event.CreateFinished(written = write(context, uri, request.document)),
            )
          request is BackupScreen.BackupRequest.Open ->
            state.eventSink(BackupScreen.Event.Picked(read(context, uri)))
          // AC-55: the tree the picker returned, with the flags it granted, so the presenter can
          // persist the permission rather than lose it with this process.
          request is BackupScreen.BackupRequest.Folder ->
            state.eventSink(BackupScreen.Event.FolderPicked(uri, result.data?.flags ?: 0))
          // The state dropped the request before the picker answered, so there is no file to name.
          else -> state.eventSink(BackupScreen.Event.PickerDismissed)
        }
      }

    LaunchedEffect(state.request) {
      val request = state.request ?: return@LaunchedEffect
      launched = request
      picker.launch(request.intent)
      state.eventSink(BackupScreen.Event.RequestLaunched)
    }

    LaunchedEffect(state.notice) {
      val notice = state.notice ?: return@LaunchedEffect
      snackbar.showSnackbar(notice)
      state.eventSink(BackupScreen.Event.NoticeShown)
    }

    HakoScreenScaffold(
      title = "Backup",
      modifier = modifier,
      onBack = { state.eventSink(BackupScreen.Event.Back) },
    ) { innerPadding ->
      Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
          // AC-55: the automatic backup states itself first, because it is the row an owner checks
          // when a nightly run went wrong.
          AutoBackupRow(
            state = state.autoBackup,
            onSchedule = { state.eventSink(BackupScreen.Event.SetAutoBackup(it)) },
            onKeep = { state.eventSink(BackupScreen.Event.SetAutoBackupKeep(it)) },
            onChooseFolder = { state.eventSink(BackupScreen.Event.ChooseAutoBackupFolder) },
          )
          HorizontalDivider()
          ListItem(
            headlineContent = { Text("Create backup") },
            supportingContent = {
              Text("Write ${itemCountText(state.itemCount)} to a file you choose")
            },
            modifier = Modifier.clickable { state.eventSink(BackupScreen.Event.CreateBackup) },
          )
          HorizontalDivider()
          ListItem(
            headlineContent = { Text("Restore") },
            supportingContent = { Text("Replace this library with the contents of a backup file") },
            modifier = Modifier.clickable { state.eventSink(BackupScreen.Event.RestoreBackup) },
          )
        }
        SnackbarHost(hostState = snackbar, modifier = Modifier.align(Alignment.BottomCenter))
      }
    }

    // AC-54: the confirm dialog names what the file holds before anything is replaced.
    state.confirmation?.let { confirmation ->
      AlertDialog(
        onDismissRequest = { state.eventSink(BackupScreen.Event.CancelRestore) },
        title = { Text("Restore this backup?") },
        text = {
          Text(
            "This replaces the library with ${itemCountText(confirmation.itemCount)} " +
              "from the backup of ${backupDateText(confirmation.backupDate)}.",
          )
        },
        confirmButton = {
          TextButton(onClick = { state.eventSink(BackupScreen.Event.ConfirmRestore) }) {
            Text("Restore")
          }
        },
        dismissButton = {
          TextButton(onClick = { state.eventSink(BackupScreen.Event.CancelRestore) }) {
            Text("Cancel")
          }
        },
      )
    }
  }

  /** AC-53: the document's text into the file the owner picked, `true` when it landed whole. */
  private fun write(context: Context, uri: Uri, document: String): Boolean =
    try {
      context.contentResolver.openOutputStream(uri)?.use {
        it.write(document.toByteArray(Charsets.UTF_8))
        it.flush()
      } != null
    } catch (e: IOException) {
      false
    } catch (e: SecurityException) {
      false
    }

  /** AC-54: the picked file's text, or `null` when this app cannot read it. */
  private fun read(context: Context, uri: Uri): String? =
    try {
      context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
    } catch (e: IOException) {
      null
    } catch (e: SecurityException) {
      null
    }
}

/** AC-54: the backup's own date, in the device's locale, as the dialog states it. */
private fun backupDateText(backupDate: Instant): String =
  DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    .withZone(ZoneId.systemDefault())
    .format(backupDate)
