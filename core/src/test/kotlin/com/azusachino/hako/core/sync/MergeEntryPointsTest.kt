package com.azusachino.hako.core.sync

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.TrackerId
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * One table over every `:core` entry point that merges a remote entry into an item —
 * [SyncEngine.mergePull] (the pull path, [SyncEngine]`'s` mergeItem included),
 * [SyncEngine.bindLink] (rule 2; a relink is a bind over the existing link, and there is no
 * separate relink entry point) and [SyncEngine.hydrate] (rule 14's AutoMerge `Link` path) — crossed
 * with rules 6 to 8's four merge cases. `changeOffset` is absent because it merges nothing: it
 * recomputes one link's owed write against that link's own confirmed entry (BindLinkTest's offset
 * tests cover it).
 *
 * Each row asserts the result the spec requires: status and progress (rules 6 and 7), `updatedAt`
 * (AC-58) and the owed writes on the read tracker and the other tracker (rules 8 and 9 — nothing
 * owed back to a tracker that already holds the merged state, a fan-out write to one that does
 * not).
 */
class MergeEntryPointsTest {

  @Test
  fun mergeEntryPointsAdoptHigherRemoteProgress() {
    EntryPoint.entries.forEach { assertRow(Row(it, Case.ProgressHigher)) }
  }

  @Test
  fun mergeEntryPointsAdoptARemoteStatusNewerThanTheLocalChange() {
    EntryPoint.entries.forEach { assertRow(Row(it, Case.StatusNewer)) }
  }

  @Test
  fun mergeEntryPointsKeepTheLocalStatusWhenTheRemoteStatusIsOlder() {
    EntryPoint.entries.forEach { assertRow(Row(it, Case.StatusOlder)) }
  }

  @Test
  fun mergeEntryPointsEchoNothingWhenTheRemoteAlreadyEqualsTheMergedState() {
    EntryPoint.entries.forEach { assertRow(Row(it, Case.Equal)) }
  }

  /** The read tracker whose entry (or bind) each row merges; [SyncDriver.pull] reads every link. */
  private enum class EntryPoint(val label: String) {
    MergePull("SyncEngine.mergePull"),
    BindLink("SyncEngine.bindLink"),
    Hydrate("SyncEngine.hydrate"),
  }

  private enum class Case {
    /** Rule 6: local progress takes the higher remote value; the item's status stands. */
    ProgressHigher,

    /** Rule 7: the remote status is newer than `statusChangedAt` and replaces the local one. */
    StatusNewer,

    /** Rule 7: the remote status is older than `statusChangedAt`; the local status stands. */
    StatusOlder,

    /** Rules 8 and 9: the remote already equals the merged state; nothing is owed anywhere. */
    Equal,
  }

  private data class Row(val entryPoint: EntryPoint, val case: Case)

  /** What the spec requires the merge to leave: status, progress, updatedAt, both owed writes. */
  private data class Expected(
    val status: Status,
    val progress: Int,
    val updatedAt: Instant,
    val readOwed: OwedWrite?,
    val otherOwed: OwedWrite?,
  )

  private data class Scenario(
    val status: Status,
    val statusChangedAt: Instant,
    val entry: RemoteEntry,
    val otherConfirmed: RemoteEntry,
    /** What READ confirmed at the last pull; only the mergePull rows merge against it. */
    val readConfirmed: RemoteEntry,
  )

  private fun expected(case: Case): Expected =
    when (case) {
      Case.ProgressHigher -> Expected(Status.CURRENT, 9, T2, null, OwedWrite(Status.CURRENT, 9))
      Case.StatusNewer -> Expected(Status.COMPLETED, 12, T2, null, OwedWrite(Status.COMPLETED, 12))
      Case.StatusOlder -> Expected(Status.PAUSED, 3, T1, OwedWrite(Status.PAUSED, 3), null)
      Case.Equal -> Expected(Status.CURRENT, 3, T0, null, null)
    }

  /**
   * The read tracker is `READ`; `OTHER` is a second link whose confirmed entry lets a row show rule
   * 8's fan-out. ProgressHigher/StatusNewer/Equal share one base item (CURRENT/3, changed at T0);
   * StatusOlder's local status changed later (PAUSED at T1) so the entry's T0 stamp loses.
   */
  private fun scenario(case: Case): Scenario =
    when (case) {
      Case.ProgressHigher,
      Case.StatusNewer,
      Case.Equal ->
        Scenario(
          status = Status.CURRENT,
          statusChangedAt = T0,
          entry =
            when (case) {
              Case.ProgressHigher -> remote(READ, Status.CURRENT, 9, T1)
              Case.StatusNewer -> remote(READ, Status.COMPLETED, 12, T1)
              Case.Equal -> remote(READ, Status.CURRENT, 3, T1)
              else -> throw IllegalStateException()
            },
          otherConfirmed = CURRENT_OTHER,
          // The last pull confirmed the local state; Equal re-reads it with a newer stamp.
          readConfirmed = remote(READ, Status.CURRENT, 3, T0),
        )
      Case.StatusOlder ->
        Scenario(
          status = Status.PAUSED,
          statusChangedAt = T1,
          entry = remote(READ, Status.CURRENT, 3, T0),
          otherConfirmed = PAUSED_OTHER,
          // READ's last confirmation is the stale state the pull re-reads unchanged.
          readConfirmed = remote(READ, Status.CURRENT, 3, T0),
        )
    }

  private fun act(entryPoint: EntryPoint, scenario: Scenario): SyncState {
    val item =
      when (entryPoint) {
        // A pull reads links that exist: both carry the state confirmed at the last pull.
        EntryPoint.MergePull ->
          item(
            scenario.status,
            scenario.statusChangedAt,
            listOf(
              link(READ, confirmed = scenario.readConfirmed),
              link(OTHER, confirmed = scenario.otherConfirmed),
            ),
          )
        // A bind or hydration adds the READ link; only OTHER exists (rule 14's free slot).
        EntryPoint.BindLink,
        EntryPoint.Hydrate ->
          item(
            scenario.status,
            scenario.statusChangedAt,
            listOf(link(OTHER, confirmed = scenario.otherConfirmed)),
          )
      }
    return when (entryPoint) {
      // A pull reads every linked tracker, so the other link brings its own reading (SyncDriver).
      EntryPoint.MergePull ->
        SyncEngine.mergePull(
          state(item),
          listOf(
            PullReading(ITEM, READ, scenario.entry),
            PullReading(ITEM, OTHER, scenario.otherConfirmed),
          ),
          T2,
        )
      EntryPoint.BindLink -> SyncEngine.bindLink(state(item), ITEM, link(READ), scenario.entry, T2)
      EntryPoint.Hydrate ->
        SyncEngine.hydrate(state(item), READ, AutoMergeDecision.Link(scenario.entry, item), T2)
    }
  }

  private fun assertRow(row: Row) {
    val scenario = scenario(row.case)
    val item = act(row.entryPoint, scenario).item(ITEM)!!
    val want = expected(row.case)
    val where = "${row.entryPoint.label} x ${row.case}"
    assertEquals("$where status", want.status, item.status)
    assertEquals("$where progress", want.progress, item.progress)
    assertEquals("$where updatedAt", want.updatedAt, item.updatedAt)
    assertEquals("$where read-link owed", want.readOwed, item.link(READ)!!.owed)
    assertEquals("$where other-link owed", want.otherOwed, item.link(OTHER)!!.owed)
  }

  private val CURRENT_OTHER = remote(OTHER, Status.CURRENT, 3, T0)

  private val PAUSED_OTHER = remote(OTHER, Status.PAUSED, 3, T0)

  private fun item(status: Status, statusChangedAt: Instant, links: List<Link>): Item =
    Item(
      ITEM,
      Kind.ANIME,
      status,
      progress = 3,
      total = 12,
      statusChangedAt = statusChangedAt,
      links = links,
      updatedAt = statusChangedAt,
    )

  private companion object {
    const val ITEM = "a1"
    val READ = TrackerId.ANILIST
    val OTHER = TrackerId.BANGUMI
  }
}
