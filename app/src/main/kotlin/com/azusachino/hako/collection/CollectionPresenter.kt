package com.azusachino.hako.collection

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.PeriodFilter
import com.azusachino.hako.core.model.ReleaseDate
import com.azusachino.hako.core.model.Season
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.Library
import com.azusachino.hako.data.progressLabel
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.settings.CollectionTab
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.settings.SortOrder
import com.azusachino.hako.shell.CollectionScreen
import com.azusachino.hako.sync.SyncScheduler
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.foundation.NonPausablePresenter
import com.slack.circuit.retained.rememberRetained
import com.slack.circuit.runtime.Navigator
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * AC-65 and AC-66's shelf, read through [HakoRepository.library] — rule 1's list, so a change the
 * owner makes lands before any network call. The opening tab, sort and view come from the settings
 * store (`collectionTab`, `sortOrder`, `collectionViewMode`); the tab, kind and query tapped on the
 * shelf are view state a rotation keeps ([rememberSaveable]) and nothing stores, while the view,
 * grid size, progress badges and sort write back to the store (AC-66, AC-89, AC-92), so the choice
 * survives a restart. Source: <https://zacsweers.github.io/metro/latest/circuit/>.
 */
@AssistedInject
class CollectionPresenter(
  @Assisted private val navigator: Navigator,
  private val repository: HakoRepository,
  private val scheduler: SyncScheduler,
  private val store: SettingsStore,
) : NonPausablePresenter<CollectionScreen.State> {
  @CircuitInject(CollectionScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): CollectionPresenter
  }

  @Composable
  override fun present(): CollectionScreen.State {
    // The library's first emission gates the empty state: before it the shelf is unknown, not
    // empty, so returning to the tab cannot ghost "Nothing on the shelf yet" over a load still
    // in flight (the owner's review of 2026-12-20). Room always emits the current table first,
    // so the first non-null value here is that first real load. Retaining the last snapshot lets
    // predictive back draw the real shelf on frame 1 (AC-86).
    var lastLibrary by rememberRetained { mutableStateOf<Library?>(null) }
    val library by
      produceState(lastLibrary) {
        repository.library().collect {
          lastLibrary = it
          value = it
        }
      }
    var lastSettings by rememberRetained { mutableStateOf(Settings()) }
    val settings by
      produceState(lastSettings) {
        store.settings.collect {
          lastSettings = it
          value = it
        }
      }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    // AC-65: the tab, kind and query the owner chose, if any, so the stored defaults are what an
    // untouched shelf opens on and a tap still wins for the rest of this visit.
    var chosenTab by rememberSaveable { mutableStateOf<CollectionTab?>(null) }
    var kind by rememberSaveable { mutableStateOf<Kind?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    // AC-89: completed works are hidden in *All* until *Show completed* is tapped, and the choice
    // lasts for the visit only (never stored).
    var showCompleted by rememberSaveable { mutableStateOf(false) }
    // AC-96: the release period chosen on the shelf, kept for the visit only and starting at *Any
    // time*. Stored as saveable primitives so a rotation keeps the choice.
    var periodYear by rememberSaveable { mutableStateOf<Int?>(null) }
    var periodSeason by rememberSaveable { mutableStateOf<String?>(null) }
    var periodNoDate by rememberSaveable { mutableStateOf(false) }
    val tab = chosenTab ?: settings.collectionTab
    val sort = settings.sortOrder
    val settled = library ?: Library()
    val period: PeriodFilter? =
      when {
        periodNoDate -> PeriodFilter.NoDate
        periodYear != null ->
          PeriodFilter.Year(periodYear!!, periodSeason?.let { Season.valueOf(it) })
        else -> null
      }
    // AC-96: each work's release date is derived once per library change, never per redraw, so a
    // 2200-work shelf stays quick. A work with no dated link has no date.
    val dates: Map<String, ReleaseDate?> =
      remember(library) {
        library?.items?.associate { it.id to ReleaseDate.of(it.links) }.orEmpty()
      }
    val years =
      remember(dates, kind) {
        settled.items
          .filter { it.holds(kind) }
          .mapNotNull { dates[it.id]?.year }
          .distinct()
          .sortedDescending()
      }
    val hasUndated =
      remember(dates, kind) { settled.items.any { it.holds(kind) && dates[it.id] == null } }
    val view =
      remember(settled, tab, kind, query, sort, showCompleted, period, dates) {
        settled.shelfView(tab, kind, query, sort, showCompleted, period, dates)
      }

    // AC-14: the pull runs in WorkManager, so the indicator stops after a beat rather than
    // spinning on a pull that changed nothing.
    LaunchedEffect(refreshing) {
      if (refreshing) {
        delay(REFRESH_INDICATOR)
        refreshing = false
      }
    }

    return CollectionScreen.State(
      tab = tab,
      kind = kind,
      query = query,
      sort = sort,
      viewMode = settings.collectionViewMode,
      gridSize = settings.gridSize,
      progressBadges = settings.progressBadges,
      showCompleted = showCompleted,
      period = period,
      years = years,
      hasUndated = hasUndated,
      hiddenCompletedMatches = view.hiddenCompletedMatches,
      emptyByPeriod = view.emptyByPeriod,
      needsShowCompletedAndClearPeriod = view.needsShowCompletedAndClearPeriod,
      counts = view.counts,
      entries = view.entries,
      refreshing = refreshing,
      loaded = library != null,
      eventSink = { event ->
        when (event) {
          is CollectionScreen.Event.SelectTab -> chosenTab = event.tab
          is CollectionScreen.Event.SelectKind -> {
            // AC-96: leaving *Anime* with a season chosen keeps its year, in one atomic snapshot
            // so no frame draws the season under the new kind.
            Snapshot.withMutableSnapshot {
              kind = event.kind
              if (event.kind != Kind.ANIME && periodYear != null && periodSeason != null) {
                periodSeason = null
              }
            }
          }
          is CollectionScreen.Event.Query -> query = event.text
          is CollectionScreen.Event.SelectSort ->
            // AC-92: the sort is the owner's, not this visit's — it is written where the settings
            // store lives, as the view toggle does, so a cold start opens on what was chosen.
            scope.launch { store.update { it.copy(sortOrder = event.sort) } }
          is CollectionScreen.Event.SelectView ->
            // AC-66: the view mode is the owner's, not this visit's — it is written where the
            // settings sections write, so a cold start opens on what was chosen.
            scope.launch { store.update { it.copy(collectionViewMode = event.mode) } }
          is CollectionScreen.Event.SelectGridSize ->
            // AC-47 and AC-89: written where Settings -> Collection writes, so both agree.
            scope.launch { store.update { it.copy(gridSize = event.gridSize) } }
          is CollectionScreen.Event.SetProgressBadges ->
            scope.launch { store.update { it.copy(progressBadges = event.enabled) } }
          is CollectionScreen.Event.SetShowCompleted -> showCompleted = event.show
          is CollectionScreen.Event.SelectPeriod ->
            Snapshot.withMutableSnapshot {
              when (val chosen = event.period) {
                null -> {
                  periodYear = null
                  periodSeason = null
                  periodNoDate = false
                }
                PeriodFilter.NoDate -> {
                  periodNoDate = true
                  periodYear = null
                  periodSeason = null
                }
                is PeriodFilter.Year -> {
                  periodNoDate = false
                  periodYear = chosen.year
                  periodSeason = chosen.season?.name
                }
              }
            }
          is CollectionScreen.Event.OpenItem -> navigator.goTo(ItemScreen(event.itemId))
          is CollectionScreen.Event.SetStatus ->
            scope.launch { repository.log(event.itemId, status = event.status) }
          CollectionScreen.Event.Refresh -> {
            refreshing = true
            scheduler.enqueuePullNow()
          }
        }
      },
    )
  }

  private companion object {
    const val REFRESH_INDICATOR: Long = 1_500
  }
}

/** AC-65, AC-89 and AC-96: the shelf built once per redraw — counts, entries and empty hints. */
internal data class ShelfView(
  val counts: Map<CollectionTab, Int>,
  val entries: List<CollectionScreen.Entry>,
  val hiddenCompletedMatches: Int,
  val emptyByPeriod: Boolean,
  val needsShowCompletedAndClearPeriod: Boolean,
)

/**
 * AC-65, AC-89 and AC-96: one pass over the library builds the selected tab's entries, every tab's
 * count and the empty-state hints together, so a redraw filters once, sorts once and maps each
 * visible work to its entry once (AC-96's quick shelf at 2200 works).
 */
internal fun Library.shelfView(
  tab: CollectionTab,
  kind: Kind?,
  query: String,
  order: SortOrder,
  showCompleted: Boolean,
  period: PeriodFilter?,
  dates: Map<String, ReleaseDate?>,
): ShelfView {
  val inKind = items.filter { it.holds(kind) }
  val inPeriod = if (period == null) inKind else inKind.filter { it.holds(period, dates) }
  val counts =
    CollectionTab.entries.associateWith { each ->
      inPeriod.count { each.holds(it, showCompleted) }
    }
  val matchingInPeriod =
    if (query.isBlank()) inPeriod else inPeriod.filter { it.matches(this, query) }
  val entries =
    matchingInPeriod
      .filter { tab.holds(it, showCompleted) }
      .sortedWith(order.order(this))
      .map { item ->
        CollectionScreen.Entry(
          id = item.id,
          title = title(item.id),
          coverUrl = cover(item.id),
          kind = item.kind,
          status = item.status,
          progress = item.progress,
          progressLabel = item.progressLabel(),
        )
      }
  val empty = entries.isEmpty()
  val hiddenCompletedMatches =
    if (empty && tab == CollectionTab.ALL && !showCompleted) {
      matchingInPeriod.count { it.status == Status.COMPLETED }
    } else {
      0
    }
  val ignoringPeriod =
    if (period != null && empty) {
      if (query.isBlank()) inKind else inKind.filter { it.matches(this, query) }
    } else {
      emptyList()
    }
  val emptyByPeriod = period != null && empty && ignoringPeriod.any { tab.holds(it, showCompleted) }
  val needsShowCompletedAndClearPeriod =
    period != null &&
      empty &&
      tab == CollectionTab.ALL &&
      !showCompleted &&
      hiddenCompletedMatches == 0 &&
      !emptyByPeriod &&
      ignoringPeriod.any { it.status == Status.COMPLETED }
  return ShelfView(
    counts = counts,
    entries = entries,
    hiddenCompletedMatches = hiddenCompletedMatches,
    emptyByPeriod = emptyByPeriod,
    needsShowCompletedAndClearPeriod = needsShowCompletedAndClearPeriod,
  )
}

/**
 * AC-65 and AC-89: `All` holds everything except completed works while they are hidden; the
 * *Completed* tab always holds its own status; every other status tab holds its status only.
 */
private fun CollectionTab.holds(item: Item, showCompleted: Boolean): Boolean =
  when (this) {
    CollectionTab.ALL -> showCompleted || item.status != Status.COMPLETED
    CollectionTab.CURRENT -> item.status == Status.CURRENT
    CollectionTab.PLANNING -> item.status == Status.PLANNING
    CollectionTab.COMPLETED -> item.status == Status.COMPLETED
    CollectionTab.PAUSED -> item.status == Status.PAUSED
    CollectionTab.DROPPED -> item.status == Status.DROPPED
  }

/** AC-65: a null filter is *All*; anything else narrows the tab to that kind. */
private fun Item.holds(kind: Kind?): Boolean = kind == null || this.kind == kind

/**
 * AC-96: *Any time* holds everything; a year holds any date in it, a season only a date with a
 * month in it, and *No date* only a work with none.
 */
private fun Item.holds(period: PeriodFilter?, dates: Map<String, ReleaseDate?>): Boolean =
  period == null || period.matches(dates[id])

/**
 * AC-65's inline search: the display title, the stored title, and every `Titles` language —
 * original, localized, romaji, english — match, case-insensitively, by substring. The stored title
 * keeps matching on its own: the display title now reads `titles` native-first, and a query typed
 * for the name an older add stored must still find the item. An empty query matches everything.
 */
private fun Item.matches(library: Library, query: String): Boolean {
  if (query.isBlank()) return true
  val needle = query.trim()
  val names =
    sequenceOf(
        library.title(id),
        library.storedTitles[id],
        titles.original,
        titles.localized,
        titles.romaji,
        titles.english,
      )
      .filterNotNull()
  return names.any { it.contains(needle, ignoreCase = true) }
}

/**
 * AC-65's three orders. *Title* reads A to Z; *Last updated* puts the most recent change first,
 * reading [Item.updatedAt] — the stamp every status or progress edit carries, `+1` included (AC-58)
 * — and not `statusChangedAt`, which only a status move writes; *Progress* puts the furthest along
 * first. A tie falls back to the title, so the shelf never reorders itself between two reads.
 */
private fun SortOrder.order(library: Library): Comparator<Item> {
  val byTitle = compareBy<Item> { library.title(it.id).lowercase() }
  return when (this) {
    SortOrder.TITLE -> byTitle
    SortOrder.LAST_UPDATED -> compareByDescending<Item> { it.updatedAt }.then(byTitle)
    SortOrder.PROGRESS -> compareByDescending<Item> { it.progress }.then(byTitle)
  }
}
