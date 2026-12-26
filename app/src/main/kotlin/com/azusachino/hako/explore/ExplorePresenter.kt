package com.azusachino.hako.explore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.search.SearchScreen
import com.azusachino.hako.search.openTarget
import com.azusachino.hako.search.ownedBy
import com.azusachino.hako.search.row
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.foundation.LocalRecordLifecycle
import com.slack.circuit.foundation.NonPausablePresenter
import com.slack.circuit.retained.rememberRetained
import com.slack.circuit.runtime.Navigator
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import java.time.Clock
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
 * §5.3 adds AniList trending as the grid's second source (the lead's placement: the grid loads more
 * forever, so a second section beneath it would be unreachable): [ExploreScreen.Event.SelectSource]
 * swaps between Bangumi's — trending or the selected tag, the tag kept across the swap — and
 * AniList's `TRENDING_DESC` pages, restarting the paging either way. An AniList row carries
 * [TrackerId.ANILIST], so its tap opens exactly the flow an AniList Global Search result opens. The
 * state's title names the source on screen, and the Ui reads it verbatim.
 *
 * §12's errors say why (owner phone review 2026-12-20): a failed first page maps rule 10's failure
 * to a sentence — a rate limit names the tracker and counts its `Retry-After` seconds down,
 * retrying once when they elapse and leaving the Retry button after that; an unreachable network
 * says the owner is offline; anything else says the section could not load — and the calendar's
 * read maps to the same sentences. The session's last successful pages ([ExploreSessionCache],
 * memory only) are what a tag or source swap and a tab revisit restore, so switching sources or
 * tabs never spends a tracker's limit on pages already on screen; Retry alone asks the network
 * again.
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
  private val session: ExploreSessionCache,
  private val calendar: ExploreCalendar,
) : NonPausablePresenter<ExploreScreen.State> {
  @CircuitInject(ExploreScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): ExplorePresenter
  }

  @Composable
  override fun present(): ExploreScreen.State {
    // Retain only the owner's choices (source, tag, day) across pushed pages; the settled grid and
    // calendar live in `session`, so initializing from them draws frame 1 on predictive back
    // (AC-86) without retaining failed/asked flags that would strand a cancelled read.
    var selectedSource by rememberRetained { mutableStateOf(ExploreScreen.Source.BANGUMI) }
    var selectedTag by rememberRetained { mutableStateOf<String?>(null) }
    var selectedPeriod by rememberRetained { mutableStateOf<ExploreScreen.Period?>(null) }
    // AC-91: the current year comes from the presenter's clock, never a literal; the menu offers
    // next year back to 1990, newest first.
    val currentYear = LocalDate.now(clock).year
    val years = remember(currentYear) { ((currentYear + 1) downTo FIRST_YEAR).toList() }
    val initialGrid = remember { session.grid(selectedSource, selectedTag, selectedPeriod) }
    var cards by remember { mutableStateOf(initialGrid?.cards.orEmpty()) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var offset by remember { mutableStateOf(initialGrid?.offset ?: 0) }
    var page by remember { mutableStateOf(initialGrid?.page ?: 1) }
    var endReached by remember { mutableStateOf(initialGrid?.endReached ?: false) }
    var job by remember { mutableStateOf<Job?>(null) }
    // §12's error with its reason (owner review 2026-12-20): the failed first page's sentence, the
    // rate limit's ticking countdown, and the one automatic retry it ends in — a later automatic
    // retry is never scheduled, and a Retry, tag or source swap starts a fresh episode.
    var error by remember { mutableStateOf<ExploreScreen.Error?>(null) }
    var countdownJob by remember { mutableStateOf<Job?>(null) }
    var autoRetrySpent by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // §5.2's calendar state: the week's rows per day key, the day on screen — today until the
    // owner picks another — and the one retained read, which a retry cancels like the grid's.
    val today = remember { LocalDate.now(clock).dayOfWeek.value }
    var calendarDays by remember { mutableStateOf(calendar.cached().orEmpty()) }
    var selectedDay by rememberRetained { mutableStateOf(today) }
    var calendarLoading by remember { mutableStateOf(false) }
    var calendarFailed by remember { mutableStateOf(false) }
    var calendarError by remember { mutableStateOf<ExploreScreen.Error?>(null) }
    var calendarJob by remember { mutableStateOf<Job?>(null) }
    var calendarCountdownJob by remember { mutableStateOf<Job?>(null) }
    var calendarAutoRetrySpent by remember { mutableStateOf(false) }

    var lastTracked by rememberRetained { mutableStateOf(emptyList<Item>()) }
    val tracked by
      produceState(lastTracked) {
        repository.items().collect {
          lastTracked = it
          value = it
        }
      }

    /** One page read of the source on screen, first page or append; the caller's guards decide. */
    fun read(firstPage: Boolean) {
      job?.cancel()
      if (firstPage) {
        loading = true
        loadingMore = false
      } else {
        loadingMore = true
      }
      val askedOffset = offset
      val askedPage = page
      job = scope.launch {
        when (
          val result =
            trending.read(
              selectedSource,
              selectedTag,
              selectedPeriod,
              PAGE_SIZE,
              askedOffset,
              askedPage,
            )
        ) {
          is TrackerResult.Failed -> {
            // A failed append keeps the pages already on screen; a failed first page is §12's
            // error state — the sentence the failure maps to (owner review 2026-12-20), a rate
            // limit counting down to its one automatic retry. Either way the next scroll can
            // ask again.
            if (cards.isEmpty()) {
              countdownJob?.cancel()
              val rateLimited = result.failure as? TrackerFailure.RateLimited
              val seconds = rateLimited?.retryAfter?.inWholeSeconds?.toInt() ?: 0
              val name = trackerName(selectedSource)
              val autoRetry = rateLimited != null && !autoRetrySpent
              failed = true
              error =
                when {
                  autoRetry && seconds >= 1 ->
                    ExploreScreen.Error(busy(name, seconds), seconds, autoRetrying = true)
                  rateLimited != null -> ExploreScreen.Error(busySpent(name))
                  result.failure is TrackerFailure.Transient -> ExploreScreen.Error(OFFLINE)
                  else -> ExploreScreen.Error(TRENDING_FAILED)
                }
              if (autoRetry) {
                autoRetrySpent = true
                if (seconds >= 1) {
                  // The visible countdown, one tick a second; the retry goes out when it
                  // elapses.
                  countdownJob = scope.launch {
                    var left = seconds
                    while (left > 0) {
                      delay(1.seconds)
                      left -= 1
                      if (left > 0) {
                        error = error?.copy(message = busy(name, left), retryAfterSeconds = left)
                      }
                    }
                    failed = false
                    error = null
                    read(firstPage = true)
                  }
                } else {
                  // A `Retry-After` of zero is no wait: the one retry goes out at once.
                  failed = false
                  error = null
                  read(firstPage = true)
                }
              }
            }
          }
          is TrackerResult.Ok -> {
            failed = false
            error = null
            when (selectedSource) {
              ExploreScreen.Source.BANGUMI -> {
                cards = cards + result.value.map { it.row(Kind.ANIME, TrackerId.BANGUMI) }
                offset = askedOffset + result.value.size
              }
              ExploreScreen.Source.ANILIST -> {
                // AC-59/§5.3: the row carries the AniList tracker, so the tap routes to exactly
                // the flow an AniList Global Search result opens.
                cards = cards + result.value.map { it.row(Kind.ANIME, TrackerId.ANILIST) }
                page = askedPage + 1
              }
            }
            if (result.value.isEmpty()) endReached = true
            // The session keeps the source's pages where they reached, so a swap back or a tab
            // revisit never asks the tracker for them twice (owner review 2026-12-20).
            session.putGrid(
              selectedSource,
              selectedTag,
              selectedPeriod,
              ExploreSessionCache.Grid(cards, offset, page, endReached),
            )
          }
        }
        loading = false
        loadingMore = false
      }
    }

    /** One `/p1/calendar` read for the whole week; a retry bypasses the session's snapshot. */
    fun loadCalendar(force: Boolean) {
      calendarJob?.cancel()
      if (!force) {
        val snapshot = calendar.cached()
        if (snapshot != null) {
          calendarDays = snapshot
          calendarLoading = false
          calendarFailed = false
          calendarError = null
          return
        }
      }
      calendarLoading = true
      calendarJob = scope.launch {
        when (val days = calendar.read(force = force)) {
          is TrackerResult.Failed -> {
            // The calendar's failure reads as the same sentences the grid's does, Bangumi's name
            // among them (owner review 2026-12-20), a rate limit counting down to its one
            // automatic retry.
            calendarCountdownJob?.cancel()
            val rateLimited = days.failure as? TrackerFailure.RateLimited
            val seconds = rateLimited?.retryAfter?.inWholeSeconds?.toInt() ?: 0
            val autoRetry = rateLimited != null && !calendarAutoRetrySpent
            calendarFailed = true
            calendarError =
              when {
                autoRetry && seconds >= 1 ->
                  ExploreScreen.Error(busy("Bangumi", seconds), seconds, autoRetrying = true)
                rateLimited != null -> ExploreScreen.Error(busySpent("Bangumi"))
                days.failure is TrackerFailure.Transient -> ExploreScreen.Error(OFFLINE)
                else -> ExploreScreen.Error(CALENDAR_FAILED)
              }
            if (autoRetry) {
              calendarAutoRetrySpent = true
              if (seconds >= 1) {
                calendarCountdownJob = scope.launch {
                  var left = seconds
                  while (left > 0) {
                    delay(1.seconds)
                    left -= 1
                    if (left > 0) {
                      calendarError =
                        calendarError?.copy(
                          message = busy("Bangumi", left),
                          retryAfterSeconds = left,
                        )
                    }
                  }
                  calendarFailed = false
                  calendarError = null
                  loadCalendar(force = true)
                }
              } else {
                calendarFailed = false
                calendarError = null
                loadCalendar(force = true)
              }
            }
          }
          is TrackerResult.Ok -> {
            calendarFailed = false
            calendarError = null
            calendarDays = days.value
          }
        }
        calendarLoading = false
      }
    }

    // §12: the first page of the source on screen loads again. Retry asks the network even when
    // the session holds pages — it is the one way a cached grid refreshes — and resets the rate
    // limit's spent retry; a tag or source swap restores the session's snapshot for the source it
    // names and asks the network only when there is none. The retained read and countdown are
    // cancelled first, so an old answer cannot write into the new page list.
    fun restart(force: Boolean) {
      job?.cancel()
      countdownJob?.cancel()
      autoRetrySpent = false
      failed = false
      error = null
      if (!force) {
        val snapshot = session.grid(selectedSource, selectedTag, selectedPeriod)
        if (snapshot != null) {
          cards = snapshot.cards
          offset = snapshot.offset
          page = snapshot.page
          endReached = snapshot.endReached
          loading = false
          loadingMore = false
          return
        }
      }
      cards = emptyList()
      offset = 0
      page = 1
      endReached = false
      read(firstPage = true)
    }

    /** §12's calendar Retry: the calendar alone reloads; the grid keeps whatever it had. */
    fun retryCalendar() {
      calendarJob?.cancel()
      calendarCountdownJob?.cancel()
      calendarAutoRetrySpent = false
      calendarFailed = false
      calendarError = null
      loadCalendar(force = true)
    }

    // A previewed screen during a predictive back gesture starts no network work (AC-86). Once
    // active, the session cache answers settled reads without a second request, while any read or
    // countdown that was cancelled before settling runs again.
    val isActive = LocalRecordLifecycle.current.isActive
    LaunchedEffect(isActive) {
      if (!isActive) return@LaunchedEffect
      restart(force = false)
      loadCalendar(force = false)
    }

    // One snapshot per event (Molecule recomposes on every write, so an event's writes must land
    // together — a frame could otherwise draw the new source's title over the old source's cards;
    // the same atomicity covers a tag swap and Retry's reset).
    fun handle(event: ExploreScreen.Event) {
      when (event) {
        ExploreScreen.Event.Retry -> {
          // Retry starts the list over: the error state is only on screen while it is empty, but a
          // retry asked while an append is out must still reset to the first page, so the retained
          // read is cancelled first. The network is asked even when the session holds pages.
          restart(force = true)
        }
        is ExploreScreen.Event.SelectTag -> {
          // Kazumi's tag menu: a tag swap restores the tagged source's session snapshot (asking the
          // network only when there is none) and *Popular* returns to trending's. Re-picking the
          // tag already on screen leaves the grid alone.
          if (event.tag == selectedTag) return
          selectedTag = event.tag
          restart(force = false)
        }
        is ExploreScreen.Event.SelectPeriod -> {
          // AC-91: a period change restarts the grid on the new period's first page, restoring
          // that period's own snapshot when the session holds one; re-picking leaves it alone.
          if (event.period == selectedPeriod) return
          selectedPeriod = event.period
          restart(force = false)
        }
        is ExploreScreen.Event.SelectSource -> {
          // §5.3's source switch: AniList replaces the grid's source — its trending pages, the
          // tag menu hidden — and switching back returns Bangumi's, the selected tag kept. A swap
          // restores the new source's snapshot, exactly as a tag swap does; re-picking the source
          // on screen leaves the grid alone.
          if (event.source == selectedSource) return
          selectedSource = event.source
          restart(force = false)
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
          if (loading || loadingMore || endReached || cards.isEmpty()) return
          read(firstPage = false)
        }
        is ExploreScreen.Event.Open -> {
          // A calendar card and a grid card share the event: the week's rows are searched first,
          // then the grid's — a subject that airs today and trends is the same (tracker, id), and
          // either row opens the same flow. The item when the collection links it; the work's own
          // detail page otherwise, whose *Add to tracking* opens the pre-filled sheet (owner
          // request 2026-12-20).
          val row =
            calendarDays.values.flatten().firstOrNull { row ->
              row.tracker == event.tracker && row.remoteId == event.remoteId
            }
              ?: cards.firstOrNull { it.tracker == event.tracker && it.remoteId == event.remoteId }
              ?: return
          navigator.goTo(row.openTarget(tracked.ownedBy()))
        }
      }
    }

    val sink: (ExploreScreen.Event) -> Unit = { event ->
      Snapshot.withMutableSnapshot { handle(event) }
    }

    return ExploreScreen.State(
      cards =
        cards.map { row ->
          // AC-59: the card knows it is already tracked, exactly as a search row does — a card the
          // collection links opens the item, and the state says which, so a test can await it.
          row.badgedBy(tracked)
        },
      source = selectedSource,
      selectedTag = selectedTag,
      period = selectedPeriod,
      years = years,
      sectionTitle = sectionTitle(selectedSource, selectedTag, selectedPeriod),
      calendar =
        ExploreScreen.State.Calendar(
          days = calendarDays.mapValues { (_, rows) -> rows.map { it.badgedBy(tracked) } },
          selectedDay = selectedDay,
          today = today,
          loading = calendarLoading,
          failed = calendarFailed,
          error = calendarError,
        ),
      loading = loading,
      loadingMore = loadingMore,
      failed = failed,
      error = error,
      eventSink = sink,
    )
  }

  private companion object {
    /** Kazumi's popular page size (`bangumi_api.dart:171`: `limit = 24`), both sources paged at. */
    const val PAGE_SIZE = 24

    /** AC-91's oldest year in the period menu, the years running newest first from next year. */
    const val FIRST_YEAR = 1990

    /** Bangumi's calendar week: `1` is Monday and `7` Sunday, ISO's own order too. */
    const val DAYS_PER_WEEK = 7
  }
}

/** The rate-limit sentence's tracker: the grid's source, and always Bangumi for the calendar. */
private fun trackerName(source: ExploreScreen.Source): String =
  when (source) {
    ExploreScreen.Source.BANGUMI -> "Bangumi"
    ExploreScreen.Source.ANILIST -> "AniList"
  }

/** The rate-limited section's sentence while its one automatic retry is still ahead. */
private fun busy(name: String, seconds: Int): String = "$name is busy. Retrying in ${seconds}s…"

/** The rate-limited section's sentence once the one automatic retry is spent: the Retry button. */
private fun busySpent(name: String): String = "$name is busy. Try again shortly."

/** An unreachable network (rule 10's transient case) as the owner reads it. */
private const val OFFLINE = "You're offline"

/** The grid's every-other-failure sentence; the calendar's names itself. */
private const val TRENDING_FAILED = "Couldn't load trending"

private const val CALENDAR_FAILED = "Couldn't load the calendar"

/** The trending section's titles (design.md §5.1, §5.3): Kazumi's popular header, and AniList's. */
private const val TRENDING_TITLE = "Trending on Bangumi"

private const val ANILIST_TITLE = "Trending on AniList"

/** The row that knows it is already tracked, exactly as a search row is badged (AC-59). */
private fun SearchScreen.Row.badgedBy(tracked: List<Item>): SearchScreen.Row =
  tracked.ownedBy()[tracker to remoteId]?.let { copy(inCollection = true, itemId = it) } ?: this

/** The section title names the source, the tag and the chosen period (AC-91). */
private fun sectionTitle(
  source: ExploreScreen.Source,
  tag: String?,
  period: ExploreScreen.Period?,
): String =
  when (source) {
    ExploreScreen.Source.ANILIST ->
      if (period == null) ANILIST_TITLE else "${period.label} on AniList"
    ExploreScreen.Source.BANGUMI ->
      when {
        tag != null && period != null -> "$tag · ${period.label}"
        tag != null -> tag
        period != null -> "${period.label} on Bangumi"
        else -> TRENDING_TITLE
      }
  }

/**
 * One page of the source on screen: a tag's or period's ranked subjects, trending, or AniList's.
 */
private suspend fun TrendingSource.read(
  source: ExploreScreen.Source,
  tag: String?,
  period: ExploreScreen.Period?,
  perPage: Int,
  offset: Int,
  page: Int,
): TrackerResult<List<Candidate>> =
  when (source) {
    ExploreScreen.Source.BANGUMI -> {
      // No period and no tag keeps today's unauthenticated trending call.
      if (tag == null && period == null) {
        trending(perPage, offset)
      } else {
        val range = period?.let(::airDateRange)
        tagged(tag, perPage, offset, range?.first, range?.second)
      }
    }
    // AniList pages by page number, not an offset (design.md §5.3).
    ExploreScreen.Source.ANILIST ->
      trendingAniList(page, perPage, period?.season?.name, period?.year)
  }

/**
 * AC-91's Bangumi `filter.air_date` bounds for one period: the first of the month the season opens
 * on as `>=`, and the first of the month after it closes as `<` (the OpenAPI document's comparison
 * strings, `YYYY-MM-DD`). Winter is January–March, Spring April–June, Summer July–September, Fall
 * October–December; a whole year runs January to the next January.
 */
private fun airDateRange(period: ExploreScreen.Period): Pair<String, String> {
  val (startMonth, endMonth, endYear) =
    when (period.season) {
      null -> Triple(1, 1, period.year + 1)
      ExploreScreen.Season.WINTER -> Triple(1, 4, period.year)
      ExploreScreen.Season.SPRING -> Triple(4, 7, period.year)
      ExploreScreen.Season.SUMMER -> Triple(7, 10, period.year)
      ExploreScreen.Season.FALL -> Triple(10, 1, period.year + 1)
    }
  // LocalDate.toString() is ISO YYYY-MM-DD in Latin digits whatever the device's locale.
  return LocalDate.of(period.year, startMonth, 1).toString() to
    LocalDate.of(endYear, endMonth, 1).toString()
}
