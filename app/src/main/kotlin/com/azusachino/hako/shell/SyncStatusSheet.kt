package com.azusachino.hako.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.azusachino.hako.R
import com.azusachino.hako.accounts.label
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.Library
import kotlin.time.Duration

/**
 * AC-37 as the owner's phone review of 2026-12-20 reshaped it: tapping the pill opens a small sheet
 * listing each signed-in tracker's state in one line — "AniList — rate-limited, retrying in 30 s",
 * "Bangumi — synced" — with *Sync now* where the pill's tap used to be. The mapping is pure so a
 * test can pin the truth-telling: a rate-limited write (the phone's case) reads retrying with the
 * tracker's own wait, never failed; only a 401 or a rejected write reads sign-in expired or
 * rejected, the failures that need the owner.
 */
sealed interface TrackerSyncStatus {
  /** Nothing owed on this tracker: everything it knows is here. */
  data object Synced : TrackerSyncStatus

  /** A write is owed and has not failed; the next drain or pull carries it. */
  data object Pending : TrackerSyncStatus

  /** The tracker asked to wait; [retryIn] is its own answer, and the retry is already due. */
  data class RateLimited(val retryIn: Duration) : TrackerSyncStatus

  /** The tracker could not be reached; rule 10's backoff schedules the next attempt. */
  data object Unreachable : TrackerSyncStatus

  /** The tracker answered HTTP [status] with nothing usable; the same backoff retries it. */
  data class BadAnswer(val status: Int) : TrackerSyncStatus

  /** The tracker refused the write; it needs the owner, and nothing retries it. */
  data object Rejected : TrackerSyncStatus

  /** Rule 10's 401: the token expired, and the owner signs in again. */
  data object SignInExpired : TrackerSyncStatus
}

/** The statuses for [signedIn] trackers only, in the bar and rail's tracker order. */
fun trackerSyncStatuses(
  library: Library,
  signedIn: Set<TrackerId>,
): List<Pair<TrackerId, TrackerSyncStatus>> =
  TrackerId.entries.filter { it in signedIn }.map { it to library.syncStatus(it) }

/**
 * One tracker's state, the most severe thing its owed writes say: sign-in expired over rejected, a
 * rate limit (the shortest wait wins) over a bad answer over unreachable, any owed write pending,
 * else synced.
 */
private fun Library.syncStatus(tracker: TrackerId): TrackerSyncStatus {
  val owed = items.mapNotNull { it.link(tracker)?.owed }
  val shortestRateLimit =
    owed.mapNotNull { it.failure as? TrackerFailure.RateLimited }.minByOrNull { it.retryAfter }
  val badAnswer = owed.firstNotNullOfOrNull { it.failure as? TrackerFailure.BadAnswer }
  return when {
    tracker in signedOut || owed.any { it.failure == TrackerFailure.Unauthorized } ->
      TrackerSyncStatus.SignInExpired
    owed.any { it.failure is TrackerFailure.Rejected } -> TrackerSyncStatus.Rejected
    shortestRateLimit != null -> TrackerSyncStatus.RateLimited(shortestRateLimit.retryAfter)
    badAnswer != null -> TrackerSyncStatus.BadAnswer(badAnswer.status)
    owed.any { it.failure == TrackerFailure.Transient } -> TrackerSyncStatus.Unreachable
    owed.isNotEmpty() -> TrackerSyncStatus.Pending
    else -> TrackerSyncStatus.Synced
  }
}

/** AC-37's pill sheet: one line per signed-in tracker, then *Sync now* where the tap used to be. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncStatusSheet(
  statuses: List<Pair<TrackerId, TrackerSyncStatus>>,
  onSyncNow: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  ModalBottomSheet(onDismissRequest = onDismiss, modifier = modifier) {
    Column(Modifier.padding(bottom = 24.dp)) {
      Text(
        stringResource(R.string.sync_sheet_title),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
      )
      statuses.forEach { (tracker, status) ->
        ListItem { Text(tracker.label() + " — " + statusText(status)) }
      }
      FilledTonalButton(
        onClick = onSyncNow,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      ) {
        Text(stringResource(R.string.sync_sheet_sync_now))
      }
    }
  }
}

/** The sheet's one line for [status], in the words the owner's review named. */
@Composable
private fun statusText(status: TrackerSyncStatus): String =
  when (status) {
    TrackerSyncStatus.Synced -> stringResource(R.string.sync_sheet_synced)
    TrackerSyncStatus.Pending -> stringResource(R.string.sync_sheet_pending)
    is TrackerSyncStatus.RateLimited ->
      stringResource(R.string.sync_sheet_rate_limited, status.retryIn.inWholeSeconds)
    TrackerSyncStatus.Unreachable -> stringResource(R.string.sync_sheet_unreachable)
    is TrackerSyncStatus.BadAnswer ->
      stringResource(
        if (status.status >= 500) R.string.sync_sheet_server_error
        else R.string.sync_sheet_unreadable,
        status.status,
      )
    TrackerSyncStatus.Rejected -> stringResource(R.string.sync_sheet_rejected)
    TrackerSyncStatus.SignInExpired -> stringResource(R.string.sync_sheet_sign_in_expired)
  }
