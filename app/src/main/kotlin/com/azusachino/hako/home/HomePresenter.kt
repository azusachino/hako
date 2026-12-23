package com.azusachino.hako.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.Library
import com.azusachino.hako.data.LinkSync
import com.azusachino.hako.data.progressLabel
import com.azusachino.hako.explore.ExploreCalendar
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.search.SearchScreen
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.shell.Destination
import com.azusachino.hako.shell.switchTab
import com.azusachino.hako.sync.SyncScheduler
import com.azusachino.hako.triage.TriageSheetPresenter
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.foundation.NonPausablePresenter
import com.slack.circuit.retained.rememberRetained
import com.slack.circuit.runtime.Navigator
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import java.time.Clock
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * AC-62's active desk, read through [HakoRepository.library] — rule 1's list, so `+1`, the keypad's
 * page and `Finish` land before any network call and owe their writes afterwards. The cards are the
 * `CURRENT` items only, newest edit first by [Item.updatedAt]; a completion moves off the desk. The
 * snackbar's `Undo` goes through [HakoRepository.undoLastLog], which restores the item, its owed
 * writes and deletes the action's transient `activity_log` row (rule 13). AC-69's triage banner and
 * the [TriageSheetPresenter] behind its `Review` ride on the same state. AC-14 and AC-48: one pull
 * on app open, unless *sync on app open* is off — the answer read from the store, not from the
 * composition's copy. Source: <https://zacsweers.github.io/metro/latest/circuit/>.
 */
@AssistedInject
class HomePresenter(
  @Assisted private val navigator: Navigator,
  private val repository: HakoRepository,
  private val scheduler: SyncScheduler,
  private val store: SettingsStore,
  private val calendar: ExploreCalendar,
  private val clock: Clock,
) : NonPausablePresenter<HomeScreen.State> {
  @CircuitInject(HomeScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): HomePresenter
  }

  @Composable
  override fun present(): HomeScreen.State {
    // The library's first emission gates the empty state (the pullstall report of 2026-12-20):
    // before it the desk is unknown, not empty, so a read still waiting behind a pull can never
    // draw "Nothing in progress" — the same gate CollectionPresenter holds. Room always emits
    // the current table first, so the first non-null value here is that first real load.
    // Retaining the last emitted snapshot across a pushed detail screen lets predictive back draw
    // the real desk on frame 1 (AC-86) without waiting for Room to re-emit.
    var lastLibrary by rememberRetained { mutableStateOf<Library?>(null) }
    val library by
      produceState(lastLibrary) {
        repository.library().collect {
          lastLibrary = it
          value = it
        }
      }
    // AC-69: the DAO's inbox query already leaves the ignored entries out, so the count is the
    // open one — the banner's own number.
    var lastInboxCount by rememberRetained { mutableStateOf(0) }
    val inboxCount by
      produceState(lastInboxCount) {
        repository.inbox().collect {
          lastInboxCount = it.size
          value = it.size
        }
      }
    val triage = remember(repository) { TriageSheetPresenter(repository) }.present()
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // AC-85: Bangumi's weekly calendar marks current anime linked to Bangumi that air today.
    // Wait for both the library and the stored enabled-plugins set before asking, so disabled
    // Bangumi or a desk without eligible anime never triggers a request.
    var lastBangumiEnabled by rememberRetained { mutableStateOf<Boolean?>(null) }
    val bangumiEnabled by
      produceState(lastBangumiEnabled) {
        store.settings.collect {
          val enabled = TrackerId.BANGUMI in it.enabledPlugins
          lastBangumiEnabled = enabled
          value = enabled
        }
      }
    var calendarDays by rememberRetained(calendar) { mutableStateOf(calendar.cached()) }
    if (calendarDays == null) {
      calendar.cached()?.let { calendarDays = it }
    }
    var calendarRequested by rememberRetained(calendar) { mutableStateOf(false) }
    var today by remember(clock) { mutableStateOf(LocalDate.now(clock).dayOfWeek.value) }
    val hasEligibleAnime =
      library?.items?.any {
        it.status == Status.CURRENT && it.kind == Kind.ANIME && it.link(TrackerId.BANGUMI) != null
      } == true
    val shouldReadCalendar = bangumiEnabled == true && hasEligibleAnime

    LaunchedEffect(shouldReadCalendar) {
      if (!shouldReadCalendar || calendarRequested) return@LaunchedEffect
      calendarRequested = true
      when (val result = calendar.read(force = false)) {
        is TrackerResult.Ok -> calendarDays = result.value
        // AC-85: a failure or rate limit is silent on Home — no error, no spinner, no retry loop.
        is TrackerResult.Failed -> {}
      }
    }

    val airingTodayIds =
      if (bangumiEnabled == true) {
        calendarDays?.get(today).orEmpty().mapTo(mutableSetOf()) { it.remoteId }
      } else {
        emptySet()
      }

    // AC-14 and AC-48: the pull before the owner asks for anything — unless the owner turned
    // *sync on app open* off. Retained per screen record so starting and cancelling a predictive
    // back gesture never triggers a second app-open pull (AC-86).
    var appOpenPulled by rememberRetained { mutableStateOf(false) }
    LaunchedEffect(Unit) {
      if (!appOpenPulled) {
        appOpenPulled = true
        if (store.settings.first().syncOnOpen) scheduler.enqueuePullNow()
      }
    }

    // AC-14: the pull runs in WorkManager, so the indicator is not tied to the worker; it stops
    // after a beat rather than spinning on a pull that changed nothing.
    LaunchedEffect(refreshing) {
      if (refreshing) {
        delay(REFRESH_INDICATOR)
        refreshing = false
      }
    }

    return HomeScreen.State(
      cards = (library ?: Library()).desk(airingTodayIds),
      inboxCount = inboxCount,
      triage = triage,
      refreshing = refreshing,
      loaded = library != null,
      eventSink = { event ->
        when (event) {
          is HomeScreen.Event.Increment -> scope.launch { repository.increment(event.itemId) }
          is HomeScreen.Event.SetPage ->
            scope.launch { repository.log(event.itemId, progress = event.page) }
          is HomeScreen.Event.Finish ->
            // US-1: `Finish` is COMPLETED at the known total — at the progress read, when the
            // total is unknown. One log action, so one owed write per link and one activity row.
            (library ?: Library()).item(event.itemId)?.let { item ->
              scope.launch {
                repository.log(event.itemId, progress = item.total, status = Status.COMPLETED)
              }
            }
          is HomeScreen.Event.Undo -> scope.launch { repository.undoLastLog(event.itemId) }
          is HomeScreen.Event.OpenItem -> navigator.goTo(ItemScreen(event.itemId))
          // US-1: the empty desk's two ways out are tabs, not screens pushed above Home. *Search to
          // Add* lands on the Explore tab with Global Search opened on it — the same push the tab's
          // top-bar search glyph makes (design.md §5.1) — and the shelf is the Collection tab.
          HomeScreen.Event.OpenSearch -> {
            navigator.switchTab(Destination.EXPLORE)
            navigator.goTo(SearchScreen)
          }
          HomeScreen.Event.OpenCollection -> navigator.switchTab(Destination.COLLECTION)
          HomeScreen.Event.Refresh -> {
            today = LocalDate.now(clock).dayOfWeek.value
            refreshing = true
            scheduler.enqueuePullNow()
          }
          HomeScreen.Event.Resumed -> {
            today = LocalDate.now(clock).dayOfWeek.value
          }
        }
      },
    )
  }

  private companion object {
    const val REFRESH_INDICATOR: Long = 1_500
  }
}

/**
 * AC-62: the desk's cards — the `CURRENT` items only, ordered by `updatedAt` descending, the way
 * AC-58 stamps every edit; a tie falls back to the title, so the desk never reorders itself between
 * two reads of the same library.
 */
private fun Library.desk(airingTodayIds: Set<String>): List<HomeScreen.Card> =
  items
    .filter { it.status == Status.CURRENT }
    .sortedWith(compareByDescending<Item> { it.updatedAt }.thenBy { title(it.id).lowercase() })
    .map { item ->
      HomeScreen.Card(
        id = item.id,
        title = title(item.id),
        // AC-58: the cover the app owns, not one a link confirmed.
        coverUrl = item.coverUrl,
        kind = item.kind,
        progress = item.progress,
        total = item.total,
        progressLabel = item.progressLabel(),
        needsAttention = trackers(item).any { it.state.warns },
        // AC-85: match by identity only — the item's Bangumi link remote id.
        airingToday =
          item.kind == Kind.ANIME && item.link(TrackerId.BANGUMI)?.remoteId in airingTodayIds,
      )
    }

/** AC-12 and AC-37: a link owes a write or its last write failed, so the card shows the dot. */
private val LinkSync.warns: Boolean
  get() = this == LinkSync.Pending || this is LinkSync.Failed
