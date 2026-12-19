package com.azusachino.hako.explore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.search.SearchScreen
import com.azusachino.hako.search.row
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import java.time.Clock
import java.time.LocalDate
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * design.md §5.1's presenter: one paged read of [TrendingSource] — the unauthenticated Bangumi
 * trending endpoint, or, once [ExploreScreen.Event.SelectTag] names one of Kazumi's 15 tags, the
 * unauthenticated `/v0/search/subjects` read for that tag — appending page after page as
 * [ExploreScreen.Event.LoadMore] arrives, with the first page reloading on
 * [ExploreScreen.Event.Retry] and on every tag swap (§12). Cards are search's own rows
 * (`Candidate.row`), so [ExploreScreen.Event.Open] hands the tap to exactly the flow a search
 * result opens: the item when the collection already links it, the Add & Track sheet prefilled
 * otherwise. Nothing here writes anything.
 *
 * §5.2 adds the calendar read — one unauthenticated `/p1/calendar` call for the whole week,
 * reloaded on [ExploreScreen.Event.RetryCalendar] alone — with the day selector defaulting to today
 * in the device's own zone ([clock], `java.time`, Bangumi's `1` = Monday), and a tapped calendar
 * card flowing through the same [ExploreScreen.Event.Open] the grid's cards use.
 *
 * The [Navigator] is Circuit's, taken as an assisted parameter because it exists per screen; on
 * this screen it only opens a card. Source:
 * <https://zacsweers.github.io/metro/latest/circuit/#assisted-injection>.
 */
@AssistedInject
class ExplorePresenter(
  @Assisted private val navigator: Navigator,
  private val trending: TrendingSource,
  private val repository: HakoRepository,
  private val clock: Clock,
) : Presenter<ExploreScreen.State> {
  @CircuitInject(ExploreScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): ExplorePresenter
  }

  @Composable
  override fun present(): ExploreScreen.State {
    var cards by remember { mutableStateOf(emptyList<SearchScreen.Row>()) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // Paging state the Ui never draws: the tag the grid reads (null is trending), the offset the
    // next page asks from, whether the tracker has no more pages (an empty page says so), and the
    // one retained read — a new page, a retry or a tag swap cancels the still-outstanding one, so
    // an old answer can never write into the new page list.
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableStateOf(0) }
    var endReached by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    // §5.2's calendar state: the week's rows per day key, the day on screen — today until the
    // owner picks another — and the one retained read, which a retry cancels like the grid's.
    val today = remember { LocalDate.now(clock).dayOfWeek.value }
    var calendarDays by remember {
      mutableStateOf(emptyMap<Int, List<SearchScreen.Row>>())
    }
    var selectedDay by remember { mutableStateOf(today) }
    var calendarLoading by remember { mutableStateOf(false) }
    var calendarFailed by remember { mutableStateOf(false) }
    var calendarJob by remember { mutableStateOf<Job?>(null) }

    val tracked by repository.items().collectAsState(initial = emptyList())

    /** One page read of the source on screen, first page or append; the caller's guards decide. */
    fun read(firstPage: Boolean) {
      job?.cancel()
      if (firstPage) {
        loading = true
        loadingMore = false
      } else {
        loadingMore = true
      }
      val asked = offset
      job = scope.launch {
        when (val page = trending.read(selectedTag, PAGE_SIZE, asked)) {
          is TrackerResult.Failed ->
            // A failed append keeps the pages already on screen; a failed first page is §12's
            // error state. Either way the next scroll can ask again.
            if (cards.isEmpty()) failed = true
          is TrackerResult.Ok -> {
            failed = false
            cards = cards + page.value.map { it.row(Kind.ANIME, TrackerId.BANGUMI) }
            offset = asked + page.value.size
            if (page.value.isEmpty()) endReached = true
          }
        }
        loading = false
        loadingMore = false
      }
    }

    /** One `/p1/calendar` read for the whole week; a retry cancels the retained one first. */
    fun loadCalendar() {
      calendarJob?.cancel()
      calendarLoading = true
      calendarJob = scope.launch {
        when (val days = trending.calendar()) {
          is TrackerResult.Failed -> calendarFailed = true
          is TrackerResult.Ok -> {
            calendarFailed = false
            calendarDays =
              days.value.mapValues { (_, subjects) ->
                subjects.map { it.row(Kind.ANIME, TrackerId.BANGUMI) }
              }
          }
        }
        calendarLoading = false
      }
    }

    // §12: the first page of the source on screen loads again — Retry, or a tag swap's reset. The
    // retained read is cancelled first, so an answer to the old source cannot write into the new
    // one (the Retry comment's rule, now covering the tag too).
    fun restart() {
      job?.cancel()
      cards = emptyList()
      offset = 0
      endReached = false
      failed = false
      read(firstPage = true)
    }

    /** §12's calendar Retry: the calendar alone reloads, and the grid keeps whatever it had. */
    fun retryCalendar() {
      calendarJob?.cancel()
      calendarFailed = false
      loadCalendar()
    }

    // The first page loads when the tab first shows; a tab revisit starts over, the way Kazumi's
    // popular page fetches fresh on each visit. The calendar loads alongside it, the same rule.
    LaunchedEffect(Unit) {
      if (cards.isEmpty() && !failed && !loading) read(firstPage = true)
      if (calendarDays.isEmpty() && !calendarFailed && !calendarLoading) loadCalendar()
    }

    val sink: (ExploreScreen.Event) -> Unit = sink@{ event ->
      when (event) {
        ExploreScreen.Event.Retry -> {
          // Retry starts the list over: the error state is only on screen while it is empty, but a
          // retry asked while an append is out must still reset to the first page, so the retained
          // read is cancelled first.
          restart()
        }
        is ExploreScreen.Event.SelectTag -> {
          // Kazumi's tag menu: a tag swap restarts the grid on the tagged source, and *Popular*
          // returns to trending. Re-picking the tag already on screen leaves the grid alone.
          if (event.tag == selectedTag) return@sink
          selectedTag = event.tag
          restart()
        }
        is ExploreScreen.Event.SelectDay -> {
          // §5.2: a day switch is a local redraw of the row already in memory — the week was read
          // once, so switching asks for nothing. A day outside the week is not a tab at all.
          if (event.day in 1..DAYS_PER_WEEK) selectedDay = event.day
        }
        ExploreScreen.Event.RetryCalendar -> retryCalendar()
        ExploreScreen.Event.LoadMore -> {
          // The Ui asks liberally as the grid nears its end; the guards keep it to one page at a
          // time, none past the end, and nothing before the first page has landed.
          if (loading || loadingMore || endReached || cards.isEmpty()) return@sink
          read(firstPage = false)
        }
        is ExploreScreen.Event.Open -> {
          // A calendar card and a grid card share the event: the week's rows are searched first,
          // then the grid's — a subject that airs today and trends is the same (tracker, id), and
          // either row opens the same flow.
          val row =
            calendarDays.values.flatten().firstOrNull { row ->
              row.tracker == event.tracker && row.remoteId == event.remoteId
            }
              ?: cards.firstOrNull { it.tracker == event.tracker && it.remoteId == event.remoteId }
              ?: return@sink
          val itemId = tracked.ownedBy()[row.tracker to row.remoteId]
          if (itemId != null) {
            navigator.goTo(ItemScreen(itemId))
          } else {
            // The pick's names per language ride along when the tracker sent any, exactly as a
            // search result's tap does (AC-58).
            val names = row.titles.takeIf { it != Titles() }
            navigator.goTo(
              AddScreen(
                prefill =
                  AddScreen.Prefill(
                    tracker = row.tracker,
                    remoteId = row.remoteId,
                    kind = row.kind,
                    title = row.pickTitle,
                    original = row.originalTitle,
                    coverUrl = row.coverUrl,
                    total = row.total,
                    names =
                      names?.let {
                        AddScreen.Prefill.Names(
                          original = it.original,
                          localized = it.localized,
                          romaji = it.romaji,
                          english = it.english,
                        )
                      },
                  ),
              ),
            )
          }
        }
      }
    }

    return ExploreScreen.State(
      cards =
        cards.map { row ->
          // AC-59: the card knows it is already tracked, exactly as a search row does — a card the
          // collection links opens the item, and the state says which, so a test can await it.
          row.badgedBy(tracked)
        },
      selectedTag = selectedTag,
      calendar =
        ExploreScreen.State.Calendar(
          days = calendarDays.mapValues { (_, rows) -> rows.map { it.badgedBy(tracked) } },
          selectedDay = selectedDay,
          today = today,
          loading = calendarLoading,
          failed = calendarFailed,
        ),
      loading = loading,
      loadingMore = loadingMore,
      failed = failed,
      eventSink = sink,
    )
  }

  private companion object {
    /** Kazumi's popular page size (`bangumi_api.dart:171`: `limit = 24`), both sources paged at. */
    const val PAGE_SIZE = 24

    /** Bangumi's calendar week: `1` is Monday and `7` Sunday, ISO's own order too. */
    const val DAYS_PER_WEEK = 7
  }
}

/** AC-59's `In Collection` index, the one a search result's tap reads too: link -> item id. */
private fun List<Item>.ownedBy(): Map<Pair<TrackerId, String>, String> = buildMap {
  for (item in this@ownedBy) {
    for (link in item.links) put(link.tracker to link.remoteId, item.id)
  }
}

/** The row that knows it is already tracked, exactly as a search row is badged (AC-59). */
private fun SearchScreen.Row.badgedBy(tracked: List<Item>): SearchScreen.Row =
  tracked.ownedBy()[tracker to remoteId]?.let { copy(inCollection = true, itemId = it) } ?: this

/** One page of the source on screen: a tag's ranked subjects, or trending when no tag is set. */
private suspend fun TrendingSource.read(
  tag: String?,
  limit: Int,
  offset: Int,
): TrackerResult<List<Candidate>> =
  if (tag == null) trending(limit, offset) else tagged(tag, limit, offset)
