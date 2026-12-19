package com.azusachino.hako.explore

import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.trackers.BangumiTracker
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * design.md §14 slices 1–2 from the screen's side: the first page loads behind the section header's
 * bar and fills the grid with live-shaped trending data (`MockEngine`, the fixture shaped from the
 * real response), a load-more asks the next offset and appends, a failed first page is §12's error
 * state whose Retry reloads it, and a tapped card opens exactly the flow a Global Search result
 * opens — the item when the collection links it, the prefilled Add & Track sheet otherwise. Slice 2
 * adds Kazumi's tag menu: choosing a tag swaps the grid to the tagged `/v0/search/subjects` source
 * and titles the section with the tag, *Popular* returns to trending, and a failed tagged page
 * retries on the tagged source.
 */
@RunWith(RobolectricTestRunner::class)
class ExplorePresenterTest {
  private lateinit var database: HakoDatabase

  @Before
  fun setUp() {
    database = newDatabase(RuntimeEnvironment.getApplication())
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun repository() = newRepository(database, FakeScheduler())

  private fun presenter(
    navigator: FakeNavigator = FakeNavigator(ExploreScreen),
    source: TrendingSource,
    repository: HakoRepository = repository(),
  ): ExplorePresenter = ExplorePresenter(navigator, source, repository)

  /**
   * Loading → content: the first page answers one page of 24 from offset 0 on the unauthenticated
   * host, and the cards carry the native title where the owner reads it (the Ui's headline), while
   * the row keeps the pick title search would record.
   */
  @Test
  fun theFirstPageLoadsBehindTheBarThenFillsTheGrid() = runTest {
    val fake = FakeTrending(OK to page(SUBJECT_ONE, SUBJECT_TWO))
    fake.hold()
    // The repository's own flow and the presenter's states arrive asynchronously; a loaded test
    // JVM can exceed turbine's 3s default between emissions, so every wait here gets a generous
    // window. The assertions are unchanged — only how long an emission may take to arrive.
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loading = awaitState { it.loading }
      assertTrue(loading.cards.isEmpty())
      assertFalse(loading.failed)

      fake.release()
      val loaded = awaitState { !it.loading && it.cards.size == 2 }
      // The owner reads native titles first (design.md §5.1): the original name is the headline.
      assertEquals("オリジナルタイトル一", loaded.cards[0].originalTitle)
      assertEquals("中文标题一", loaded.cards[0].title)
      assertEquals("Original Title Two", loaded.cards[1].originalTitle ?: loaded.cards[1].title)
      assertEquals(
        listOf("https://next.bgm.tv/p1/trending/subjects?type=2&limit=24&offset=0"),
        fake.requests,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** Load-more: the next ask carries the offset the pages have reached, and the page appends. */
  @Test
  fun loadMoreAsksTheNextOffsetAndAppendsThePage() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE, SUBJECT_TWO),
        OK to page(SUBJECT_THREE),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val state = awaitState { !it.loading && it.cards.size == 2 }
      state.eventSink(ExploreScreen.Event.LoadMore)

      val more = awaitState { it.cards.size == 3 && !it.loadingMore }
      assertEquals("1003", more.cards[2].remoteId)
      assertEquals(
        listOf(
          "https://next.bgm.tv/p1/trending/subjects?type=2&limit=24&offset=0",
          "https://next.bgm.tv/p1/trending/subjects?type=2&limit=24&offset=2",
        ),
        fake.requests,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Error → Retry (§12): a failed first page is the error state, and Retry reloads from offset 0.
   */
  @Test
  fun aFailedFirstPageShowsTheRetryStateAndRetryLoadsIt() = runTest {
    val fake =
      FakeTrending(
        HttpStatusCode.InternalServerError to "",
        OK to page(SUBJECT_ONE),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val failed = awaitState { it.failed && !it.loading }
      assertTrue(failed.cards.isEmpty())

      failed.eventSink(ExploreScreen.Event.Retry)
      val retried = awaitState { !it.failed && it.cards.size == 1 }
      assertEquals("1001", retried.cards[0].remoteId)
      assertEquals(
        listOf(
          "https://next.bgm.tv/p1/trending/subjects?type=2&limit=24&offset=0",
          "https://next.bgm.tv/p1/trending/subjects?type=2&limit=24&offset=0",
        ),
        fake.requests,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * A tapped card opens the flow a search result opens: the linked one its item, the untracked one
   * the Add & Track sheet with the pick search would have handed it (AC-58's names riding along).
   */
  @Test
  fun aTappedCardOpensTheFlowASearchResultOpens() = runTest {
    val repository = repository()
    repository.addItem(
      itemId = "item-1",
      title = "Tracked One",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(TrackerId.BANGUMI, "1001")),
      now = NOW,
    )
    val fake = FakeTrending(OK to page(SUBJECT_ONE, SUBJECT_TWO))
    val navigator = FakeNavigator(ExploreScreen)
    presenter(navigator, fake.source, repository).test(timeout = 60.seconds) {
      // The badge proves the repository's own flow has landed, the way search's badge test does;
      // sinking the tap from this state reads the collection the event will see.
      val state = awaitState { s ->
        !s.loading &&
          s.cards.size == 2 &&
          s.cards.first { it.remoteId == "1001" }.inCollection &&
          !s.cards.first { it.remoteId == "1002" }.inCollection
      }

      state.eventSink(ExploreScreen.Event.Open(TrackerId.BANGUMI, "1001"))
      assertEquals(ItemScreen("item-1"), navigator.awaitNextScreen())

      state.eventSink(ExploreScreen.Event.Open(TrackerId.BANGUMI, "1002"))
      val sheet = navigator.awaitNextScreen() as AddScreen
      assertEquals(TrackerId.BANGUMI, sheet.prefill?.tracker)
      assertEquals("1002", sheet.prefill?.remoteId)
      assertEquals(Kind.ANIME, sheet.prefill?.kind)
      // The pick title is the one search records (AC-9); the native name rides along as `original`.
      assertEquals("Original Title Two", sheet.prefill?.title)
      assertNull(sheet.prefill?.original)
      // AC-58: the subject's own names ride along even when only the native one was sent.
      assertEquals(
        AddScreen.Prefill.Names(original = "Original Title Two"),
        sheet.prefill?.names,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Slice 2: choosing a tag swaps the grid to the tagged source — the v0 search endpoint, paged
   * from offset 0 — and titles the section with the tag; the ask is unauthenticated and carries the
   * tag as the OpenAPI body's `filter` does.
   */
  @Test
  fun selectingATagSwapsToTheTaggedSourceAndTitlesTheSection() = runTest {
    val fake = FakeTrending(OK to page(SUBJECT_ONE), OK to subjects(TAGGED_SUBJECT_ONE))
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.loading && it.cards.size == 1 }
      assertNull(loaded.selectedTag)

      loaded.eventSink(ExploreScreen.Event.SelectTag("日常"))
      val tagged = awaitState { it.selectedTag == "日常" && !it.loading && it.cards.size == 1 }
      assertEquals("1001", tagged.cards[0].remoteId)
      assertEquals(
        listOf(
          "https://next.bgm.tv/p1/trending/subjects?type=2&limit=24&offset=0",
          "https://api.bgm.tv/v0/search/subjects?limit=24&offset=0",
        ),
        fake.requests,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** Slice 2: *Popular* returns the grid to the trending source, and the title with it. */
  @Test
  fun returningToPopularSwapsBackToTheTrendingSource() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE),
        OK to subjects(TAGGED_SUBJECT_ONE),
        OK to page(SUBJECT_TWO),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.loading && it.cards.size == 1 }
      loaded.eventSink(ExploreScreen.Event.SelectTag("日常"))
      awaitState { it.selectedTag == "日常" && !it.loading }

      loaded.eventSink(ExploreScreen.Event.SelectTag(null))
      val popular = awaitState {
        it.selectedTag == null && !it.loading && it.cards[0].remoteId == "1002"
      }
      assertEquals(1, popular.cards.size)
      assertEquals(
        listOf(
          "https://next.bgm.tv/p1/trending/subjects?type=2&limit=24&offset=0",
          "https://api.bgm.tv/v0/search/subjects?limit=24&offset=0",
          "https://next.bgm.tv/p1/trending/subjects?type=2&limit=24&offset=0",
        ),
        fake.requests,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Slice 2, §12: a failed tagged page is the error state, and Retry reloads the source on screen —
   * the tagged one, not trending.
   */
  @Test
  fun aFailedTaggedPageShowsTheRetryStateAndRetryReloadsTheTag() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE),
        HttpStatusCode.InternalServerError to "",
        OK to subjects(TAGGED_SUBJECT_ONE),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.loading && it.cards.size == 1 }
      loaded.eventSink(ExploreScreen.Event.SelectTag("日常"))
      val failed = awaitState { it.failed && it.selectedTag == "日常" && it.cards.isEmpty() }

      failed.eventSink(ExploreScreen.Event.Retry)
      val retried = awaitState { !it.failed && it.selectedTag == "日常" && it.cards.size == 1 }
      assertEquals("1001", retried.cards[0].remoteId)
      assertEquals(
        listOf(
          "https://next.bgm.tv/p1/trending/subjects?type=2&limit=24&offset=0",
          "https://api.bgm.tv/v0/search/subjects?limit=24&offset=0",
          "https://api.bgm.tv/v0/search/subjects?limit=24&offset=0",
        ),
        fake.requests,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  private suspend fun CircuitReceiveTurbine<ExploreScreen.State>.awaitState(
    predicate: (ExploreScreen.State) -> Boolean,
  ): ExploreScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  private companion object {
    val OK = HttpStatusCode.OK

    /** Two subjects of the live shape: one with everything, one with only a native name. */
    val SUBJECT_ONE =
      """{"id": 1001, "name": "オリジナルタイトル一", "nameCN": "中文标题一", "type": 2,""" +
        """ "images": {"large": "https://lain.bgm.tv/pic/cover/l/aa/bb/1001.jpg"}}"""

    val SUBJECT_TWO = """{"id": 1002, "name": "Original Title Two", "nameCN": ""}"""

    val SUBJECT_THREE = """{"id": 1003, "name": "オリジナルタイトル三", "nameCN": "中文标题三", "type": 2}"""

    fun page(vararg subjects: String): String =
      """{"data": [${entries(*subjects)}], "total": ${subjects.size}}"""

    fun entries(vararg subjects: String): String =
      subjects.joinToString(",") { subject -> """{"subject": $subject, "count": 1}""" }

    /** The v0 subjects a tagged page answers: `name_cn`, where the p1 page writes `nameCN`. */
    fun subjects(vararg subjects: String): String =
      """{"data": [${subjects.joinToString(",")}], "total": ${subjects.size}}"""

    /** One tagged subject of the live v0 shape, with everything: names, cover, episode count. */
    val TAGGED_SUBJECT_ONE =
      """{"id": 1001, "name": "オリジナルタイトル一", "name_cn": "中文标题一", "type": 2,""" +
        """ "eps": 12, "images": {"large": "https://lain.bgm.tv/pic/cover/l/aa/bb/1001.jpg"}}"""
  }
}

/**
 * The trending host on a `MockEngine`: the queued replies go out in order, every request is
 * recorded, and the first answer can be held behind [hold] so a test can watch the loading state.
 * The answers are the real client's to read — this is the network, faked, not a stubbed port.
 */
private class FakeTrending(vararg replies: Pair<HttpStatusCode, String>) {
  private val queue = ArrayDeque(replies.toList())
  private var gate: CompletableDeferred<Unit>? = null
  val requests = mutableListOf<String>()

  private val engine = MockEngine { request ->
    requests += request.url.toString()
    gate?.await()
    val (status, body) =
      queue.removeFirstOrNull() ?: error("unexpected trending ask ${request.url}")
    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
  }

  private val client = BangumiTracker(engine)

  val source =
    object : TrendingSource {
      override suspend fun trending(limit: Int, offset: Int) = client.trending(limit, offset)

      override suspend fun tagged(tag: String, limit: Int, offset: Int) =
        client.tagged(tag, limit, offset)
    }

  /** Holds every answer until [release], so the loading state is observable. */
  fun hold() {
    gate = CompletableDeferred()
  }

  fun release() {
    gate?.complete(Unit)
  }
}
