package com.azusachino.hako.stats

import android.content.Context
import com.azusachino.hako.core.activity.ActivityEvent
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.ItemEntity
import com.azusachino.hako.data.LinkEntity
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.data.row
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.shell.StatsScreen
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-93 and AC-71 from the Stats tab's side: the hero counts works finished this year, this month
 * and all time from the earlier of `statusChangedAt` and `updatedAt`, the year rows run newest
 * first with per-kind totals, and the monthly rows follow the device zone; the in-progress
 * breakdown keeps per-kind counts without a unit total; the Recent log reads newest first with the
 * `Local` / `via <Plugin>` badge its row's source earns; and a tapped entry opens the item's own
 * screen.
 */
@RunWith(RobolectricTestRunner::class)
class StatsPresenterTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var scheduler: FakeScheduler

  /** A [SettingsStore] in memory: only the plugin registry's reads, with no DataStore file. */
  private class FakeStore(initial: Settings = Settings()) : SettingsStore {
    val state = MutableStateFlow(initial)

    override val settings = state

    override suspend fun update(transform: (Settings) -> Settings) {
      state.value = transform(state.value)
    }
  }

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

  /** No tracker is wired and no token is stored: every test here runs without a network. */
  private fun repository(): HakoRepository = newRepository(database, scheduler)

  private fun presenter(
    repository: HakoRepository,
    at: Instant = NOW,
    inZone: ZoneId = ZoneOffset.UTC,
  ): StatsPresenter =
    StatsPresenter(FakeNavigator(StatsScreen), repository, TrackerPluginRegistry(FakeStore()))
      .apply {
        // AC-93's calendar counts read this clock and zone, never the wall.
        clock = { at }
        zone = { inZone }
      }

  /** The tab's emissions, until one answers the predicate — the reads each test asserts on. */
  private suspend fun CircuitReceiveTurbine<StatsScreen.State>.awaitState(
    predicate: (StatsScreen.State) -> Boolean,
  ): StatsScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  /**
   * AC-93: a completed work's finish date is the earlier of its two stamps in both orders; the hero
   * counts this year, this month and all time; the year rows run newest first with every kind's
   * total; and every year carries twelve month rows.
   */
  @Test
  fun theHeroAndYearRowsCountFinishedWorksFromTheirOwnDates() = runTest {
    val repository = repository()
    val dec = Instant.parse("2026-12-02T10:00:00Z")
    val mar = Instant.parse("2026-03-05T10:00:00Z")
    val jul = Instant.parse("2025-07-04T10:00:00Z")
    val jan = Instant.parse("2024-01-08T10:00:00Z")
    // updatedAt earlier than statusChangedAt (a tracker time before the import stamp).
    seedItem(
      id = "a1",
      title = "Alpha",
      status = Status.COMPLETED,
      kind = Kind.ANIME,
      statusChangedAt = dec.plusSeconds(86_400),
      updatedAt = dec,
    )
    // statusChangedAt earlier than updatedAt (a local status move before the tracker's later one).
    seedItem(
      id = "m1",
      title = "Manga",
      status = Status.COMPLETED,
      kind = Kind.MANGA,
      statusChangedAt = mar,
      updatedAt = mar.plusSeconds(86_400),
    )
    seedItem(
      id = "b1",
      title = "Book",
      status = Status.COMPLETED,
      kind = Kind.BOOK,
      statusChangedAt = jul,
      updatedAt = jul,
    )
    seedItem(
      id = "a0",
      title = "Older",
      status = Status.COMPLETED,
      kind = Kind.ANIME,
      statusChangedAt = jan,
      updatedAt = jan,
    )
    seedItem(id = "c1", title = "Current", status = Status.CURRENT, kind = Kind.ANIME)

    presenter(repository).test {
      val state = awaitState { it.finished.allTime == 4 }

      assertEquals(2, state.finished.thisYear)
      assertEquals(1, state.finished.thisMonth)
      assertEquals(4, state.finished.allTime)
      assertEquals(2026, state.finished.currentYear)
      assertEquals(2024, state.finished.firstYear)
      assertEquals(listOf(2026, 2025, 2024), state.finished.years.map { it.year })
      assertEquals(listOf(2, 1, 1), state.finished.years.map { it.total })
      assertEquals(
        mapOf(Kind.ANIME to 1, Kind.MANGA to 1, Kind.BOOK to 0),
        state.finished.years.first().byKind,
      )
      assertEquals(
        mapOf(Kind.ANIME to 0, Kind.MANGA to 0, Kind.BOOK to 1),
        state.finished.years[1].byKind,
      )
      val months = state.finished.months.getValue(2026)
      assertEquals(12, months.size)
      assertEquals(1, months.first { it.month == Month.DECEMBER }.total)
      assertEquals(1, months.first { it.month == Month.MARCH }.total)
      assertEquals(0, months.first { it.month == Month.JANUARY }.total)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-93: the page follows the date while open — the clock moves from December 31 to January 1
   * with no library change and the totals recompute on the new local date.
   */
  @Test
  fun whenTheDateRollsOverNewYearThePageRecountsWithNoLibraryChange() = runTest {
    val repository = repository()
    val dec31 = Instant.parse("2026-12-31T23:30:00Z")
    seedItem(
      id = "a1",
      title = "Alpha",
      status = Status.COMPLETED,
      kind = Kind.ANIME,
      statusChangedAt = dec31,
      updatedAt = dec31,
    )
    var now = dec31
    val presenter =
      StatsPresenter(FakeNavigator(StatsScreen), repository, TrackerPluginRegistry(FakeStore()))
        .apply {
          clock = { now }
          zone = { ZoneOffset.UTC }
        }

    presenter.test(timeout = 120.seconds) {
      val before = awaitState { it.finished.allTime == 1 && it.finished.currentYear == 2026 }
      assertEquals(1, before.finished.thisYear)
      assertEquals(LocalDate.of(2026, 12, 31), before.finished.today)

      // No library write: only the clock has moved past midnight.
      now = Instant.parse("2027-01-01T00:10:00Z")
      val after = awaitState { it.finished.currentYear == 2027 }

      assertEquals(0, after.finished.thisYear)
      assertEquals(0, after.finished.thisMonth)
      assertEquals(1, after.finished.allTime)
      assertEquals(LocalDate.of(2027, 1, 1), after.finished.today)
      assertEquals(listOf(2027, 2026), after.finished.years.map { it.year })
      assertEquals(listOf(0, 1), after.finished.years.map { it.total })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-93: a finish near midnight follows the device zone's calendar year and month. */
  @Test
  fun aFinishOnNewYearsEveCountsInTheNewYearInAZoneAheadOfUtc() = runTest {
    val repository = repository()
    // 2026-12-31 23:30 UTC is still New Year's Eve in UTC and already 2027-01-01 in Tokyo.
    val instant = Instant.parse("2026-12-31T23:30:00Z")
    seedItem(
      id = "n1",
      title = "Midnight",
      status = Status.COMPLETED,
      kind = Kind.BOOK,
      statusChangedAt = instant,
      updatedAt = instant,
    )

    presenter(
        repository,
        at = Instant.parse("2027-01-02T00:00:00Z"),
        inZone = ZoneId.of("Asia/Tokyo"),
      )
      .test {
        val state = awaitState { it.finished.allTime == 1 }

        assertEquals(listOf(2027), state.finished.years.map { it.year })
        assertEquals(1, state.finished.thisYear)
        assertEquals(1, state.finished.thisMonth)
        assertEquals(
          1,
          state.finished.months.getValue(2027).first { it.month == Month.JANUARY }.total,
        )
        assertEquals(
          0,
          state.finished.months.getValue(2027).first { it.month == Month.DECEMBER }.total,
        )
        cancelAndIgnoreRemainingEvents()
      }

    presenter(repository, at = Instant.parse("2027-01-02T00:00:00Z"), inZone = ZoneOffset.UTC)
      .test {
        val state = awaitState { it.finished.allTime == 1 }

        assertEquals(0, state.finished.thisYear)
        assertEquals(
          1,
          state.finished.months.getValue(2026).first { it.month == Month.DECEMBER }.total,
        )
        cancelAndIgnoreRemainingEvents()
      }
  }

  /** AC-71: the in-progress overview breaks the `CURRENT` items down by kind. */
  @Test
  fun theInProgressBreakdownCountsByKind() = runTest {
    val repository = repository()
    seedItem(
      id = "a1",
      title = "Alpha",
      status = Status.CURRENT,
      kind = Kind.ANIME,
      progress = 5,
      total = 12,
    )
    seedItem(id = "a2", title = "Beta", status = Status.CURRENT, kind = Kind.ANIME, progress = 3)
    seedItem(
      id = "m1",
      title = "Manga",
      status = Status.CURRENT,
      kind = Kind.MANGA,
      progress = 8,
      total = 20,
    )
    seedItem(id = "b1", title = "Book", status = Status.PLANNING, kind = Kind.BOOK)

    presenter(repository).test {
      val state = awaitState { it.inProgressByKind[Kind.ANIME] == 2 }

      assertEquals(mapOf(Kind.ANIME to 2, Kind.MANGA to 1, Kind.BOOK to 0), state.inProgressByKind)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-71: the Recent log reads newest first, names each row from its own snapshot, and badges it
   * `Local` or `via <Plugin>` by its source — a pull row names the plugin the item is linked to.
   */
  @Test
  fun theRecentFeedIsNewestFirstWithTheBadgeItsSourceEarns() = runTest {
    val repository = repository()
    seedItem(id = "a1", title = "Alpha", status = Status.CURRENT, kind = Kind.ANIME)
    seedLink(
      itemId = "a1",
      tracker = TrackerId.BANGUMI,
      coverUrl = "https://example.com/frieren.jpg",
    )
    seedEvent(
      at = Instant.parse("2026-12-10T09:00:00Z"),
      itemId = "m1",
      kind = Kind.MANGA,
      progress = 2,
      titles = Titles(original = "Yotsuba"),
    )
    seedEvent(
      at = Instant.parse("2026-12-11T09:00:00Z"),
      itemId = "a1",
      source = ActivitySource.REMOTE_PULL,
      fromProgress = 3,
      progress = 4,
      titles = Titles(localized = "Frieren"),
    )
    seedEvent(
      at = Instant.parse("2026-12-12T09:00:00Z"),
      itemId = "a1",
      source = ActivitySource.CORRECTION,
      fromProgress = 4,
      progress = 3,
      titles = Titles(localized = "Frieren"),
    )

    presenter(repository).test {
      val state = awaitState { s ->
        s.recent.size == 3 &&
          s.recent.map { it.badge } == listOf("Local", "via Bangumi", "Local") &&
          s.recent.map { it.coverUrl } ==
            listOf("https://example.com/frieren.jpg", "https://example.com/frieren.jpg", null)
      }

      assertEquals(listOf("a1", "a1", "m1"), state.recent.map { it.itemId })
      assertEquals(listOf("Local", "via Bangumi", "Local"), state.recent.map { it.badge })
      assertEquals(listOf("Frieren", "Frieren", "Yotsuba"), state.recent.map { it.title })
      assertEquals(listOf("-1 → 3", "+1 → 4", "+2 → 2"), state.recent.map { it.summary })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * A row whose item is gone still names the work from its own snapshots (AC-67): the names read
   * native first and a row whose action never learned names falls back to its stored-title
   * snapshot.
   */
  @Test
  fun aRowWhoseItemIsGoneReadsItsSavedTitlesNativeFirstThenItsStoredTitle() = runTest {
    val repository = repository()
    seedEvent(
      at = Instant.parse("2026-12-11T09:00:00Z"),
      itemId = "gone",
      progress = 2,
      titles = Titles(original = "葬送のフリーレン", localized = "葬送的芙莉莲"),
    )
    seedEvent(
      at = Instant.parse("2026-12-12T09:00:00Z"),
      itemId = "fresh",
      progress = 1,
      itemTitle = "Fresh Add",
    )

    presenter(repository).test {
      val state = awaitState { it.recent.size == 2 }

      assertEquals(listOf("Fresh Add", "葬送のフリーレン"), state.recent.map { it.title })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-57 and AC-63: a tapped entry opens the item's own screen. */
  @Test
  fun tappingAnEntryNavigatesToTheItemScreen() = runTest {
    val repository = repository()
    seedItem(id = "a1", title = "Alpha", status = Status.CURRENT)
    seedEvent(at = NOW, itemId = "a1", progress = 1)
    val navigator = FakeNavigator(StatsScreen)

    StatsPresenter(navigator, repository, TrackerPluginRegistry(FakeStore()))
      .apply {
        clock = { NOW }
        zone = { ZoneOffset.UTC }
      }
      .test {
        val state = awaitState { it.recent.isNotEmpty() }

        state.eventSink(StatsScreen.Event.OpenItem(state.recent.first().itemId))

        assertEquals(ItemScreen("a1"), navigator.awaitNextScreen())
        cancelAndIgnoreRemainingEvents()
      }
  }

  /** One item row with everything app-owned under the test's control, straight into Room. */
  private suspend fun seedItem(
    id: String,
    title: String,
    status: Status = Status.PLANNING,
    kind: Kind = Kind.ANIME,
    progress: Int = 0,
    total: Int? = null,
    statusChangedAt: Instant = NOW,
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
            progress = progress,
            total = total,
            statusChangedAt = statusChangedAt,
            updatedAt = updatedAt,
          ),
        ),
      )
  }

  /** One confirmed link, so the item's cover and plugin names reach the read model. */
  private suspend fun seedLink(itemId: String, tracker: TrackerId, coverUrl: String? = null) {
    database
      .hakoDao()
      .insertLinks(
        listOf(
          LinkEntity(
            itemId = itemId,
            tracker = tracker,
            remoteId = "r-$itemId",
            offset = 0,
            missing = false,
            confirmed =
              RemoteEntry(
                remoteId = "r-$itemId",
                status = Status.CURRENT,
                progress = 1,
                updatedAt = NOW,
                coverUrl = coverUrl,
              ),
          ),
        ),
      )
  }

  /** One `activity_log` row with the test's own timestamps and sources, straight into Room. */
  private suspend fun seedEvent(
    at: Instant,
    itemId: String,
    kind: Kind = Kind.ANIME,
    source: ActivitySource = ActivitySource.LOCAL,
    from: Status = Status.CURRENT,
    fromProgress: Int = 0,
    progress: Int,
    titles: Titles = Titles(),
    itemTitle: String? = null,
  ) {
    database
      .hakoDao()
      .insertActivityLog(
        listOf(
          event(at, itemId, kind, source, from, fromProgress, progress, titles, itemTitle).row(),
        ),
      )
  }

  /** The [ActivityEvent] the seeder stores, also the list the series assertions aggregate. */
  private fun event(
    at: Instant,
    itemId: String,
    kind: Kind = Kind.ANIME,
    source: ActivitySource = ActivitySource.LOCAL,
    from: Status = Status.CURRENT,
    fromProgress: Int = 0,
    progress: Int,
    titles: Titles = Titles(),
    itemTitle: String? = null,
  ): ActivityEvent =
    ActivityEvent(
      timestamp = at,
      itemId = itemId,
      itemTitles = titles,
      itemTitle = itemTitle,
      kind = kind,
      source = source,
      previousStatus = from,
      previousProgress = fromProgress,
      newStatus = Status.CURRENT,
      newProgress = progress,
      delta = progress - fromProgress,
    )
}
