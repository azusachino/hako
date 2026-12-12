package com.azusachino.hako.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.azusachino.hako.accounts.AccountsScreen
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.Library
import com.azusachino.hako.data.LinkSync
import com.azusachino.hako.data.progressLabel
import com.azusachino.hako.inbox.InboxScreen
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.settings.LibraryTab
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.settings.SortOrder
import com.azusachino.hako.sync.SyncScheduler
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * AC-29 and AC-30's grid, read through AC-47's display options. Every card comes from
 * [HakoRepository.library], which the engine writes locally before any network call (rule 1), so +1
 * shows at once and owes its write afterwards. The status tab and the kind filter are the screen's
 * own view state, kept through a rotation by [rememberSaveable]; they are not stored and the engine
 * never reads them. AC-47: the opening tab, the sort order, the grid size and the progress badges
 * are the owner's settings, so they are read from [SettingsStore] — a change reaches the grid while
 * it is open, and a cold start opens on what was stored. The [Navigator] is Circuit's and arrives
 * as an assisted parameter. Source: <https://zacsweers.github.io/metro/latest/circuit/>.
 */
@AssistedInject
class HomePresenter(
  @Assisted private val navigator: Navigator,
  private val repository: HakoRepository,
  private val scheduler: SyncScheduler,
  private val store: SettingsStore,
) : Presenter<HomeScreen.State> {
  @CircuitInject(HomeScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): HomePresenter
  }

  @Composable
  override fun present(): HomeScreen.State {
    val library by repository.library().collectAsState(Library())
    val inbox by repository.inbox().collectAsState(emptyList())
    val settings by store.settings.collectAsState(Settings())
    var refreshing by remember { mutableStateOf(false) }
    // AC-30: the filter the grid opens with, which a rotation keeps.
    var kind by rememberSaveable { mutableStateOf<Kind?>(null) }
    // AC-47: the tab the owner tapped, if any, so the stored tab is what an untouched grid opens on
    // and a tap still wins for the rest of this visit.
    var chosenTab by rememberSaveable { mutableStateOf<Status?>(null) }
    val status = chosenTab ?: settings.libraryTab.status()
    val scope = rememberCoroutineScope()

    // AC-14 and AC-48: one pull when the app opens on this screen, before the owner asks for
    // anything — unless the owner turned *sync on app open* off. The answer comes from the store
    // rather than from the composition's copy of it, so it is the stored one.
    LaunchedEffect(Unit) {
      if (store.settings.first().syncOnOpen) scheduler.enqueuePullNow()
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
      status = status,
      kind = kind,
      gridSize = settings.gridSize,
      progressBadges = settings.progressBadges,
      counts = library.counts(kind),
      cards = library.cards(status, kind, settings.sortOrder),
      emptyLibrary = library.items.isEmpty(),
      refreshing = refreshing,
      inboxCount = inbox.size,
      eventSink = { event ->
        when (event) {
          is HomeScreen.Event.SelectStatus -> chosenTab = event.status
          is HomeScreen.Event.SelectKind -> kind = event.kind
          is HomeScreen.Event.Increment -> scope.launch { repository.increment(event.itemId) }
          is HomeScreen.Event.OpenItem -> navigator.goTo(ItemScreen(event.itemId))
          HomeScreen.Event.OpenAccounts -> navigator.goTo(AccountsScreen)
          HomeScreen.Event.OpenAdd -> navigator.goTo(AddScreen())
          HomeScreen.Event.OpenInbox -> navigator.goTo(InboxScreen)
          HomeScreen.Event.Refresh -> {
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

/**
 * AC-30: the tab counts. Each is the number of items that tab would show under [kind], so a count
 * is never a promise the grid does not keep once the tab is tapped.
 */
private fun Library.counts(kind: Kind?): Map<Status, Int> =
  Status.entries.associateWith { status -> items.count { it.status == status && it.holds(kind) } }

/**
 * AC-29: the selected tab's cards, narrowed by the kind filter, read through the [Library], and
 * ordered by AC-47's sort order.
 */
private fun Library.cards(
  status: Status,
  kind: Kind?,
  order: SortOrder,
): List<HomeScreen.Card> =
  items
    .filter { it.status == status && it.holds(kind) }
    .sortedWith(order.order(this))
    .map { item ->
      HomeScreen.Card(
        id = item.id,
        title = title(item.id),
        // AC-29: the cover comes from the read model, so every screen shows the same one.
        coverUrl = cover(item.id),
        kind = item.kind,
        progress = item.progress,
        progressLabel = item.progressLabel(),
        needsAttention = trackers(item).any { it.state.warns },
      )
    }

/**
 * AC-47's three orders. *Title* reads A to Z; *Last updated* puts the most recent change first,
 * which is the one [Item.statusChangedAt] records; *Progress* puts the furthest along first. A tie
 * falls back to the title, so the grid never reorders itself between two reads of the same library.
 */
private fun SortOrder.order(library: Library): Comparator<Item> {
  val byTitle = compareBy<Item> { library.title(it.id).lowercase() }
  return when (this) {
    SortOrder.TITLE -> byTitle
    SortOrder.LAST_UPDATED -> compareByDescending<Item> { it.statusChangedAt }.then(byTitle)
    SortOrder.PROGRESS -> compareByDescending<Item> { it.progress }.then(byTitle)
  }
}

/** AC-47: the stored opening tab as the grid's own status, one to one. */
private fun LibraryTab.status(): Status =
  when (this) {
    LibraryTab.CURRENT -> Status.CURRENT
    LibraryTab.PLANNING -> Status.PLANNING
    LibraryTab.COMPLETED -> Status.COMPLETED
    LibraryTab.PAUSED -> Status.PAUSED
    LibraryTab.DROPPED -> Status.DROPPED
  }

/** AC-30: a null filter is *All*; anything else narrows the tab to that kind. */
private fun Item.holds(kind: Kind?): Boolean = kind == null || this.kind == kind

/** AC-12 and AC-37: a link owes a write or its last write failed, so the card shows the dot. */
private val LinkSync.warns: Boolean
  get() = this == LinkSync.Pending || this is LinkSync.Failed
