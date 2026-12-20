package com.azusachino.hako.item

import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.trackers.SubjectDetail
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A remote work's page (owner request 2026-12-20): *Add to tracking* opens the add flow with the
 * very pick the tap handed the page, a Bangumi work asks its subject once — the session's cache
 * answering a revisit — and an AniList work is drawn from its row alone, never asked.
 */
@RunWith(RobolectricTestRunner::class)
class WorkPresenterTest {
  private val subjectSource = FakeSubjectSource()
  private val subjectCache = SubjectSessionCache()

  @Test
  fun addOpensThePrefilledSheetWithTheTapSOwnPick() = runTest {
    val navigator = FakeNavigator(WORK)
    presenter(navigator, WORK).test {
      awaitItem().eventSink(WorkScreen.Event.Add)

      assertEquals(AddScreen(prefill = PICK), navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun backPops() = runTest {
    val navigator = FakeNavigator(WORK)
    presenter(navigator, WORK).test {
      awaitItem().eventSink(WorkScreen.Event.Back)

      navigator.awaitPop()
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** The page draws what the tapped row carried, the headline and the pick's other names. */
  @Test
  fun thePageCarriesTheRowItWasOpenedWith() = runTest {
    presenter(FakeNavigator(WORK), WORK).test {
      val state = awaitItem()

      assertEquals("SAKAMOTO DAYS", state.title)
      assertEquals(PICK.coverUrl, state.coverUrl)
      assertEquals(Kind.ANIME, state.kind)
      assertEquals(11, state.total)
      // The pick's own names beside the headline, the headline itself dropped, each one once.
      assertEquals(listOf("坂本日常"), state.otherNames)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** docs/spec.md's subject data: a Bangumi work asks its subject and draws the facts. */
  @Test
  fun aBangumiWorkAsksItsSubjectAndCarriesTheFacts() = runTest {
    presenter(FakeNavigator(WORK), WORK).test {
      val state = awaitState { it.subject != null }

      assertEquals("496617", state.bangumiId)
      assertEquals(listOf("496617"), subjectSource.calls)
      assertEquals("The wiki's summary.", state.subject!!.summary)
      assertEquals(listOf("日常", "TV", "漫画改"), state.subject!!.tags)
      assertEquals(5.8, state.subject!!.score)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** The session's cache answers a revisit of the same work without asking again. */
  @Test
  fun aRevisitReadsTheSubjectFromTheSessionNotTheSource() = runTest {
    presenter(FakeNavigator(WORK), WORK).test {
      awaitState { it.subject != null }
      cancelAndIgnoreRemainingEvents()
    }
    subjectSource.calls.clear()

    presenter(FakeNavigator(WORK), WORK).test {
      val state = awaitState { it.subject != null }

      assertEquals("The wiki's summary.", state.subject!!.summary)
      assertTrue(subjectSource.calls.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** A failed subject read keeps the description hidden; the page itself still stands. */
  @Test
  fun aFailedSubjectReadLeavesTheDescriptionHidden() = runTest {
    subjectSource.answer = TrackerResult.Failed(TrackerFailure.Transient)

    presenter(FakeNavigator(WORK), WORK).test {
      val state = awaitItem()

      assertNull(state.subject)
      assertEquals("496617", state.bangumiId)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** An AniList work is drawn from its row alone: no subject to ask, no Bangumi id. */
  @Test
  fun anAniListWorkIsNeverAsked() = runTest {
    presenter(FakeNavigator(ANILIST_WORK), ANILIST_WORK).test {
      val state = awaitItem()

      assertNull(state.bangumiId)
      assertNull(state.subject)
      assertTrue(subjectSource.calls.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  private fun presenter(navigator: FakeNavigator, screen: WorkScreen): WorkPresenter =
    WorkPresenter(navigator, screen, subjectSource, subjectCache)

  private suspend fun CircuitReceiveTurbine<WorkScreen.State>.awaitState(
    predicate: (WorkScreen.State) -> Boolean,
  ): WorkScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  private companion object {
    val PICK =
      AddScreen.Prefill(
        tracker = TrackerId.BANGUMI,
        remoteId = "496617",
        kind = Kind.ANIME,
        title = "坂本日常",
        original = "SAKAMOTO DAYS",
        coverUrl = "https://example.test/cover.jpg",
        total = 11,
        names = AddScreen.Prefill.Names(original = "SAKAMOTO DAYS", localized = "坂本日常"),
      )

    val WORK =
      WorkScreen(
        tracker = TrackerId.BANGUMI,
        remoteId = "496617",
        // The tapped row's own headline — the native name first.
        title = "SAKAMOTO DAYS",
        pick = PICK,
      )

    val ANILIST_WORK =
      WorkScreen(
        tracker = TrackerId.ANILIST,
        remoteId = "3002",
        title = "Romaji Only Two",
        pick =
          AddScreen.Prefill(
            tracker = TrackerId.ANILIST,
            remoteId = "3002",
            kind = Kind.ANIME,
            title = "Romaji Only Two",
          ),
      )

    val SUBJECT =
      SubjectDetail(
        summary = "The wiki's summary.",
        tags = listOf("日常", "TV", "漫画改"),
        date = "2025-01-11",
        platform = "TV",
        score = 5.8,
        totalEpisodes = 11,
      )
  }

  private class FakeSubjectSource(
    var answer: TrackerResult<SubjectDetail> = TrackerResult.Ok(SUBJECT),
  ) : SubjectSource {
    val calls = mutableListOf<String>()

    override suspend fun subject(remoteId: String): TrackerResult<SubjectDetail> {
      calls += remoteId
      return answer
    }
  }
}
