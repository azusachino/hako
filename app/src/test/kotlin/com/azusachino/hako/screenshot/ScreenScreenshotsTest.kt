package com.azusachino.hako.screenshot

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.azusachino.hako.collection.CollectionUi
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.PeriodFilter
import com.azusachino.hako.core.model.Season
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.stats.FinishedMonth
import com.azusachino.hako.core.stats.FinishedStats
import com.azusachino.hako.core.stats.FinishedYear
import com.azusachino.hako.data.LinkSync
import com.azusachino.hako.explore.ExploreScreen
import com.azusachino.hako.explore.ExploreUi
import com.azusachino.hako.finished.FinishedScreen
import com.azusachino.hako.finished.FinishedUi
import com.azusachino.hako.home.HomeScreen
import com.azusachino.hako.home.HomeUi
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.item.ItemUi
import com.azusachino.hako.search.SearchScreen
import com.azusachino.hako.search.SearchUi
import com.azusachino.hako.settings.CollectionTab
import com.azusachino.hako.settings.CollectionViewMode
import com.azusachino.hako.settings.SettingsGroup
import com.azusachino.hako.settings.SettingsScreen
import com.azusachino.hako.settings.SettingsSection
import com.azusachino.hako.settings.SettingsUi
import com.azusachino.hako.settings.SortOrder
import com.azusachino.hako.settings.ThemeMode
import com.azusachino.hako.shell.CollectionScreen
import com.azusachino.hako.shell.StatsScreen
import com.azusachino.hako.stats.StatsUi
import com.azusachino.hako.tracking.TrackingSheet
import com.azusachino.hako.ui.theme.Appearance
import com.azusachino.hako.ui.theme.HakoTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.util.Locale
import java.util.TimeZone
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * AC-82: visual regression tests for hako's main screens in light and dark mode (18 images).
 *
 * Every test renders the screen's real `Ui` inside [HakoTheme] with the default preset, a
 * hand-written fixed state, invented titles, local `file://` cover fixtures (zero network) with one
 * uncovered work per screen so both AC-94 forms show, and a fixed viewport, density, locale
 * (`en-US`), time zone (`UTC`) and clock.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
class ScreenScreenshotsTest {
  @get:Rule val compose = createComposeRule()

  private lateinit var previousLocale: Locale
  private lateinit var previousTimeZone: TimeZone

  @Before
  fun fixEnvironment() {
    previousLocale = Locale.getDefault()
    previousTimeZone = TimeZone.getDefault()
    Locale.setDefault(Locale.US)
    TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
  }

  @After
  fun restoreEnvironment() {
    Locale.setDefault(previousLocale)
    TimeZone.setDefault(previousTimeZone)
  }

  @Test
  fun homeLight() =
    capture("home_light", dark = false) { HomeUi().Content(homeState(), Modifier.fillMaxSize()) }

  @Test
  fun homeDark() =
    capture("home_dark", dark = true) { HomeUi().Content(homeState(), Modifier.fillMaxSize()) }

  @Test
  fun finishedLight() =
    capture("finished_light", dark = false) {
      FinishedUi().Content(finishedState(), Modifier.fillMaxSize())
    }

  @Test
  fun finishedDark() =
    capture("finished_dark", dark = true) {
      FinishedUi().Content(finishedState(), Modifier.fillMaxSize())
    }

  @Test
  fun collectionGridLight() =
    capture("collection_grid_light", dark = false) {
      CollectionUi().Content(collectionState(CollectionViewMode.GRID), Modifier.fillMaxSize())
    }

  @Test
  fun collectionGridDark() =
    capture("collection_grid_dark", dark = true) {
      CollectionUi().Content(collectionState(CollectionViewMode.GRID), Modifier.fillMaxSize())
    }

  @Test
  fun collectionListLight() =
    capture("collection_list_light", dark = false) {
      CollectionUi().Content(collectionState(CollectionViewMode.LIST), Modifier.fillMaxSize())
    }

  @Test
  fun collectionListDark() =
    capture("collection_list_dark", dark = true) {
      CollectionUi().Content(collectionState(CollectionViewMode.LIST), Modifier.fillMaxSize())
    }

  @Test
  fun collectionSeasonLight() =
    capture("collection_season_light", dark = false) {
      CollectionUi()
        .Content(
          collectionState(
            CollectionViewMode.GRID,
            period = PeriodFilter.Year(2026, Season.FALL),
          ),
          Modifier.fillMaxSize(),
        )
    }

  @Test
  fun collectionSeasonDark() =
    capture("collection_season_dark", dark = true) {
      CollectionUi()
        .Content(
          collectionState(
            CollectionViewMode.GRID,
            period = PeriodFilter.Year(2026, Season.FALL),
          ),
          Modifier.fillMaxSize(),
        )
    }

  @Test
  fun exploreLight() =
    capture("explore_light", dark = false) {
      ExploreUi().Content(exploreState(), Modifier.fillMaxSize())
    }

  @Test
  fun exploreDark() =
    capture("explore_dark", dark = true) {
      ExploreUi().Content(exploreState(), Modifier.fillMaxSize())
    }

  @Test
  fun searchLight() =
    capture("search_light", dark = false) {
      SearchUi().Content(searchState(), Modifier.fillMaxSize())
    }

  @Test
  fun searchDark() =
    capture("search_dark", dark = true) {
      SearchUi().Content(searchState(), Modifier.fillMaxSize())
    }

  @Test
  fun detailLight() =
    capture("detail_light", dark = false) {
      ItemUi().Content(detailState(), Modifier.fillMaxSize())
    }

  @Test
  fun detailDark() =
    capture("detail_dark", dark = true) { ItemUi().Content(detailState(), Modifier.fillMaxSize()) }

  @Test
  fun statsLight() =
    capture(
      "stats_light",
      dark = false,
      beforeCapture = { compose.onNodeWithTag("stats.monthBar.4").performClick() },
    ) {
      StatsUi().Content(statsState(), Modifier.fillMaxSize())
    }

  @Test
  fun statsDark() =
    capture(
      "stats_dark",
      dark = true,
      beforeCapture = { compose.onNodeWithTag("stats.monthBar.4").performClick() },
    ) {
      StatsUi().Content(statsState(), Modifier.fillMaxSize())
    }

  @Test
  fun settingsLight() =
    capture("settings_light", dark = false) {
      SettingsUi().Content(settingsState(), Modifier.fillMaxSize())
    }

  @Test
  fun settingsDark() =
    capture("settings_dark", dark = true) {
      SettingsUi().Content(settingsState(), Modifier.fillMaxSize())
    }

  private fun capture(
    name: String,
    dark: Boolean,
    beforeCapture: (() -> Unit)? = null,
    content: @Composable () -> Unit,
  ) {
    compose.setContent {
      HakoTheme(
        appearance = Appearance(mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT),
        systemDark = dark,
      ) {
        Surface(
          modifier = Modifier.fillMaxSize(),
          color = MaterialTheme.colorScheme.background,
          content = content,
        )
      }
    }
    beforeCapture?.invoke()
    compose.waitForIdle()
    compose.onRoot().captureRoboImage("$name.png")
  }
}

private fun settingsState(): SettingsScreen.State =
  SettingsScreen.State(
    groups =
      SettingsGroup.entries.map { group ->
        SettingsScreen.Group(
          group.title,
          SettingsSection.entries
            .filter { it.group == group }
            .map { section ->
              SettingsScreen.Row(
                section,
                section.title,
                when (section) {
                  SettingsSection.APPEARANCE -> "System · Dynamic"
                  SettingsSection.TRACKERS -> "2 of 3 signed in"
                  SettingsSection.SYNC -> "Every 24 hours · Wi-Fi only"
                  SettingsSection.BACKUP ->
                    "Every week · Last run failed: The backup folder's permission was lost. Choose the folder again."
                  SettingsSection.ABOUT -> "1.2.3"
                },
              )
            },
        )
      },
    eventSink = {},
  )

private val FIXED_NOW: Instant = Instant.parse("2026-12-20T12:00:00Z")
private val FIXED_TODAY: LocalDate = LocalDate.of(2026, 12, 20)
private const val FIXTURE_COVER = "file:///hako-fixture/cover.jpg"

private fun homeState(): HomeScreen.State =
  HomeScreen.State(
    cards =
      listOf(
        HomeScreen.Card(
          id = "item-1",
          title = "Clockwork Harbor",
          coverUrl = FIXTURE_COVER,
          kind = Kind.ANIME,
          progress = 8,
          total = 12,
          progressLabel = "8 / 12",
          needsAttention = false,
          airingToday = true,
        ),
        HomeScreen.Card(
          id = "item-2",
          title = "Paper Lantern Alley",
          coverUrl = null,
          kind = Kind.MANGA,
          progress = 34,
          total = 60,
          progressLabel = "34 / 60",
          needsAttention = true,
        ),
        HomeScreen.Card(
          id = "item-3",
          title = "Quiet Meridian",
          coverUrl = FIXTURE_COVER,
          kind = Kind.BOOK,
          progress = 142,
          total = 320,
          progressLabel = "142 / 320",
          needsAttention = false,
        ),
      ),
    inboxCount = 1,
    triage = null,
    refreshing = false,
    loaded = true,
    finishedCount = 3,
    eventSink = {},
  )

private fun finishedState(): FinishedScreen.State =
  FinishedScreen.State(
    rows =
      listOf(
        FinishedScreen.Row("item-1", "Clockwork Harbor", FIXTURE_COVER, "12 / 12"),
        FinishedScreen.Row("item-2", "Paper Lantern Alley", null, "60 / 60", ticked = false),
        FinishedScreen.Row("item-3", "Quiet Meridian", FIXTURE_COVER, "320 / 320"),
      ),
    eventSink = {},
  )

private fun collectionState(
  viewMode: CollectionViewMode,
  period: PeriodFilter? = null,
): CollectionScreen.State =
  CollectionScreen.State(
    tab = CollectionTab.ALL,
    kind = null,
    query = "",
    sort = SortOrder.LAST_UPDATED,
    viewMode = viewMode,
    period = period,
    years = listOf(2026, 2025, 2024),
    hasUndated = true,
    counts =
      mapOf(
        CollectionTab.ALL to 6,
        CollectionTab.CURRENT to 3,
        CollectionTab.PLANNING to 1,
        CollectionTab.COMPLETED to 1,
        CollectionTab.PAUSED to 1,
        CollectionTab.DROPPED to 0,
      ),
    entries =
      listOf(
        CollectionScreen.Entry(
          id = "item-1",
          title = "Clockwork Harbor",
          coverUrl = FIXTURE_COVER,
          kind = Kind.ANIME,
          status = Status.CURRENT,
          progress = 8,
          progressLabel = "8 / 12",
        ),
        CollectionScreen.Entry(
          id = "item-2",
          title = "Paper Lantern Alley",
          coverUrl = null,
          kind = Kind.MANGA,
          status = Status.CURRENT,
          progress = 34,
          progressLabel = "34 / 60",
        ),
        CollectionScreen.Entry(
          id = "item-3",
          title = "Quiet Meridian",
          coverUrl = FIXTURE_COVER,
          kind = Kind.BOOK,
          status = Status.CURRENT,
          progress = 142,
          progressLabel = "142 / 320",
        ),
        CollectionScreen.Entry(
          id = "item-4",
          title = "Glass Orchard",
          coverUrl = FIXTURE_COVER,
          kind = Kind.ANIME,
          status = Status.COMPLETED,
          progress = 24,
          progressLabel = "24 / 24",
        ),
        CollectionScreen.Entry(
          id = "item-5",
          title = "Northbound Express",
          coverUrl = FIXTURE_COVER,
          kind = Kind.MANGA,
          status = Status.PLANNING,
          progress = 0,
          progressLabel = "0 / 48",
        ),
        CollectionScreen.Entry(
          id = "item-6",
          title = "Cedar and Ink",
          coverUrl = FIXTURE_COVER,
          kind = Kind.BOOK,
          status = Status.PAUSED,
          progress = 76,
          progressLabel = "76 / 240",
        ),
      ),
    refreshing = false,
    loaded = true,
    eventSink = {},
  )

private fun exploreState(): ExploreScreen.State {
  val calendarRow = { id: String, title: String ->
    SearchScreen.Row(
      tracker = TrackerId.BANGUMI,
      remoteId = id,
      kind = Kind.ANIME,
      title = title,
      originalTitle = null,
      pickTitle = title,
      coverUrl = null,
      total = 12,
    )
  }
  return ExploreScreen.State(
    cards =
      listOf(
        calendarRow("t-1", "Clockwork Harbor"),
        calendarRow("t-2", "Amber Observatory"),
        calendarRow("t-3", "Silver Rain Station"),
        calendarRow("t-4", "Glass Orchard"),
        calendarRow("t-5", "Tidewater Post"),
        calendarRow("t-6", "Winter Foundry"),
      ),
    source = ExploreScreen.Source.BANGUMI,
    selectedTag = null,
    sectionTitle = "Trending on Bangumi",
    calendar =
      ExploreScreen.State.Calendar(
        days =
          mapOf(
            1 to listOf(calendarRow("c-1", "Monday Bell")),
            2 to listOf(calendarRow("c-2", "Bridge of Chalk"), calendarRow("c-3", "Salt Meadow")),
            3 to
              listOf(
                calendarRow("c-4", "Clockwork Harbor"),
                calendarRow("c-5", "Paper Kite Club"),
                calendarRow("c-6", "Evening Tram"),
              ),
            4 to listOf(calendarRow("c-7", "Harbor Signals")),
            5 to listOf(calendarRow("c-8", "Lantern Pier"), calendarRow("c-9", "North Wind")),
            6 to listOf(calendarRow("c-10", "Maple Courtyard")),
            7 to listOf(calendarRow("c-11", "Sunday Arcade")),
          ),
        selectedDay = 3,
        today = 3,
      ),
    loading = false,
    loadingMore = false,
    failed = false,
    error = null,
    eventSink = {},
  )
}

private fun searchState(): SearchScreen.State =
  SearchScreen.State(
    kind = Kind.ANIME,
    pinned = listOf(TrackerId.BANGUMI, TrackerId.ANILIST),
    query = "Lantern",
    recents = listOf("Harbor", "Meridian"),
    results =
      listOf(
        SearchScreen.Row(
          tracker = TrackerId.BANGUMI,
          remoteId = "s-1",
          kind = Kind.ANIME,
          title = "Paper Lantern Alley",
          originalTitle = "Lantern Alley Chronicles",
          pickTitle = "Paper Lantern Alley",
          coverUrl = null,
          total = 12,
          titles = Titles(original = "Paper Lantern Alley", english = "Lantern Alley Chronicles"),
          inCollection = true,
          itemId = "item-2",
        ),
        SearchScreen.Row(
          tracker = TrackerId.ANILIST,
          remoteId = "s-2",
          kind = Kind.ANIME,
          title = "Lantern Pier",
          originalTitle = "Harbor of Lanterns",
          pickTitle = "Lantern Pier",
          coverUrl = null,
          total = 24,
        ),
        SearchScreen.Row(
          tracker = TrackerId.BANGUMI,
          remoteId = "s-3",
          kind = Kind.ANIME,
          title = "Red Lantern Express",
          originalTitle = null,
          pickTitle = "Red Lantern Express",
          coverUrl = null,
          total = 13,
        ),
      ),
    failures = emptyMap(),
    signedOut = emptyList(),
    searching = false,
    searched = true,
    eventSink = {},
  )

private fun detailState(): ItemScreen.State =
  ItemScreen.State(
    gone = false,
    loaded = true,
    title = "Clockwork Harbor",
    coverUrl = null,
    otherTitles = listOf("Tokei Minato", "Harbor of Gears"),
    kind = Kind.ANIME,
    status = Status.CURRENT,
    progress = 8,
    total = 12,
    trackers =
      listOf(
        ItemScreen.TrackerRow(
          tracker = TrackerId.BANGUMI,
          title = "Clockwork Harbor",
          status = Status.CURRENT,
          progress = 8,
          state = LinkSync.Synced,
        ),
        ItemScreen.TrackerRow(
          tracker = TrackerId.ANILIST,
          title = "Clockwork Harbor",
          status = Status.CURRENT,
          progress = 8,
          state = LinkSync.Synced,
        ),
      ),
    trackingSummary = "2 trackers · Synced",
    tracking =
      TrackingSheet.State(
        itemId = "item-1",
        kind = Kind.ANIME,
        rows = emptyList(),
        picking = null,
        eventSink = {},
      ),
    activity =
      listOf(
        ItemScreen.ActivityRow(
          summary = "+1 → 8",
          badge = "Local",
          source = ActivitySource.LOCAL,
          timestamp = FIXED_NOW.minusSeconds(3600),
        ),
        ItemScreen.ActivityRow(
          summary = "+1 → 7",
          badge = "via Bangumi",
          source = ActivitySource.REMOTE_PULL,
          timestamp = FIXED_NOW.minusSeconds(86_400),
        ),
      ),
    subject =
      ItemScreen.Subject(
        summary =
          "An apprentice watchmaker arrives at a tidal port where the municipal clock regulates every ferry and market bell. Together with a cartographer, she traces a quiet fault running beneath the sea wall.",
        tags = listOf("Slice of Life", "Mystery", "Original", "2026"),
        date = "2026-10-04",
        platform = "TV",
        score = 8.4,
        totalEpisodes = 12,
      ),
    bangumiId = "9001",
    related =
      ItemScreen.Related(
        cards =
          listOf(
            ItemScreen.RelatedCard(
              tracker = TrackerId.BANGUMI,
              remoteId = "9002",
              kind = Kind.ANIME,
              title = "Clockwork Harbor: Winter Bell",
              relation = "Special",
              coverUrl = null,
              inLibrary = false,
            ),
            ItemScreen.RelatedCard(
              tracker = TrackerId.BANGUMI,
              remoteId = "9003",
              kind = Kind.MANGA,
              title = "Clockwork Harbor Side Stories",
              relation = "Adaptation",
              coverUrl = null,
              inLibrary = true,
            ),
          ),
      ),
    correcting = null,
    eventSink = {},
  )

private fun statsState(): StatsScreen.State {
  fun months(
    anime: List<Int>,
    manga: List<Int>,
    book: List<Int>,
  ): List<FinishedMonth> =
    Month.entries.map { month ->
      val index = month.value - 1
      val byKind =
        mapOf(
          Kind.ANIME to anime[index],
          Kind.MANGA to manga[index],
          Kind.BOOK to book[index],
        )
      FinishedMonth(month, byKind.values.sum(), byKind)
    }
  fun oneAWhile(total: Int): List<Int> = List(12) { if (it < total) 1 else 0 }
  val finished =
    FinishedStats(
      thisYear = 28,
      thisMonth = 4,
      allTime = 45,
      currentYear = FIXED_TODAY.year,
      firstYear = 2024,
      years =
        listOf(
          FinishedYear(2026, 28, mapOf(Kind.ANIME to 14, Kind.MANGA to 9, Kind.BOOK to 5)),
          FinishedYear(2025, 12, mapOf(Kind.ANIME to 7, Kind.MANGA to 3, Kind.BOOK to 2)),
          FinishedYear(2024, 5, mapOf(Kind.ANIME to 3, Kind.MANGA to 1, Kind.BOOK to 1)),
        ),
      months =
        mapOf(
          2024 to months(oneAWhile(3), oneAWhile(1), oneAWhile(1)),
          2025 to months(oneAWhile(7), oneAWhile(3), oneAWhile(2)),
          2026 to
            months(
              anime = listOf(2, 1, 0, 3, 1, 2, 1, 0, 2, 1, 0, 1),
              manga = listOf(1, 0, 1, 0, 2, 0, 1, 1, 0, 1, 1, 1),
              book = listOf(0, 0, 0, 1, 0, 0, 0, 0, 1, 1, 1, 1),
            ),
        ),
    )
  return StatsScreen.State(
    finished = finished,
    inProgressByKind = mapOf(Kind.ANIME to 2, Kind.MANGA to 2, Kind.BOOK to 1),
    recent =
      listOf(
        StatsScreen.RecentEntry(
          itemId = "item-1",
          title = "Clockwork Harbor",
          coverUrl = null,
          kind = Kind.ANIME,
          summary = "+1 → 8",
          badge = "Local",
          timestamp = FIXED_NOW.minusSeconds(1800),
        ),
        StatsScreen.RecentEntry(
          itemId = "item-2",
          title = "Paper Lantern Alley",
          coverUrl = null,
          kind = Kind.MANGA,
          summary = "+2 → 34",
          badge = "via AniList",
          timestamp = FIXED_NOW.minusSeconds(7200),
        ),
        StatsScreen.RecentEntry(
          itemId = "item-3",
          title = "Quiet Meridian",
          coverUrl = null,
          kind = Kind.BOOK,
          summary = "+18 → 142",
          badge = "Local",
          timestamp = FIXED_NOW.minusSeconds(86_400),
        ),
      ),
    eventSink = {},
  )
}
