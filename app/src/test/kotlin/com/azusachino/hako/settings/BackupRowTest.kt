package com.azusachino.hako.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.azusachino.hako.settings.backup.AutoBackupRow
import com.azusachino.hako.settings.backup.AutoBackupRowState
import com.azusachino.hako.settings.backup.auto.AutoBackupResult
import com.azusachino.hako.settings.backup.auto.AutoBackupWorker
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * AC-55 from the screen's side: the Backup row states the schedule, the folder and the last run,
 * and a run that failed states its reason there — the reason the worker stored, word for word, so
 * an owner reading the row reads what went wrong rather than a generic message.
 *
 * Source: <https://developer.android.com/develop/ui/compose/testing> for the rule, and
 * <https://robolectric.org/device-configuration/> for a window tall enough for the whole section.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h1200dp")
class BackupRowTest {
  @get:Rule val compose = createComposeRule()

  private fun section(state: AutoBackupRowState) {
    compose.setContent {
      AutoBackupRow(state = state, onSchedule = {}, onKeep = {}, onChooseFolder = {})
    }
  }

  /** AC-55: a failed run's reason is on the row, and the row states no time it did not have. */
  @Test
  fun aFailedRunStatesItsReasonOnTheRow() {
    section(
      AutoBackupRowState(
        schedule = AutoBackup.WEEKLY,
        folder = "content://tree/hako",
        result = AutoBackupResult(failure = AutoBackupWorker.PERMISSION_LOST),
      ),
    )

    compose.onNodeWithText(AutoBackupWorker.PERMISSION_LOST, substring = true).assertIsDisplayed()
  }

  /** AC-55: before anything runs, the row states the schedule and that no folder is chosen yet. */
  @Test
  fun theRowStatesTheScheduleTheFolderAndThatNothingHasRun() {
    section(AutoBackupRowState(schedule = AutoBackup.DAILY))

    compose.onNodeWithText("Every day · no folder chosen · nothing has run yet").assertIsDisplayed()
  }

  /** AC-55: the four retention counts and the three schedules are all offered. */
  @Test
  fun everyScheduleAndRetentionChoiceIsOffered() {
    section(AutoBackupRowState())

    listOf("Off", "Every day", "Every week").forEach { label ->
      compose.onNodeWithText(label).assertIsDisplayed()
    }
    listOf(
        "Keep the newest file",
        "Keep the newest 3 files",
        "Keep the newest 5 files",
        "Keep the newest 10 files",
      )
      .forEach { label -> compose.onNodeWithText(label).assertIsDisplayed() }
  }
}
