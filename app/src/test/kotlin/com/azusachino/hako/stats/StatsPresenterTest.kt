package com.azusachino.hako.stats

import android.content.Context
import com.azusachino.hako.core.activity.ActivityEvent
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.stats.StatsAggregator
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
import java.time.ZoneOffset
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
 * AC-70 and AC-71 from the Stats tab's side: the hero's Completed (with per-kind counts), Active
 * and This-month numbers read the seeded log and library; the 14-day and 12-week series are
 * `:core`'s [StatsAggregator] output over those rows — the same-day correction netting to zero and
 * the item-day clamped at zero included; the in-progress breakdown counts by kind; the Recent log
 * reads newest first with the `Local` / `via <Plugin>` badge its row's source earns; and a tapped
 * entry opens the item's own screen.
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

  private fun presenter(repository: HakoRepository): StatsPresenter =
    StatsPresenter(FakeNavigator(StatsScreen), repository, TrackerPluginRegistry(FakeStore()))
      .apply {
        // The aggregator and the windows read this clock, never the wall (AC-70's controllable
        // one).
        clock = { NOW }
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

  /** AC-70: Completed with its per-kind counts, Active, and the month's net units. */
  @Test
  fun theHeroReadsCompletedActiveAndThisMonthFromTheSeededLog() = runTest {
    val repository = repository()
    seedItem(id = "a1", title = "Alpha", status = Status.CURRENT, kind = Kind.ANIME)
    seedItem(id = "m1", title = "Manga", status = Status.CURRENT, kind = Kind.MANGA)
    seedItem(id = "b1", title = "Book", status = Status.COMPLETED, kind = Kind.BOOK)
    seedEvent(
      at = Instant.parse("2026-12-05T10:00:00Z"),
      itemId = "a1",
      fromProgress = 0,
      progress = 3,
    )
    seedEvent(
      at = Instant.parse("2026-12-08T10:00:00Z"),
      itemId = "a1",
      fromProgress = 3,
      progress = 5,
    )
    seedEvent(
      at = Instant.parse("2026-12-10T10:00:00Z"),
      itemId = "m1",
      kind = Kind.MANGA,
      source = ActivitySource.REMOTE_PULL,
      progress = 2,
    )
    seedEvent(
      at = Instant.parse("2026-12-11T10:00:00Z"),
      itemId = "a1",
      source = ActivitySource.CORRECTION,
      fromProgress = 5,
      progress = 4,
    )
    seedEvent(at = NOW, itemId = "b1", kind = Kind.BOOK, progress = 1)

    presenter(repository).test {
      // The library and the activity log arrive as two independent Room flows (hako#48): a wait
      // on the log's arrival alone matched a mid-load state whose library was still empty, so
      // the predicate is the state the assertions below mean — both flows delivered.
      val state = awaitState { s ->
        s.thisMonth == 7 &&
          s.completed == 1 &&
          s.active == 2 &&
          s.completedByKind == mapOf(Kind.ANIME to 0, Kind.MANGA to 0, Kind.BOOK to 1)
      }

      assertEquals(1, state.completed)
      assertEquals(mapOf(Kind.ANIME to 0, Kind.MANGA to 0, Kind.BOOK to 1), state.completedByKind)
      assertEquals(2, state.active)
      // The month's net: +3 +2 +2 -1 +1, the correction netting against its own month.
      assertEquals(7, state.thisMonth)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-70: the 14-day and 12-week series are the aggregator's output, windowed — a same-day
   * correction nets against that day's increment and a corrected item-day clamps at zero, so
   * yesterday's two logging items still read `0`, while an untouched day keeps its units and an
   * event older than the 14-day window only reaches the heatmap.
   */
  @Test
  fun theSeriesMatchTheAggregatorIncludingANettedAndClampedDay() = runTest {
    val repository = repository()
    val yesterday = Instant.parse("2026-12-11T09:00:00Z")
    val netted = Instant.parse("2026-12-11T11:00:00Z")
    val old = Instant.parse("2026-11-22T10:00:00Z")
    val events =
      listOf(
        event(yesterday, itemId = "a1", progress = 1),
        event(
          netted,
          itemId = "a1",
          source = ActivitySource.CORRECTION,
          fromProgress = 1,
          progress = 0,
        ),
        event(yesterday, itemId = "b1", kind = Kind.BOOK, fromProgress = 0, progress = 2),
        // Correcting b1's own day drags the item-day below zero, which clamps at 0.
        event(
          netted,
          itemId = "b1",
          kind = Kind.BOOK,
          source = ActivitySource.CORRECTION,
          fromProgress = 2,
          progress = -3,
        ),
        event(NOW, itemId = "c1", progress = 3),
        event(old, itemId = "old1", progress = 4),
      )
    database.hakoDao().insertActivityLog(events.map { it.row() })

    presenter(repository).test {
      val state = awaitState { it.days.last().units == 3 }

      // The same construction the aggregator documents: one windowed value per UTC day.
      val daily = StatsAggregator.daily(events)
      val today = NOW.atZone(ZoneOffset.UTC).toLocalDate()
      val expectedDays =
        (13 downTo 0).map { back ->
          val day = today.minusDays(back.toLong())
          StatsScreen.DayUnits(day, daily[day] ?: 0)
        }
      val expectedWeeks =
        (83 downTo 0)
          .map { back ->
            val day = today.minusDays(back.toLong())
            StatsScreen.DayUnits(day, daily[day] ?: 0)
          }
          .chunked(7)
      assertEquals(expectedDays, state.days)
      assertEquals(expectedWeeks, state.weeks)

      // The literals behind the equality: yesterday netted to zero, today stands, and the
      // three-week-old event lives in the heatmap only.
      assertEquals(14, state.days.size)
      assertEquals(0, state.days[12].units)
      assertEquals(3, state.days[13].units)
      assertEquals(12, state.weeks.size)
      state.weeks.forEach { week -> assertEquals(7, week.size) }
      assertEquals(4, state.weeks[9][0].units)
      assertEquals(3, state.weeks[11][6].units)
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
      // The aggregate across items with a known total: 5 of 12 and 8 of 20.
      assertEquals(13, state.inProgressUnits)
      assertEquals(32, state.inProgressTotalUnits)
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
      // The same two-flow race as the hero test (hako#48): the pull row's badge and cover read
      // the library, so the wait includes the library-derived rows, not only the log's arrival.
      val state = awaitState { s ->
        s.recent.size == 3 &&
          s.recent.map { it.badge } == listOf("Local", "via Bangumi", "Local") &&
          s.recent.map { it.coverUrl } ==
            listOf("https://example.com/frieren.jpg", "https://example.com/frieren.jpg", null)
      }

      assertEquals(listOf("a1", "a1", "m1"), state.recent.map { it.itemId })
      assertEquals(listOf("Local", "via Bangumi", "Local"), state.recent.map { it.badge })
      // The row's own snapshot names the work, so a removed item still reads (AC-67).
      assertEquals(listOf("Frieren", "Frieren", "Yotsuba"), state.recent.map { it.title })
      assertEquals(
        listOf("https://example.com/frieren.jpg", "https://example.com/frieren.jpg", null),
        state.recent.map { it.coverUrl },
      )
      assertEquals(listOf("-1 → 3", "+1 → 4", "+2 → 2"), state.recent.map { it.summary })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * A row whose item is gone still names the work from its own snapshots (AC-67): the names read
   * native first — the owner's preference — and a row whose action never learned names falls back
   * to its stored-title snapshot, instead of the *(untitled)* the owner's 02:00 row read.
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

      // Newest first: the stored-title fallback for the row that never learned names, and the
      // gone item's own names native-first ahead of their localized form.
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
      .apply { clock = { NOW } }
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
            statusChangedAt = NOW,
            updatedAt = NOW,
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
