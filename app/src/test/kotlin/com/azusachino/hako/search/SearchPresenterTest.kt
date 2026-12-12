package com.azusachino.hako.search

import android.content.Context
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.add.ItemSetup
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.io.File
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-34 from the screen's side: a query becomes cover rows on the chosen tracker, an empty answer
 * says so, a signed-out tracker asks nothing and offers Accounts, and a tapped result opens the add
 * flow with that pick. Every tracker call is [FakeTracker]'s, through the same `ItemSetup` the add
 * flow uses.
 */
@RunWith(RobolectricTestRunner::class)
class SearchPresenterTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var tokens: TokenStore
  private lateinit var bangumi: FakeTracker
  private lateinit var aniList: FakeTracker

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    tokens = TokenStore(File(context.filesDir, "tokens-${UUID.randomUUID()}"))
    tokens.save(TrackerId.BANGUMI, "bangumi-token")
    tokens.save(TrackerId.ANILIST, "anilist-token")
    bangumi = FakeTracker(TrackerId.BANGUMI)
    aniList = FakeTracker(TrackerId.ANILIST)
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun setup(): ItemSetup {
    val trackers = mapOf(TrackerId.BANGUMI to bangumi, TrackerId.ANILIST to aniList)
    val repository: HakoRepository = newRepository(database, FakeScheduler(), trackers, tokens)
    return ItemSetup(trackers = trackers, tokenStore = tokens, repository = repository)
  }

  private fun presenter(navigator: FakeNavigator = FakeNavigator(SearchScreen)): SearchPresenter =
    SearchPresenter(navigator, setup(), tokens)

  /** AC-34: a query is one search on the chosen tracker, and the rows carry cover and names. */
  @Test
  fun aQueryBecomesRowsWithACoverAndBothNames() = runTest {
    bangumi.searchResults =
      mapOf(
        QUERY to
          listOf(
            Candidate(
              remoteId = "1001",
              title = "中文标题一",
              alternateTitle = "Original Title One",
              coverUrl = COVER,
              titles = Titles(original = "Original Title One", localized = "中文标题一"),
            ),
          ),
      )
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)

      val found = awaitState { it.searched }

      val row = found.results.single()
      assertEquals("中文标题一", row.title)
      assertEquals("Original Title One", row.originalTitle)
      assertEquals(COVER, row.coverUrl)
      assertEquals(Kind.ANIME, row.kind)
      assertEquals(TrackerId.BANGUMI, row.tracker)
      assertEquals(listOf(TrackerId.BANGUMI to QUERY), bangumi.searches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-34: the tracker answered nothing, so the screen says "No results" rather than staying blank.
   */
  @Test
  fun anEmptyAnswerIsNoResults() = runTest {
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)

      val answered = awaitState { it.searched }

      assertTrue(answered.results.isEmpty())
      assertNull(answered.message)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-1: a tracker with no token is never asked, and the screen points at Accounts instead. */
  @Test
  fun aSignedOutTrackerAsksNothingAndOffersAccounts() = runTest {
    tokens.delete(TrackerId.BANGUMI)
    presenter().test {
      val signedOut = awaitState { it.signedOut }
      signedOut.eventSink(SearchScreen.Event.ChangeQuery(QUERY))
      signedOut.eventSink(SearchScreen.Event.Search)

      val asked = awaitState { it.message != null }

      assertTrue(asked.message.orEmpty().contains("Sign in"))
      assertTrue(bangumi.searches.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-34: the tapped result opens the add flow already filled with it, and nothing is written. */
  @Test
  fun tappingAResultOpensTheAddFlowWithThatPick() = runTest {
    bangumi.searchResults = mapOf(QUERY to listOf(Candidate("1001", "中文标题一", "Original Title One")))
    val navigator = FakeNavigator(SearchScreen)
    presenter(navigator).test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)
      awaitState { it.results.isNotEmpty() }

      events(SearchScreen.Event.Open("1001"))

      assertEquals(
        AddScreen(
          prefill = AddScreen.Prefill(TrackerId.BANGUMI, "1001", Kind.ANIME, "中文标题一"),
        ),
        navigator.awaitNextScreen(),
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  private suspend fun CircuitReceiveTurbine<SearchScreen.State>.awaitState(
    predicate: (SearchScreen.State) -> Boolean,
  ): SearchScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  private companion object {
    const val QUERY = "test-query"
    const val COVER = "https://example.invalid/cover.jpg"
  }
}
