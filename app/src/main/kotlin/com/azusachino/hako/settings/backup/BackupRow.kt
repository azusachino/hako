package com.azusachino.hako.settings.backup

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.azusachino.hako.settings.AutoBackup
import com.azusachino.hako.settings.AutoBackupKeep
import com.azusachino.hako.settings.backup.auto.AutoBackupResult
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * AC-55: the automatic backup as the Backup screen draws it — one row that states the schedule, the
 * folder and the last run, the three schedule choices, the folder picker and the four retention
 * counts.
 *
 * The row's own line is [autoBackupRowText], a pure function of this state, so the failure reason a
 * worker stored reaches the row without the row knowing anything about WorkManager: the presenter
 * hands the screen this state, the screen states it verbatim, and the reason is never re-worded
 * between the worker and the row.
 */
data class AutoBackupRowState(
  /** AC-55: off, daily or weekly. */
  val schedule: AutoBackup = AutoBackup.OFF,
  /** AC-55: how many of the newest files the folder keeps. */
  val keep: AutoBackupKeep = AutoBackupKeep.THREE,
  /** AC-55: the picked folder's URI, or `null` while none is picked. The URI is not shown. */
  val folder: String? = null,
  /** AC-55: the last run, as the worker stored it. */
  val result: AutoBackupResult = AutoBackupResult(),
)

/**
 * AC-55: the row's supporting line. A failure is stated with its reason and nothing else, because
 * the reason is the whole of what the owner has to act on; otherwise the line states the schedule,
 * whether a folder is picked and when the last backup was made.
 */
fun autoBackupRowText(state: AutoBackupRowState, zone: ZoneId = ZoneId.systemDefault()): String {
  val failure = state.result.failure
  if (failure != null) return "Last run failed: $failure"
  return listOf(
      autoBackupLabel(state.schedule),
      if (state.folder == null) {
        "no folder chosen"
      } else {
        "keeping ${state.keep.labelText()}"
      },
      state.result.succeededAt?.let { "last backup ${dateText(it, zone)}" }
        ?: "nothing has run yet",
    )
    .joinToString(" · ")
}

/** AC-55: a schedule's name on the screen. */
internal fun autoBackupLabel(schedule: AutoBackup): String =
  when (schedule) {
    AutoBackup.OFF -> "Off"
    AutoBackup.DAILY -> "Every day"
    AutoBackup.WEEKLY -> "Every week"
  }

/** AC-55: a retention count as a line under the row, `1` in the singular. */
internal fun AutoBackupKeep.labelText(): String =
  if (keep == 1) "the newest file" else "the newest $keep files"

/** AC-55: a run's time in the device's locale, as the row states it. */
private fun dateText(at: Instant, zone: ZoneId): String =
  DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    .withZone(zone)
    .format(at)

/** AC-55: the whole section — the row, the schedule, the folder and the retention counts. */
@Composable
fun AutoBackupRow(
  state: AutoBackupRowState,
  onSchedule: (AutoBackup) -> Unit,
  onKeep: (AutoBackupKeep) -> Unit,
  onChooseFolder: () -> Unit,
) {
  Column {
    ListItem(
      headlineContent = { Text("Automatic backup") },
      supportingContent = { Text(autoBackupRowText(state)) },
    )
    AutoBackup.entries.forEach { schedule ->
      val chosen = state.schedule == schedule
      Choice(
        label = autoBackupLabel(schedule),
        selected = chosen,
        onClick = { onSchedule(schedule) },
      )
    }
    HorizontalDivider()
    ListItem(
      headlineContent = { Text("Backup folder") },
      supportingContent = {
        Text(
          if (state.folder == null) {
            "Choose a folder to write automatic backups into"
          } else {
            "Backups are written into the folder you chose"
          },
        )
      },
      trailingContent = { TextButton(onClick = onChooseFolder) { Text("Choose") } },
    )
    Text(
      text = "Keep in that folder",
      style = MaterialTheme.typography.titleSmall,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
    AutoBackupKeep.entries.forEach { keep ->
      val chosen = state.keep == keep
      Choice(
        label = "Keep ${keep.labelText()}",
        selected = chosen,
        onClick = { onKeep(keep) },
      )
    }
  }
}

/** One radio row, the same shape the Sync section's interval choices use. */
@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
  ListItem(
    headlineContent = { Text(label) },
    trailingContent = { RadioButton(selected = selected, onClick = onClick) },
    modifier = Modifier.semantics { this.selected = selected }.clickable(onClick = onClick),
  )
}
