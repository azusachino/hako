package com.azusachino.hako.core.sync

import com.azusachino.hako.core.model.Relation
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * AC-27's default: a tracker without a relation endpoint answers an empty list, so every
 * implementer and every fake keeps compiling and reading the same as before.
 */
class TrackerRelatedDefaultTest {
  @Test
  fun aTrackerWithoutTheOperationAnswersNoRelatedWorks() {
    val tracker = FakeTracker(TrackerId.ANILIST)

    assertEquals(
      TrackerResult.Ok(emptyList<Relation>()),
      runBlocking { tracker.related("token", "1001") },
    )
    assertEquals(emptyList<String>(), tracker.calls)
  }
}
