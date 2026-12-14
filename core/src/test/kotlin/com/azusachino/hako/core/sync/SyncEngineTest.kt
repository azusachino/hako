package com.azusachino.hako.core.sync

import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AC-58's `:core` half: a 0-link item is a full local-first item — it logs offline, and rule 2
 * computes zero owed writes for it.
 */
class SyncEngineTest {

  @Test
  fun ac58_a0LinkItemLogsOfflineWithNoOwedWrites() {
    val before = state(localAnime(progress = 3, updatedAt = T0))

    val after = SyncEngine.increment(before, "a1", T1)

    assertEquals(4, after.item("a1")!!.progress)
    assertTrue(after.item("a1")!!.links.isEmpty())
  }

  @Test
  fun ac58_a0LinkItemCompletesAtItsKnownTotal() {
    val before = state(localAnime(progress = 11, total = 12, updatedAt = T0))

    val after = SyncEngine.increment(before, "a1", T1)

    assertEquals(Status.COMPLETED, after.item("a1")!!.status)
    assertNull(after.item("a1")!!.link(TrackerId.BANGUMI))
  }

  @Test
  fun ac58_everyStatusOrProgressChangeBumpsUpdatedAt() {
    val before = state(localAnime(progress = 3, updatedAt = T0))

    val logged = SyncEngine.increment(before, "a1", T1)
    assertEquals(T1, logged.item("a1")!!.updatedAt)

    val corrected = SyncEngine.correctProgress(logged, "a1", 1, T1.plusSeconds(60))
    assertEquals(T1.plusSeconds(60), corrected.item("a1")!!.updatedAt)

    val renamed = SyncEngine.setStatus(corrected, "a1", Status.PAUSED, T1.plusSeconds(120))
    assertEquals(T1.plusSeconds(120), renamed.item("a1")!!.updatedAt)
  }

  @Test
  fun ac58_aPullAdvanceBumpsUpdatedAtAndANonChangeDoesNot() {
    val before =
      state(
        localAnime(progress = 3, updatedAt = T0, links = listOf(link(TrackerId.BANGUMI))),
      )

    val advanced =
      SyncEngine.mergePull(
        before,
        listOf(
          PullReading(
            "a1",
            TrackerId.BANGUMI,
            remote(TrackerId.BANGUMI, progress = 7, updatedAt = T1),
          ),
        ),
        now = T1,
      )
    assertEquals(7, advanced.item("a1")!!.progress)
    assertEquals(T1, advanced.item("a1")!!.updatedAt)

    val unchanged =
      SyncEngine.mergePull(
        advanced,
        listOf(
          PullReading(
            "a1",
            TrackerId.BANGUMI,
            remote(TrackerId.BANGUMI, progress = 7, updatedAt = T1),
          ),
        ),
        now = T1.plusSeconds(60),
      )
    assertEquals(T1, unchanged.item("a1")!!.updatedAt)
  }

  @Test
  fun ac58_aProgressOnlyPullAdvanceNeverMovesUpdatedAtBackwards() {
    // A +1 at T1 bumps updatedAt past statusChangedAt; a later pull whose entry is older than
    // statusChangedAt advances progress but must not drag updatedAt back to that older time.
    val logged =
      state(localAnime(progress = 3, updatedAt = T0, links = listOf(link(TrackerId.BANGUMI))))
    val incremented = SyncEngine.increment(logged, "a1", T1)
    assertEquals(T1, incremented.item("a1")!!.updatedAt)

    val pulled =
      SyncEngine.mergePull(
        incremented,
        listOf(
          PullReading(
            "a1",
            TrackerId.BANGUMI,
            remote(TrackerId.BANGUMI, progress = 7, updatedAt = T0),
          ),
        ),
        now = T0,
      )

    assertEquals(7, pulled.item("a1")!!.progress)
    assertEquals(T1, pulled.item("a1")!!.updatedAt)
  }

  @Test
  fun ac58_aProgressOnlyPullOnAConfirmedLinkBumpsUpdatedAt() {
    // The verifier's probe: the link already confirmed the pulled status, so only progress
    // advances — and every progress change still records updatedAt (docs/spec.md Model, ADR 0005).
    val confirmed =
      state(
        localAnime(
          progress = 3,
          updatedAt = T0,
          links = listOf(link(TrackerId.BANGUMI, confirmed = remote(TrackerId.BANGUMI))),
        ),
      )

    val pulled =
      SyncEngine.mergePull(
        confirmed,
        listOf(
          PullReading(
            "a1",
            TrackerId.BANGUMI,
            remote(TrackerId.BANGUMI, progress = 7, updatedAt = T1),
          ),
        ),
        now = T1,
      )
    assertEquals(7, pulled.item("a1")!!.progress)
    assertEquals(T1, pulled.item("a1")!!.updatedAt)

    // A pull that changes nothing leaves updatedAt alone, even at a later pull time.
    val unchanged =
      SyncEngine.mergePull(
        pulled,
        listOf(
          PullReading(
            "a1",
            TrackerId.BANGUMI,
            remote(TrackerId.BANGUMI, progress = 7, updatedAt = T1),
          ),
        ),
        now = T2,
      )
    assertEquals(T1, unchanged.item("a1")!!.updatedAt)
  }

  @Test
  fun ac58_a0LinkItemOwesNoWriteAfterEveryLogAction() {
    var state = state(localAnime(progress = 3, total = 12, updatedAt = T0))

    state = SyncEngine.increment(state, "a1", T1)
    state = SyncEngine.correctProgress(state, "a1", 2, T1)
    state = SyncEngine.setStatus(state, "a1", Status.PAUSED, T1)

    for (link in state.item("a1")!!.links) {
      assertNull(link.owed)
    }
  }

  /** A 0-link item: app-owned metadata only, no tracker anywhere. */
  private fun localAnime(
    progress: Int,
    total: Int? = null,
    updatedAt: java.time.Instant,
    links: List<com.azusachino.hako.core.model.Link> = emptyList(),
  ) =
    Item(
      id = "a1",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      progress = progress,
      total = total,
      statusChangedAt = updatedAt,
      links = links,
      coverUrl = "https://example.invalid/cover.jpg",
      titles = Titles(romaji = "Placeholder"),
      updatedAt = updatedAt,
    )
}
