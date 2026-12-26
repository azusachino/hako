package com.azusachino.hako.home

import android.content.Context
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.ItemEntity
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.explore.ExploreCalendar
import com.azusachino.hako.explore.ExplorePresenter
import com.azusachino.hako.explore.ExploreScreen
import com.azusachino.hako.explore.ExploreSessionCache
import com.azusachino.hako.explore.TrendingSource
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-85: Home marks tracked anime airing today from Bangumi's weekly calendar, sharing one calendar
 * read and [ExploreSessionCache] with Explore.
 */
@RunWith(RobolectricTestRunner::class)
class HomeAiringTodayTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var scheduler: FakeScheduler

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    scheduler = FakeScheduler()
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun repository(): HakoRepository = newRepository(database, scheduler)

  /** AC-85: a linked anime is marked on its airing day and not on the day before or after. */
  @Test
  fun markedOnItsDayAndNotTheDayBeforeOrAfter() = runTest {
    val repository = repository()
    seed(repository, "a1", "Wednesday Show", links = listOf(Link(TrackerId.BANGUMI, "1003")))
    val week = mapOf(3 to listOf(Candidate("1003", "Wednesday Show")))

    // Day before: Tuesday 2026-01-13 (Bangumi day 2).
    val tuesdaySource = CountingTrending(calendarReply = { TrackerResult.Ok(week) })
    val tuesdayCalendar = ExploreCalendar(tuesdaySource, ExploreSessionCache())
    home(repository, tuesdayCalendar, fixedClock("2026-01-13T12:00:00Z")).test(
      timeout = 30.seconds,
    ) {
      val state = awaitState { it.loaded && it.cards.size == 1 }
      tuesdaySource.called.await()
      assertEquals(1, tuesdaySource.calendarCalls)
      assertFalse(state.cards.single().airingToday)
      cancelAndIgnoreRemainingEvents()
    }

    // Airing day: Wednesday 2026-01-14 (Bangumi day 3).
    val wednesdaySource = CountingTrending(calendarReply = { TrackerResult.Ok(week) })
    val wednesdayCalendar = ExploreCalendar(wednesdaySource, ExploreSessionCache())
    home(repository, wednesdayCalendar, fixedClock("2026-01-14T12:00:00Z")).test(
      timeout = 30.seconds,
    ) {
      val state = awaitState { it.cards.singleOrNull()?.airingToday == true }
      assertTrue(state.cards.single().airingToday)
      cancelAndIgnoreRemainingEvents()
    }

    // Day after: Thursday 2026-01-15 (Bangumi day 4).
    val thursdaySource = CountingTrending(calendarReply = { TrackerResult.Ok(week) })
    val thursdayCalendar = ExploreCalendar(thursdaySource, ExploreSessionCache())
    home(repository, thursdayCalendar, fixedClock("2026-01-15T12:00:00Z")).test(
      timeout = 30.seconds,
    ) {
      val state = awaitState { it.loaded && it.cards.size == 1 }
      thursdaySource.called.await()
      assertEquals(1, thursdaySource.calendarCalls)
      assertFalse(state.cards.single().airingToday)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-85: Bangumi's week runs 1 = Monday through 7 = Sunday; both ends match their own day. */
  @Test
  fun sundayAndMondayBothEndsOfBangumisWeek() = runTest {
    val repository = repository()
    seed(
      repository,
      "mon",
      "Monday Show",
      links = listOf(Link(TrackerId.BANGUMI, "1001")),
      updatedAt = NOW.plusSeconds(2),
    )
    seed(
      repository,
      "sun",
      "Sunday Show",
      links = listOf(Link(TrackerId.BANGUMI, "1007")),
      updatedAt = NOW.plusSeconds(1),
    )
    val week =
      mapOf(
        1 to listOf(Candidate("1001", "Monday Show")),
        7 to listOf(Candidate("1007", "Sunday Show")),
      )

    // Monday 2026-01-12 (ISO 1 = Bangumi 1).
    val mondaySource = CountingTrending(calendarReply = { TrackerResult.Ok(week) })
    home(
        repository,
        ExploreCalendar(mondaySource, ExploreSessionCache()),
        fixedClock("2026-01-12T08:00:00Z"),
      )
      .test(timeout = 30.seconds) {
        val state = awaitState { it.cards.any { c -> c.airingToday } }
        assertEquals(
          mapOf("mon" to true, "sun" to false),
          state.cards.associate { it.id to it.airingToday },
        )
        cancelAndIgnoreRemainingEvents()
      }

    // Sunday 2026-01-18 (ISO 7 = Bangumi 7).
    val sundaySource = CountingTrending(calendarReply = { TrackerResult.Ok(week) })
    home(
        repository,
        ExploreCalendar(sundaySource, ExploreSessionCache()),
        fixedClock("2026-01-18T22:00:00Z"),
      )
      .test(timeout = 30.seconds) {
        val state = awaitState { it.cards.any { c -> c.airingToday } }
        assertEquals(
          mapOf("mon" to false, "sun" to true),
          state.cards.associate { it.id to it.airingToday },
        )
        cancelAndIgnoreRemainingEvents()
      }
  }

  /**
   * AC-85: identity only — an anime whose title matches the calendar row but has no Bangumi link
   * (or only an AniList link) gets no mark.
   */
  @Test
  fun noBangumiLinkGetsNoMarkEvenWithMatchingTitle() = runTest {
    val repository = repository()
    seed(
      repository,
      "linked",
      "Linked Show",
      links = listOf(Link(TrackerId.BANGUMI, "1003")),
      updatedAt = NOW.plusSeconds(3),
    )
    seed(
      repository,
      "unlinked",
      "Same Title Show",
      links = emptyList(),
      updatedAt = NOW.plusSeconds(2),
    )
    seed(
      repository,
      "anilist-only",
      "AniList Show",
      links = listOf(Link(TrackerId.ANILIST, "1003")),
      updatedAt = NOW.plusSeconds(1),
    )
    val week =
      mapOf(
        3 to
          listOf(
            Candidate("1003", "Linked Show"),
            Candidate("9999", "Same Title Show"),
            Candidate("8888", "AniList Show"),
          ),
      )
    val source = CountingTrending(calendarReply = { TrackerResult.Ok(week) })
    val calendar = ExploreCalendar(source, ExploreSessionCache())

    home(repository, calendar, fixedClock("2026-01-14T12:00:00Z")).test(timeout = 30.seconds) {
      val state = awaitState { it.cards.any { c -> c.airingToday } }
      assertEquals(
        mapOf("linked" to true, "unlinked" to false, "anilist-only" to false),
        state.cards.associate { it.id to it.airingToday },
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-85: ask only when it can matter — with no current anime carrying a Bangumi link (only manga,
   * books, or unlinked/AniList-only anime), Home sends zero calendar requests.
   */
  @Test
  fun noEligibleCardSendsNoRequest() = runTest {
    val repository = repository()
    seed(
      repository,
      "manga-1",
      "Manga With Bangumi",
      kind = Kind.MANGA,
      links = listOf(Link(TrackerId.BANGUMI, "2001")),
    )
    seed(
      repository,
      "book-1",
      "Book With Bangumi",
      kind = Kind.BOOK,
      links = listOf(Link(TrackerId.BANGUMI, "2002")),
    )
    seed(
      repository,
      "anime-no-bgm",
      "AniList Anime",
      kind = Kind.ANIME,
      links = listOf(Link(TrackerId.ANILIST, "2003")),
    )
    seed(
      repository,
      "anime-paused",
      "Paused Bangumi Anime",
      kind = Kind.ANIME,
      status = Status.PAUSED,
      links = listOf(Link(TrackerId.BANGUMI, "2004")),
    )
    val source = CountingTrending(calendarReply = { TrackerResult.Ok(emptyMap()) })
    val calendar = ExploreCalendar(source, ExploreSessionCache())

    home(repository, calendar, fixedClock("2026-01-14T12:00:00Z")).test(timeout = 30.seconds) {
      val state = awaitState { it.loaded && it.cards.size == 3 }
      testScheduler.advanceUntilIdle()
      assertEquals(0, source.calendarCalls)
      assertTrue(state.cards.none { it.airingToday })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-85 and AC-72: when Bangumi is disabled, Home sends no calendar request and marks nothing.
   */
  @Test
  fun bangumiDisabledSendsNoRequestAndShowsNoMark() = runTest {
    val repository = repository()
    seed(repository, "a1", "Wednesday Show", links = listOf(Link(TrackerId.BANGUMI, "1003")))
    val week = mapOf(3 to listOf(Candidate("1003", "Wednesday Show")))
    val source = CountingTrending(calendarReply = { TrackerResult.Ok(week) })
    val calendar = ExploreCalendar(source, ExploreSessionCache())
    val store = FakeStore(Settings(enabledPlugins = setOf(TrackerId.ANILIST, TrackerId.HARDCOVER)))

    home(repository, calendar, fixedClock("2026-01-14T12:00:00Z"), store).test(
      timeout = 30.seconds,
    ) {
      val state = awaitState { it.loaded && it.cards.size == 1 }
      testScheduler.advanceUntilIdle()
      assertEquals(0, source.calendarCalls)
      assertFalse(state.cards.single().airingToday)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-85: a failed or rate-limited calendar read is silent — Home draws its cards immediately with
   * no error, no spinner, no mark, and no retry loop.
   */
  @Test
  fun aFailedOrRateLimitedCalendarLeavesHomeUnchanged() = runTest {
    val repository = repository()
    seed(repository, "a1", "Wednesday Show", links = listOf(Link(TrackerId.BANGUMI, "1003")))

    for (failure in listOf(TrackerFailure.Transient, TrackerFailure.RateLimited(30.seconds))) {
      val source = CountingTrending(calendarReply = { TrackerResult.Failed(failure) })
      val calendar = ExploreCalendar(source, ExploreSessionCache())

      home(repository, calendar, fixedClock("2026-01-14T12:00:00Z")).test(timeout = 30.seconds) {
        val state = awaitState { it.loaded && it.cards.size == 1 }
        source.called.await()
        assertEquals(1, source.calendarCalls)
        assertFalse(state.refreshing)
        assertFalse(state.cards.single().airingToday)
        assertEquals("Wednesday Show", state.cards.single().title)
        cancelAndIgnoreRemainingEvents()
      }
    }
  }

  /**
   * AC-85: Explore opened after Home reads the shared session cache and sends no second request.
   */
  @Test
  fun exploreAfterHomeSendsNoSecondRequest() = runTest {
    val repository = repository()
    seed(repository, "a1", "Wednesday Show", links = listOf(Link(TrackerId.BANGUMI, "1003")))
    val week = mapOf(3 to listOf(Candidate("1003", "Wednesday Show")))
    val source = CountingTrending(calendarReply = { TrackerResult.Ok(week) })
    val session = ExploreSessionCache()
    val calendar = ExploreCalendar(source, session)
    val clock = fixedClock("2026-01-14T12:00:00Z")

    home(repository, calendar, clock).test(timeout = 30.seconds) {
      val homeState = awaitState { it.cards.singleOrNull()?.airingToday == true }
      assertTrue(homeState.cards.single().airingToday)
      cancelAndIgnoreRemainingEvents()
    }
    assertEquals(1, source.calendarCalls)

    explore(source, repository, clock, session, calendar).test(timeout = 30.seconds) {
      val exploreState = awaitState { !it.calendar.loading && it.calendar.days.isNotEmpty() }
      assertEquals("1003", exploreState.calendar.days[3]?.single()?.remoteId)
      cancelAndIgnoreRemainingEvents()
    }
    assertEquals(1, source.calendarCalls)
  }

  /**
   * AC-85: Home opened after Explore reads the shared session cache and sends no second request.
   */
  @Test
  fun homeAfterExploreSendsNoSecondRequest() = runTest {
    val repository = repository()
    seed(repository, "a1", "Wednesday Show", links = listOf(Link(TrackerId.BANGUMI, "1003")))
    val week = mapOf(3 to listOf(Candidate("1003", "Wednesday Show")))
    val source = CountingTrending(calendarReply = { TrackerResult.Ok(week) })
    val session = ExploreSessionCache()
    val calendar = ExploreCalendar(source, session)
    val clock = fixedClock("2026-01-14T12:00:00Z")

    explore(source, repository, clock, session, calendar).test(timeout = 30.seconds) {
      val exploreState = awaitState { !it.calendar.loading && it.calendar.days.isNotEmpty() }
      assertEquals("1003", exploreState.calendar.days[3]?.single()?.remoteId)
      cancelAndIgnoreRemainingEvents()
    }
    assertEquals(1, source.calendarCalls)

    home(repository, calendar, clock).test(timeout = 30.seconds) {
      val homeState = awaitState { it.cards.singleOrNull()?.airingToday == true }
      assertTrue(homeState.cards.single().airingToday)
      cancelAndIgnoreRemainingEvents()
    }
    assertEquals(1, source.calendarCalls)
  }

  /**
   * AC-85: two concurrent callers (Home and Explore at once) coalesce onto one calendar request.
   */
  @Test
  fun homeAndExploreAtOnceSendOneRequest() = runTest {
    val week = mapOf(3 to listOf(Candidate("1003", "Wednesday Show")))
    val gate = CompletableDeferred<Unit>()
    val started = CompletableDeferred<Unit>()
    val source =
      CountingTrending(
        calendarReply = {
          started.complete(Unit)
          gate.await()
          TrackerResult.Ok(week)
        },
      )
    val calendar = ExploreCalendar(source, ExploreSessionCache())

    val first = async { calendar.read(force = false) }
    started.await()
    val second = async { calendar.read(force = false) }
    gate.complete(Unit)

    val firstResult = first.await()
    val secondResult = second.await()
    assertTrue(firstResult is TrackerResult.Ok)
    assertTrue(secondResult is TrackerResult.Ok)
    assertEquals(1, source.calendarCalls)
    assertEquals("1003", (firstResult as TrackerResult.Ok).value[3]?.single()?.remoteId)
    assertEquals("1003", (secondResult as TrackerResult.Ok).value[3]?.single()?.remoteId)
  }

  /**
   * AC-85: when midnight passes while the app stays open and Home returns to the foreground, today
   * is recomputed from the clock without restarting the app or making a second calendar request.
   */
  @Test
  fun theDayChangesWhileTheAppStaysOpen() = runTest {
    val repository = repository()
    seed(
      repository,
      "wed",
      "Wednesday Show",
      links = listOf(Link(TrackerId.BANGUMI, "1003")),
      updatedAt = NOW.plusSeconds(2),
    )
    seed(
      repository,
      "thu",
      "Thursday Show",
      links = listOf(Link(TrackerId.BANGUMI, "1004")),
      updatedAt = NOW.plusSeconds(1),
    )
    val week =
      mapOf(
        3 to listOf(Candidate("1003", "Wednesday Show")),
        4 to listOf(Candidate("1004", "Thursday Show")),
      )
    val source = CountingTrending(calendarReply = { TrackerResult.Ok(week) })
    val calendar = ExploreCalendar(source, ExploreSessionCache())
    val clock = MutableClock(Instant.parse("2026-01-14T23:59:00Z"))

    home(repository, calendar, clock).test(timeout = 30.seconds) {
      val wednesday = awaitState {
        it.cards.firstOrNull { c -> c.id == "wed" }?.airingToday == true
      }
      assertEquals(
        mapOf("wed" to true, "thu" to false),
        wednesday.cards.associate { it.id to it.airingToday },
      )

      // Advance past midnight into Thursday 2026-01-15 and bring Home back to the foreground.
      clock.now = Instant.parse("2026-01-15T00:01:00Z")
      wednesday.eventSink(HomeScreen.Event.Resumed)

      val thursday = awaitState { it.cards.firstOrNull { c -> c.id == "thu" }?.airingToday == true }
      assertEquals(
        mapOf("wed" to false, "thu" to true),
        thursday.cards.associate { it.id to it.airingToday },
      )
      assertEquals(1, source.calendarCalls)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-62 and AC-85: anime airing today leads the desk, and the rest keep their own order. */
  @Test
  fun anOlderCardThatAirsTodayComesFirst() = runTest {
    val repository = repository()
    seed(
      repository,
      "newer",
      "Newer Show",
      links = listOf(Link(TrackerId.BANGUMI, "1001")),
      updatedAt = NOW.plusSeconds(10),
    )
    seed(
      repository,
      "older-airing",
      "Older Airing Show",
      links = listOf(Link(TrackerId.BANGUMI, "1003")),
      updatedAt = NOW.plusSeconds(1),
    )
    seed(repository, "oldest", "Oldest Show", updatedAt = NOW)
    val week = mapOf(3 to listOf(Candidate("1003", "Older Airing Show")))
    val source = CountingTrending(calendarReply = { TrackerResult.Ok(week) })
    val calendar = ExploreCalendar(source, ExploreSessionCache())

    home(repository, calendar, fixedClock("2026-01-14T12:00:00Z")).test(timeout = 30.seconds) {
      val state = awaitState { it.cards.any { c -> c.airingToday } }
      assertEquals(listOf("older-airing", "newer", "oldest"), state.cards.map { it.id })
      assertEquals(listOf(true, false, false), state.cards.map { it.airingToday })
      cancelAndIgnoreRemainingEvents()
    }
  }

  private fun home(
    repository: HakoRepository,
    calendar: ExploreCalendar,
    clock: Clock,
    store: SettingsStore = FakeStore(),
  ): HomePresenter =
    HomePresenter(
      navigator = FakeNavigator(HomeScreen),
      repository = repository,
      scheduler = scheduler,
      store = store,
      calendar = calendar,
      clock = clock,
    )

  private fun explore(
    source: TrendingSource,
    repository: HakoRepository,
    clock: Clock,
    session: ExploreSessionCache,
    calendar: ExploreCalendar,
  ): ExplorePresenter =
    ExplorePresenter(
      navigator = FakeNavigator(ExploreScreen),
      trending = source,
      repository = repository,
      clock = clock,
      session = session,
      calendar = calendar,
    )

  private suspend fun seed(
    repository: HakoRepository,
    id: String,
    title: String,
    kind: Kind = Kind.ANIME,
    status: Status = Status.CURRENT,
    links: List<Link> = emptyList(),
    updatedAt: Instant = NOW,
  ) {
    database
      .hakoDao()
      .insertItems(
        listOf(
          ItemEntity(
            id = id,
            title = title,
            kind = kind,
            status = status,
            progress = 1,
            total = 12,
            statusChangedAt = NOW,
            updatedAt = updatedAt,
          ),
        ),
      )
    repository.update { it.withItem((it.item(id) ?: error("seed lost")).copy(links = links)) }
  }

  private fun fixedClock(iso: String): Clock = Clock.fixed(Instant.parse(iso), ZoneOffset.UTC)

  private class MutableClock(var now: Instant, private val zone: ZoneId = ZoneOffset.UTC) :
    Clock() {
    override fun getZone(): ZoneId = zone

    override fun withZone(zone: ZoneId): Clock = MutableClock(now, zone)

    override fun instant(): Instant = now
  }

  private class FakeStore(initial: Settings = Settings()) : SettingsStore {
    val state = MutableStateFlow(initial)

    override val settings: Flow<Settings> = state

    override suspend fun update(transform: (Settings) -> Settings) {
      state.value = transform(state.value)
    }
  }

  private class CountingTrending(
    private val calendarReply: suspend () -> TrackerResult<Map<Int, List<Candidate>>>,
  ) : TrendingSource {
    var calendarCalls = 0
    val called = CompletableDeferred<Unit>()

    override suspend fun trending(limit: Int, offset: Int) =
      TrackerResult.Ok(emptyList<Candidate>())

    override suspend fun trendingAniList(
      page: Int,
      perPage: Int,
      season: String?,
      seasonYear: Int?,
    ) = TrackerResult.Ok(emptyList<Candidate>())

    override suspend fun tagged(
      tag: String?,
      limit: Int,
      offset: Int,
      airDateFrom: String?,
      airDateTo: String?,
    ) = TrackerResult.Ok(emptyList<Candidate>())

    override suspend fun calendar(): TrackerResult<Map<Int, List<Candidate>>> {
      calendarCalls += 1
      called.complete(Unit)
      return calendarReply()
    }
  }

  private suspend fun <T : CircuitUiState> CircuitReceiveTurbine<T>.awaitState(
    predicate: (T) -> Boolean,
  ): T {
    repeat(30) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 30 items")
  }
}
