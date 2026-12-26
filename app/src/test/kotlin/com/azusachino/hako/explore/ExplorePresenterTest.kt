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
import com.azusachino.hako.item.WorkScreen
import com.azusachino.hako.trackers.AniListTracker
import com.azusachino.hako.trackers.BangumiTracker
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HeadersBuilder
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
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
 * design.md §14 slices 1–3 from the screen's side: the first page loads behind the section header's
 * bar and fills the grid with live-shaped trending data (`MockEngine`, the fixture shaped from the
 * real response), a load-more asks the next offset and appends, a failed first page is §12's error
 * state whose Retry reloads it, and a tapped card opens exactly the flow a Global Search result
 * opens — the item when the collection links it, the prefilled Add & Track sheet otherwise. Slice 2
 * adds Kazumi's tag menu: choosing a tag swaps the grid to the tagged `/v0/search/subjects` source
 * and titles the section with the tag, *Popular* returns to trending, and a failed tagged page
 * retries on the tagged source. Slice 3 adds the calendar: one read of `/p1/calendar` defaulting to
 * today (a fixed clock), a day switch redrawing the row locally, and a failed calendar whose Retry
 * alone — the trending grid stays up. Slice 4 adds AniList trending as the grid's second source
 * (design.md §5.3): the source switch swaps to AniList's pages and its title, switching back keeps
 * the selected tag, a failed AniList page retries on AniList, and an AniList card's tap routes to
 * the AniList tracker's flow. The owner's rate limit (phone review 2026-12-20) adds §12's wording:
 * a 429's `Retry-After` counts down and ends in one automatic retry, a dead network says the owner
 * is offline, and the session's pages come back across a source swap or a tab revisit without a
 * second ask.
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
    clock: Clock = CLOCK,
    cache: ExploreSessionCache = ExploreSessionCache(),
    calendar: ExploreCalendar = ExploreCalendar(source, cache),
  ): ExplorePresenter = ExplorePresenter(navigator, source, repository, clock, cache, calendar)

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
      // The owner reads native titles first (design.md §5.1): the native name headlines the card
      // and the localized one stays on the row for the flow the tap opens.
      assertEquals("オリジナルタイトル一", loaded.cards[0].title)
      assertEquals("中文标题一", loaded.cards[0].originalTitle)
      assertEquals("Original Title Two", loaded.cards[1].title)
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
   * Error → Retry (§12): a failed first page is the error state — rule 10's transient case reads as
   * the owner being offline — and Retry reloads from offset 0.
   */
  @Test
  fun aFailedFirstPageShowsTheRetryStateAndRetryLoadsIt() = runTest {
    val fake =
      FakeTrending(
        networkDown(),
        OK to page(SUBJECT_ONE),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val failed = awaitState { it.failed && !it.loading }
      assertTrue(failed.cards.isEmpty())
      assertEquals("You're offline", failed.error?.message)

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
   * A tapped card opens the work's own page (owner request 2026-12-20): the linked one its item,
   * the untracked one the detail page carrying the pick search would have handed the sheet (AC-58's
   * names riding along) — whose *Add to tracking* opens that sheet.
   */
  @Test
  fun aTappedCardOpensTheWorkPageOrTheItemItLinks() = runTest {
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
      val work = navigator.awaitNextScreen() as WorkScreen
      assertEquals(TrackerId.BANGUMI, work.tracker)
      assertEquals("1002", work.remoteId)
      assertEquals(Kind.ANIME, work.pick.kind)
      // The headline is the tapped row's own — the native name first — while the pick keeps the
      // tracker's own name (AC-9), with the original-language name as `original`, the key queryFor
      // asks a Bangumi pick's counterparts by.
      assertEquals("Original Title Two", work.title)
      assertEquals("Original Title Two", work.pick.title)
      assertEquals("Original Title Two", work.pick.original)
      // AC-58: the subject's own names ride along even when only the native one was sent.
      assertEquals(AddScreen.Prefill.Names(original = "Original Title Two"), work.pick.names)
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
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.loading && it.cards.size == 1 }
      loaded.eventSink(ExploreScreen.Event.SelectTag("日常"))
      awaitState { it.selectedTag == "日常" && !it.loading }

      loaded.eventSink(ExploreScreen.Event.SelectTag(null))
      // The session holds trending's page, so *Popular* restores it and asks for nothing (owner
      // review 2026-12-20: don't spend the limit twice on pages already on screen).
      val popular = awaitState {
        it.selectedTag == null && !it.loading && it.cards[0].remoteId == "1001"
      }
      assertEquals(1, popular.cards.size)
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

  /**
   * AC-91: choosing a period on Bangumi sends the documented `air_date` range — combined with a
   * chosen tag and without a `tag` key when none is chosen — titles the section with it, restarts
   * paging, and *Any time* restores the original trending snapshot without another ask.
   */
  @Test
  fun selectingAPeriodOnBangumiSendsItsAirDateRangeAndAnyTimeClearsIt() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE),
        OK to subjects(TAGGED_SUBJECT_ONE),
        OK to subjects(TAGGED_SUBJECT_ONE),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.loading && it.cards.size == 1 }
      assertEquals("Trending on Bangumi", loaded.sectionTitle)
      assertTrue(loaded.years.contains(2026))
      assertEquals(loaded.years.sortedDescending(), loaded.years)

      loaded.eventSink(
        ExploreScreen.Event.SelectPeriod(
          ExploreScreen.Period(2026, ExploreScreen.Season.FALL),
        ),
      )
      val fall = awaitState {
        it.period == ExploreScreen.Period(2026, ExploreScreen.Season.FALL) &&
          !it.loading &&
          it.cards.size == 1
      }
      assertEquals("Fall 2026 on Bangumi", fall.sectionTitle)
      val fallBody = fake.bodies.last()
      assertTrue(fallBody, fallBody.contains("\"air_date\":[\">=2026-10-01\",\"<2027-01-01\"]"))
      assertFalse(fallBody, fallBody.contains("\"tag\""))

      fall.eventSink(ExploreScreen.Event.SelectPeriod(ExploreScreen.Period(2026)))
      val year = awaitState {
        it.period == ExploreScreen.Period(2026) && !it.loading && it.cards.size == 1
      }
      assertEquals("2026 on Bangumi", year.sectionTitle)
      val yearBody = fake.bodies.last()
      assertTrue(yearBody, yearBody.contains("\"air_date\":[\">=2026-01-01\",\"<2027-01-01\"]"))

      year.eventSink(ExploreScreen.Event.SelectPeriod(null))
      val anyTime = awaitState {
        it.period == null && !it.loading && it.cards[0].remoteId == "1001"
      }
      assertEquals("Trending on Bangumi", anyTime.sectionTitle)
      // The initial trending page came back from the session, not the wire.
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

  /**
   * AC-91: the Bangumi air-date bounds are ISO `YYYY-MM-DD` Latin digits under a device locale that
   * uses native digits — never locale-formatted numerals the API cannot read.
   */
  @Test
  fun periodBoundsUseIsoLatinDigitsUnderAnArabicLocale() = runTest {
    val previous = Locale.getDefault()
    Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"))
    try {
      val fake =
        FakeTrending(
          OK to page(SUBJECT_ONE),
          OK to subjects(TAGGED_SUBJECT_ONE),
        )
      presenter(source = fake.source).test(timeout = 60.seconds) {
        val loaded = awaitState { !it.loading && it.cards.size == 1 }
        loaded.eventSink(
          ExploreScreen.Event.SelectPeriod(
            ExploreScreen.Period(2026, ExploreScreen.Season.FALL),
          ),
        )
        awaitState {
          it.period == ExploreScreen.Period(2026, ExploreScreen.Season.FALL) &&
            !it.loading &&
            it.cards.size == 1
        }
        val body = fake.bodies.last()
        assertTrue(body, body.contains("\"air_date\":[\">=2026-10-01\",\"<2027-01-01\"]"))
        cancelAndIgnoreRemainingEvents()
      }
    } finally {
      Locale.setDefault(previous)
    }
  }

  /** AC-91: a chosen tag and a period combine in one Bangumi filter and one title. */
  @Test
  fun aTagAndAPeriodCombineInTheFilterAndTheTitle() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE),
        OK to subjects(TAGGED_SUBJECT_ONE),
        OK to subjects(TAGGED_SUBJECT_ONE),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.loading && it.cards.size == 1 }
      loaded.eventSink(ExploreScreen.Event.SelectTag("日常"))
      awaitState { it.selectedTag == "日常" && !it.loading && it.cards.size == 1 }

      loaded.eventSink(
        ExploreScreen.Event.SelectPeriod(
          ExploreScreen.Period(2026, ExploreScreen.Season.WINTER),
        ),
      )
      val state = awaitState {
        it.selectedTag == "日常" &&
          it.period == ExploreScreen.Period(2026, ExploreScreen.Season.WINTER) &&
          !it.loading &&
          it.cards.size == 1
      }
      assertEquals("日常 · Winter 2026", state.sectionTitle)
      val body = fake.bodies.last()
      assertTrue(body, body.contains("\"tag\":[\"日常\"]"))
      assertTrue(body, body.contains("\"air_date\":[\">=2026-01-01\",\"<2026-04-01\"]"))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-91: on AniList a season sends `season` and `seasonYear`, a whole year `seasonYear` alone,
   * each period restarts paging, and each keeps its own session snapshot — never one period's cards
   * under another.
   */
  @Test
  fun selectingAPeriodOnAniListSendsSeasonAndYearAndCachesEachPeriod() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE),
        aniListReplies =
          listOf(
            OK to anilistPage(ANILIST_MEDIA_ONE),
            OK to anilistPage(ANILIST_MEDIA_TWO),
            OK to anilistPage(ANILIST_MEDIA_ONE),
          ),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.loading && it.cards.size == 1 }
      loaded.eventSink(ExploreScreen.Event.SelectSource(ExploreScreen.Source.ANILIST))
      awaitState {
        it.source == ExploreScreen.Source.ANILIST && !it.loading && it.cards.size == 1
      }
      val trendingBody = fake.bodies.last()
      assertFalse(trendingBody, trendingBody.contains("seasonYear"))

      loaded.eventSink(
        ExploreScreen.Event.SelectPeriod(
          ExploreScreen.Period(2026, ExploreScreen.Season.SPRING),
        ),
      )
      val spring = awaitState {
        it.source == ExploreScreen.Source.ANILIST &&
          it.period == ExploreScreen.Period(2026, ExploreScreen.Season.SPRING) &&
          !it.loading &&
          it.cards.size == 1 &&
          it.cards[0].remoteId == "3002"
      }
      assertEquals("Spring 2026 on AniList", spring.sectionTitle)
      val springBody = fake.bodies.last()
      assertTrue(springBody, springBody.contains("\"season\":\"SPRING\""))
      assertTrue(springBody, springBody.contains("\"seasonYear\":2026"))

      spring.eventSink(ExploreScreen.Event.SelectPeriod(ExploreScreen.Period(2026)))
      val year = awaitState {
        it.period == ExploreScreen.Period(2026) &&
          !it.loading &&
          it.cards.size == 1 &&
          it.cards[0].remoteId == "3001"
      }
      assertEquals("2026 on AniList", year.sectionTitle)
      val yearBody = fake.bodies.last()
      assertTrue(yearBody, yearBody.contains("\"seasonYear\":2026"))
      assertFalse(yearBody, yearBody.contains("\"season\""))

      year.eventSink(
        ExploreScreen.Event.SelectPeriod(
          ExploreScreen.Period(2026, ExploreScreen.Season.SPRING),
        ),
      )
      awaitState {
        it.period == ExploreScreen.Period(2026, ExploreScreen.Season.SPRING) &&
          !it.loading &&
          it.cards[0].remoteId == "3002"
      }
      assertEquals(3, fake.aniListRequests.size)
      cancelAndIgnoreRemainingEvents()
    }
  }

  private suspend fun CircuitReceiveTurbine<ExploreScreen.State>.awaitState(
    predicate: (ExploreScreen.State) -> Boolean,
  ): ExploreScreen.State {
    repeat(50) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    // A rate limit's countdown writes one state a second; a 32s wait alone is 32 emissions, so the
    // window clears the whole countdown and the reads behind it.
    throw AssertionError("No emitted state matched after 50 items")
  }

  /**
   * Slice 4: the source switch swaps the grid to AniList's trending — its own pages, its title, the
   * AniList tracker on every row — and load-more asks the next page (the switch reset the paging),
   * the romaji name headlining a media that sent no native one.
   */
  @Test
  fun selectingAniListSwapsTheSourceItsTitleAndItsPages() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE),
        aniListReplies =
          listOf(
            OK to anilistPage(ANILIST_MEDIA_ONE),
            OK to anilistPage(ANILIST_MEDIA_TWO),
          ),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.loading && it.cards.size == 1 }
      assertEquals(ExploreScreen.Source.BANGUMI, loaded.source)
      assertEquals("Trending on Bangumi", loaded.sectionTitle)

      loaded.eventSink(ExploreScreen.Event.SelectSource(ExploreScreen.Source.ANILIST))
      val aniList = awaitState {
        it.source == ExploreScreen.Source.ANILIST &&
          !it.loading &&
          it.sectionTitle == "Trending on AniList" &&
          it.cards.size == 1
      }
      assertEquals(TrackerId.ANILIST, aniList.cards[0].tracker)
      assertEquals("アニリストタイトル一", aniList.cards[0].title)
      assertEquals(
        listOf(
          "https://next.bgm.tv/p1/trending/subjects?type=2&limit=24&offset=0",
          "https://graphql.anilist.co",
        ),
        fake.requests + fake.aniListRequests,
      )

      aniList.eventSink(ExploreScreen.Event.LoadMore)
      val more = awaitState { it.cards.size == 2 && !it.loadingMore }
      assertEquals("3002", more.cards[1].remoteId)
      assertEquals("Romaji Only Two", more.cards[1].title)
      assertEquals(2, fake.aniListRequests.size)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Slice 4: switching back to Bangumi keeps the selected tag — the tag menu is Bangumi's own
   * control — and the grid restores the tagged source's session snapshot, the title reading the tag
   * again and no second ask going out for pages already on screen (owner review 2026-12-20).
   */
  @Test
  fun returningToBangumiKeepsTheSelectedTag() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE),
        OK to subjects(TAGGED_SUBJECT_ONE),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.loading && it.cards.size == 1 }
      loaded.eventSink(ExploreScreen.Event.SelectTag("日常"))
      val tagged = awaitState { it.selectedTag == "日常" && !it.loading && it.cards.size == 1 }

      tagged.eventSink(ExploreScreen.Event.SelectSource(ExploreScreen.Source.ANILIST))
      val aniList = awaitState {
        it.source == ExploreScreen.Source.ANILIST && !it.loading && it.cards.isEmpty()
      }
      assertEquals("Trending on AniList", aniList.sectionTitle)

      aniList.eventSink(ExploreScreen.Event.SelectSource(ExploreScreen.Source.BANGUMI))
      val back = awaitState {
        it.source == ExploreScreen.Source.BANGUMI &&
          !it.loading &&
          it.selectedTag == "日常" &&
          it.sectionTitle == "日常" &&
          it.cards.size == 1
      }
      assertEquals("1001", back.cards[0].remoteId)
      // The tagged page came from the session, not the wire.
      assertEquals(
        listOf(
          "https://next.bgm.tv/p1/trending/subjects?type=2&limit=24&offset=0",
          "https://api.bgm.tv/v0/search/subjects?limit=24&offset=0",
        ),
        fake.requests,
      )
      assertEquals(listOf("https://graphql.anilist.co"), fake.aniListRequests)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The session keys each source by its own dimension — AniList's trending read has no tag — so a
   * Bangumi tag picked while away never misses AniList's snapshot: the grid AniList already sent
   * comes back on the swap, and the limit is not spent on pages already on screen.
   */
  @Test
  fun aTagPickedBetweenAniListVisitsDoesNotRefetchAniList() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE),
        OK to subjects(TAGGED_SUBJECT_ONE),
        aniListReplies = listOf(OK to anilistPage(ANILIST_MEDIA_ONE)),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.loading && it.cards.size == 1 }
      loaded.eventSink(ExploreScreen.Event.SelectSource(ExploreScreen.Source.ANILIST))
      val aniList = awaitState {
        it.source == ExploreScreen.Source.ANILIST && !it.loading && it.cards.size == 1
      }
      assertEquals("3001", aniList.cards[0].remoteId)

      aniList.eventSink(ExploreScreen.Event.SelectSource(ExploreScreen.Source.BANGUMI))
      val bangumi = awaitState {
        it.source == ExploreScreen.Source.BANGUMI && !it.loading && it.cards.size == 1
      }
      bangumi.eventSink(ExploreScreen.Event.SelectTag("日常"))
      val tagged = awaitState { it.selectedTag == "日常" && !it.loading && it.cards.size == 1 }
      assertEquals("1001", tagged.cards[0].remoteId)

      tagged.eventSink(ExploreScreen.Event.SelectSource(ExploreScreen.Source.ANILIST))
      val again = awaitState {
        it.source == ExploreScreen.Source.ANILIST && !it.loading && it.cards.size == 1
      }
      assertEquals("3001", again.cards[0].remoteId)
      // AniList was asked for its first page only: the tag kept across the swaps never keyed it.
      assertEquals(1, fake.aniListRequests.size)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Slice 4, §12: a failed AniList page is the error state, and Retry reloads the source on screen
   * — AniList's trending, not Bangumi's.
   */
  @Test
  fun aFailedAniListPageShowsTheRetryStateAndRetryReloadsAniList() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE),
        aniListReplies =
          listOf(
            HttpStatusCode.InternalServerError to "",
            OK to anilistPage(ANILIST_MEDIA_ONE),
          ),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.loading && it.cards.size == 1 }
      loaded.eventSink(ExploreScreen.Event.SelectSource(ExploreScreen.Source.ANILIST))
      val failed = awaitState {
        it.failed && it.source == ExploreScreen.Source.ANILIST && it.cards.isEmpty()
      }

      failed.eventSink(ExploreScreen.Event.Retry)
      val retried = awaitState {
        !it.failed && it.source == ExploreScreen.Source.ANILIST && it.cards.size == 1
      }
      assertEquals("3001", retried.cards[0].remoteId)
      assertEquals(2, fake.aniListRequests.size)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Slice 4: an AniList card's tap opens exactly the flow an AniList Global Search result opens —
   * the linked item through the AniList link, the untracked one the prefilled sheet naming the
   * AniList tracker.
   */
  @Test
  fun aTappedAniListCardRoutesToTheAniListTracker() = runTest {
    val repository = repository()
    repository.addItem(
      itemId = "item-1",
      title = "Tracked One",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(TrackerId.ANILIST, "3001")),
      now = NOW,
    )
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE),
        aniListReplies = listOf(OK to anilistPage(ANILIST_MEDIA_ONE, ANILIST_MEDIA_TWO)),
      )
    val navigator = FakeNavigator(ExploreScreen)
    presenter(navigator, fake.source, repository).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.loading && it.cards.size == 1 }
      loaded.eventSink(ExploreScreen.Event.SelectSource(ExploreScreen.Source.ANILIST))
      val state = awaitState { s ->
        !s.loading &&
          s.source == ExploreScreen.Source.ANILIST &&
          s.cards.size == 2 &&
          s.cards.first { it.remoteId == "3001" }.inCollection &&
          !s.cards.first { it.remoteId == "3002" }.inCollection
      }

      state.eventSink(ExploreScreen.Event.Open(TrackerId.ANILIST, "3001"))
      assertEquals(ItemScreen("item-1"), navigator.awaitNextScreen())

      state.eventSink(ExploreScreen.Event.Open(TrackerId.ANILIST, "3002"))
      val work = navigator.awaitNextScreen() as WorkScreen
      assertEquals(TrackerId.ANILIST, work.tracker)
      assertEquals("3002", work.remoteId)
      assertEquals(Kind.ANIME, work.pick.kind)
      // The pick title is the one search records (AC-9): AniList's romaji-or-english name; the
      // headline is the tapped row's own.
      assertEquals("Romaji Only Two", work.title)
      assertEquals("Romaji Only Two", work.pick.title)
      assertNull(work.pick.original)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Slice 3: the calendar loads behind its own bar and opens on today — a fixed clock says
   * 2026-01-14, a Wednesday, so the selector defaults to Bangumi day key 3 and the row under it is
   * Wednesday's own subjects, the native title first (the owner's preference).
   */
  @Test
  fun theCalendarLoadsAndDefaultsToToday() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE),
        calendarReplies =
          listOf(
            OK to
              calendar(
                3 to calendarEntry(CAL_SUBJECT_WEDNESDAY),
                1 to calendarEntry(CAL_SUBJECT_MONDAY),
              ),
          ),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.calendar.loading && it.calendar.days.isNotEmpty() }
      assertEquals(3, loaded.calendar.today)
      assertEquals(3, loaded.calendar.selectedDay)
      assertEquals("1003", loaded.calendar.days[3]?.single()?.remoteId)
      assertEquals("オリジナルタイトル三", loaded.calendar.days[3]?.single()?.title)
      assertEquals("中文标题三", loaded.calendar.days[3]?.single()?.originalTitle)
      // Monday was sent and is kept for its own day, never merged into today's row.
      assertEquals("1001", loaded.calendar.days[1]?.single()?.remoteId)
      assertEquals(listOf("https://next.bgm.tv/p1/calendar"), fake.calendarRequests)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Slice 3: a day switch redraws the row from the week already in memory — Friday's subjects
   * replace today's — and a day the answer omitted entirely reads as the empty day.
   */
  @Test
  fun switchingDaySwapsTheRow() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE),
        calendarReplies =
          listOf(
            OK to
              calendar(
                3 to calendarEntry(CAL_SUBJECT_WEDNESDAY),
                5 to calendarEntry(CAL_SUBJECT_FRIDAY),
                // Day 7 airs nothing and the answer omits the key entirely.
              ),
          ),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.calendar.loading && it.calendar.days.isNotEmpty() }

      loaded.eventSink(ExploreScreen.Event.SelectDay(5))
      val friday = awaitState { it.calendar.selectedDay == 5 && !it.calendar.loading }
      assertEquals("1005", friday.calendar.days[5]?.single()?.remoteId)

      loaded.eventSink(ExploreScreen.Event.SelectDay(7))
      val sunday = awaitState { it.calendar.selectedDay == 7 && !it.calendar.loading }
      assertTrue(sunday.calendar.days[7].isNullOrEmpty())

      // Selecting a day is a local redraw: the one calendar read was asked once.
      assertEquals(listOf("https://next.bgm.tv/p1/calendar"), fake.calendarRequests)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Slice 3, §12: a failed calendar is its own error state whose Retry reloads `/p1/calendar` alone
   * — the trending grid, already on screen, stays untouched.
   */
  @Test
  fun aFailedCalendarRetriesAloneAndLeavesTrendingUp() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE, SUBJECT_TWO),
        calendarReplies =
          listOf(
            HttpStatusCode.InternalServerError to "",
            OK to calendar(3 to calendarEntry(CAL_SUBJECT_WEDNESDAY)),
          ),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val failed = awaitState {
        it.calendar.failed && !it.calendar.loading && !it.failed && it.cards.size == 2
      }

      failed.eventSink(ExploreScreen.Event.RetryCalendar)
      val retried = awaitState { !it.calendar.failed && it.calendar.days.isNotEmpty() }
      assertEquals("1003", retried.calendar.days[3]?.single()?.remoteId)
      assertEquals(2, retried.cards.size)
      assertEquals(
        listOf(
          "https://next.bgm.tv/p1/calendar",
          "https://next.bgm.tv/p1/calendar",
        ),
        fake.calendarRequests,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The owner's rate limit (phone review 2026-12-20): a Bangumi 429 naming `Retry-After: 32` puts
   * the countdown sentence on screen, ticks its seconds down, and the grid loads on its own when
   * they elapse — the one automatic retry, no Retry tap involved.
   */
  @Test
  fun aRateLimitedFirstPageCountsDownAndRetriesItselfOnce() = runTest {
    val fake =
      FakeTrending(
        Reply(HttpStatusCode.TooManyRequests, "", retryAfter = "32"),
        OK to page(SUBJECT_ONE),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val failed = awaitState { it.failed && it.error != null && !it.loading }
      // The countdown may tick before this emission is observed, so the seconds are read as a
      // range; the sentence itself — tracker named, retrying — is exact.
      val limit = requireNotNull(failed.error)
      assertTrue(limit.message.startsWith("Bangumi is busy. Retrying in "))
      assertTrue(limit.retryAfterSeconds in 1..32)
      assertTrue(limit.autoRetrying)

      // The countdown ticks one second at a time (the test scheduler's virtual time drives it).
      val ticking = awaitState { (it.error?.retryAfterSeconds ?: 0) < 32 }
      assertTrue(requireNotNull(ticking.error).retryAfterSeconds in 1..31)

      val loaded = awaitState { !it.failed && it.cards.size == 1 }
      assertNull(loaded.error)
      assertEquals("1001", loaded.cards[0].remoteId)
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
   * The one automatic retry running into the same rate limit stops the countdown: the sentence
   * names the way forward — the Retry button — and no second automatic retry is scheduled.
   */
  @Test
  fun aSecondRateLimitLeavesTheRetryButtonAndNothingAutomatic() = runTest {
    val fake =
      FakeTrending(
        Reply(HttpStatusCode.TooManyRequests, "", retryAfter = "32"),
        Reply(HttpStatusCode.TooManyRequests, "", retryAfter = "32"),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      awaitState { it.failed && it.error?.autoRetrying == true }

      val spent = awaitState { it.failed && it.error != null && it.error.autoRetrying == false }
      assertEquals("Bangumi is busy. Try again shortly.", spent.error?.message)
      assertEquals(0, spent.error?.retryAfterSeconds)
      // Two asks went out — the first read and its one automatic retry — and nothing more.
      assertEquals(2, fake.requests.size)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** The rate-limit sentence names the tracker that sent it: AniList's own 429. */
  @Test
  fun aRateLimitedAniListPageNamesAniListAndRetriesItself() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE),
        aniListReplies =
          listOf(
            Reply(HttpStatusCode.TooManyRequests, "", retryAfter = "32"),
            OK to anilistPage(ANILIST_MEDIA_ONE),
          ),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.loading && it.cards.size == 1 }
      loaded.eventSink(ExploreScreen.Event.SelectSource(ExploreScreen.Source.ANILIST))
      val failed = awaitState {
        it.failed &&
          it.source == ExploreScreen.Source.ANILIST &&
          it.cards.isEmpty() &&
          it.error != null
      }
      // Conflation may tick the countdown before this emission lands; the exact seconds live in
      // the Bangumi countdown test. The sentence names the tracker that answered 429.
      val limit = requireNotNull(failed.error)
      assertTrue(limit.message.startsWith("AniList is busy. Retrying in "))
      assertTrue(limit.autoRetrying)

      val retried = awaitState {
        !it.failed && it.source == ExploreScreen.Source.ANILIST && it.cards.size == 1
      }
      assertEquals("3001", retried.cards[0].remoteId)
      assertEquals(2, fake.aniListRequests.size)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * §12's wording map: a dead network says the owner is offline; a request the tracker refused or a
   * server error — neither offline nor rate-limited — says the section could not load. Neither
   * schedules an automatic retry; Retry is the way forward for both.
   */
  @Test
  fun anUnreachableNetworkSaysOfflineAndAnythingElseSaysItCouldNotLoad() = runTest {
    val fake =
      FakeTrending(
        networkDown(),
        HttpStatusCode.Forbidden to "",
        HttpStatusCode.InternalServerError to "",
        OK to page(SUBJECT_ONE),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val offline = awaitState { it.failed && !it.loading }
      assertEquals("You're offline", offline.error?.message)
      assertEquals(0, offline.error?.retryAfterSeconds)

      offline.eventSink(ExploreScreen.Event.Retry)
      val rejected = awaitState { it.failed && it.error?.message == "Couldn't load trending" }
      rejected.eventSink(ExploreScreen.Event.Retry)
      awaitState { it.loading }
      val serverError = awaitState { it.failed && !it.loading }
      assertEquals("Couldn't load trending", serverError.error?.message)
      serverError.eventSink(ExploreScreen.Event.Retry)
      val loaded = awaitState { !it.failed && it.cards.size == 1 }
      assertEquals("1001", loaded.cards[0].remoteId)
      assertEquals(4, fake.requests.size)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** The calendar's rate limit counts down to its own one automatic retry, alone (§5.2, §12). */
  @Test
  fun aRateLimitedCalendarCountsDownAndRetriesItself() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE),
        calendarReplies =
          listOf(
            Reply(HttpStatusCode.TooManyRequests, "", retryAfter = "32"),
            OK to calendar(3 to calendarEntry(CAL_SUBJECT_WEDNESDAY)),
          ),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val failed = awaitState {
        it.calendar.failed && !it.calendar.loading && !it.failed && it.cards.size == 1
      }
      assertTrue(
        requireNotNull(failed.calendar.error).message.startsWith("Bangumi is busy. Retrying in "),
      )

      val retried = awaitState { !it.calendar.failed && it.calendar.days.isNotEmpty() }
      assertEquals("1003", retried.calendar.days[3]?.single()?.remoteId)
      assertEquals(
        listOf("https://next.bgm.tv/p1/calendar", "https://next.bgm.tv/p1/calendar"),
        fake.calendarRequests,
      )
      // The grid's page was answered once and never asked again.
      assertEquals(1, fake.requests.size)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The session is the app's, not the tab's: a second presenter — the way a tab revisit builds one
   * — restores the grid's pages and the week from the cache it shares, asking for nothing.
   */
  @Test
  fun aTabRevisitRestoresTheSessionInsteadOfRefetching() = runTest {
    val cache = ExploreSessionCache()
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE, SUBJECT_TWO),
        calendarReplies = listOf(OK to calendar(3 to calendarEntry(CAL_SUBJECT_WEDNESDAY))),
      )
    presenter(source = fake.source, cache = cache).test(timeout = 60.seconds) {
      awaitState { !it.loading && it.cards.size == 2 && it.calendar.days.isNotEmpty() }
      cancelAndIgnoreRemainingEvents()
    }

    presenter(source = fake.source, cache = cache).test(timeout = 60.seconds) {
      val restored = awaitState {
        !it.loading && it.cards.size == 2 && it.calendar.days.isNotEmpty()
      }
      assertEquals("1001", restored.cards[0].remoteId)
      assertEquals("1003", restored.calendar.days[3]?.single()?.remoteId)
      cancelAndIgnoreRemainingEvents()
    }

    // One trending ask, one calendar ask: the second visit spent nothing.
    assertEquals(1, fake.requests.size)
    assertEquals(1, fake.calendarRequests.size)
  }

  /** Retry is the one way a cached grid refreshes: it asks the network even when pages are held. */
  @Test
  fun retryBypassesTheSessionAndAsksAgain() = runTest {
    val fake =
      FakeTrending(
        OK to page(SUBJECT_ONE),
        OK to page(SUBJECT_TWO),
      )
    presenter(source = fake.source).test(timeout = 60.seconds) {
      val loaded = awaitState { !it.loading && it.cards.size == 1 }

      loaded.eventSink(ExploreScreen.Event.Retry)
      val refreshed = awaitState {
        !it.loading && it.cards.size == 1 && it.cards[0].remoteId == "1002"
      }
      assertEquals("1002", refreshed.cards[0].remoteId)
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

    /** One p1 calendar entry list — the wrappers a `/p1/calendar` day key maps to. */
    fun calendarEntry(vararg subjects: String): String =
      """[${subjects.joinToString(",") { subject ->
        """{"subject": $subject, "watchers": 1}"""
      }}]"""

    /** One `/p1/calendar` answer: day keys (`1` Monday .. `7` Sunday) to each day's entry list. */
    fun calendar(vararg days: Pair<Int, String>): String =
      days.joinToString(",", prefix = "{", postfix = "}") { (day, list) -> "\"$day\": $list" }

    /** One p1 calendar subject of the live shape: camelCase `nameCN`, the widest cover. */
    val CAL_SUBJECT_WEDNESDAY =
      """{"id": 1003, "name": "オリジナルタイトル三", "nameCN": "中文标题三", "type": 2,""" +
        """ "images": {"large": "https://lain.bgm.tv/pic/cover/l/cc/dd/1003.jpg"}}"""

    val CAL_SUBJECT_MONDAY = """{"id": 1001, "name": "オリジナルタイトル一", "nameCN": ""}"""

    val CAL_SUBJECT_FRIDAY = """{"id": 1005, "name": "オリジナルタイトル五", "nameCN": "中文标题五"}"""

    /** A fixed clock: 2026-01-14 is a Wednesday, so today's Bangumi day key is 3. */
    val CLOCK = Clock.fixed(Instant.parse("2026-01-14T12:00:00Z"), ZoneId.of("UTC"))

    /**
     * Slice 4: one AniList `Page` answer of the live shape (shaped from a read-only `POST
     * https://graphql.anilist.co` trending ask), the media list possibly empty.
     */
    fun anilistPage(vararg media: String): String =
      """{"data": {"Page": {"media": [${media.joinToString(",")}]}}}"""

    /**
     * One trending media of the live shape: names per language, both cover sizes, the episode
     * count. The first carries a native name, the second only a romaji one — the headline is the
     * native title first, falling back to the romaji one (the owner's preference, §5.3).
     */
    val ANILIST_MEDIA_ONE =
      """{"id": 3001, "title": {"native": "アニリストタイトル一", "romaji": "AniList Title One", "english": null},""" +
        """ "coverImage": {"extraLarge": "https://s4.anilist.co/file/anilistcdn/media/anime/cover/large/bx3001.jpg",""" +
        """ "large": null}, "episodes": 12}"""

    val ANILIST_MEDIA_TWO =
      """{"id": 3002, "title": {"native": "", "romaji": "Romaji Only Two", "english": null},""" +
        """ "coverImage": {"extraLarge": null, "large": null}, "episodes": null}"""
  }
}

/**
 * The trending hosts on a `MockEngine`: the queued replies go out in order, every request is
 * recorded, and the first answer can be held behind [hold] so a test can watch the loading state.
 * Each endpoint pops its own queue — the calendar's, AniList GraphQL's, and Bangumi's trending and
 * tagged reads — so the answers never swap across hosts, however the reads interleave. The answers
 * are the real clients' to read — this is the network, faked, not a stubbed port.
 */
private class FakeTrending(
  vararg replies: Reply,
  calendarReplies: List<Reply> = listOf(HttpStatusCode.OK to "{}"),
  aniListReplies: List<Reply> =
    listOf(HttpStatusCode.OK to """{"data": {"Page": {"media": []}}}"""),
) {
  private val queue = ArrayDeque(replies.toList())
  private val calendarQueue = ArrayDeque(calendarReplies.toList())
  private val aniListQueue = ArrayDeque(aniListReplies.toList())
  private var gate: CompletableDeferred<Unit>? = null
  val requests = mutableListOf<String>()
  val calendarRequests = mutableListOf<String>()
  val aniListRequests = mutableListOf<String>()
  val bodies = mutableListOf<String>()

  private enum class Host {
    BANGUMI,
    CALENDAR,
    ANILIST,
  }

  private val engine = MockEngine { request ->
    val url = request.url.toString()
    val host =
      when {
        url.contains("/p1/calendar") -> Host.CALENDAR
        url == "https://graphql.anilist.co" -> Host.ANILIST
        else -> Host.BANGUMI
      }
    when (host) {
      Host.BANGUMI -> requests += url
      Host.CALENDAR -> calendarRequests += url
      Host.ANILIST -> aniListRequests += url
    }
    val bodyText = (request.body as? io.ktor.http.content.TextContent)?.text.orEmpty()
    if (bodyText.isNotEmpty()) synchronized(bodies) { bodies += bodyText }
    gate?.await()
    val reply =
      (when (host) {
          Host.BANGUMI -> queue
          Host.CALENDAR -> calendarQueue
          Host.ANILIST -> aniListQueue
        })
        .removeFirstOrNull() ?: error("unexpected explore ask $url")
    if (reply.networkDown) throw IOException("no network")
    val headers =
      HeadersBuilder().apply {
        append(HttpHeaders.ContentType, "application/json")
        reply.retryAfter?.let { append(HttpHeaders.RetryAfter, it) }
      }
    respond(reply.body, reply.status, headers.build())
  }

  private val bangumi = BangumiTracker(engine)
  private val aniList = AniListTracker(engine)

  val source =
    object : TrendingSource {
      override suspend fun trending(limit: Int, offset: Int) = bangumi.trending(limit, offset)

      override suspend fun trendingAniList(
        page: Int,
        perPage: Int,
        season: String?,
        seasonYear: Int?,
      ) =
        aniList.trending(
          page = page,
          perPage = perPage,
          season = season,
          seasonYear = seasonYear,
        )

      override suspend fun tagged(
        tag: String?,
        limit: Int,
        offset: Int,
        airDateFrom: String?,
        airDateTo: String?,
      ) = bangumi.tagged(tag, limit, offset, airDateFrom, airDateTo)

      override suspend fun calendar() = bangumi.calendar()
    }

  /** Holds every answer until [release], so the loading state is observable. */
  fun hold() {
    gate = CompletableDeferred()
  }

  fun release() {
    gate?.complete(Unit)
  }
}

/**
 * One queued answer: the status, the body, and the `Retry-After` header when the tracker sent one.
 */
private class Reply(
  val status: HttpStatusCode,
  val body: String,
  val retryAfter: String? = null,
  val networkDown: Boolean = false,
)

/** No answer at all, as a phone without a connection sees it. */
private fun networkDown(): Reply = Reply(HttpStatusCode.OK, "", networkDown = true)

/** The `(status to body)` every existing answer is written as; `Reply(...)` adds the header. */
private infix fun HttpStatusCode.to(body: String): Reply = Reply(this, body)
