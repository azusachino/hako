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
import com.azusachino.hako.importer.ImportScreen
import com.azusachino.hako.inbox.InboxScreen
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.sync.SyncScheduler
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * AC-29 and AC-30's grid. Every card comes from [HakoRepository.library], which the engine writes
 * locally before any network call (rule 1), so +1 shows at once and owes its write afterwards. The
 * status tab and the kind filter are the screen's own view state, kept through a rotation by
 * [rememberSaveable]; they are not stored and the engine never reads them. The [Navigator] is
 * Circuit's and arrives as an assisted parameter. Source:
 * <https://zacsweers.github.io/metro/latest/circuit/>.
 */
@AssistedInject
class HomePresenter(
  @Assisted private val navigator: Navigator,
  private val repository: HakoRepository,
  private val scheduler: SyncScheduler,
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
    var refreshing by remember { mutableStateOf(false) }
    // AC-30: the tab the grid opens on and the filter it opens with, which a rotation keeps.
    var status by rememberSaveable { mutableStateOf(Status.CURRENT) }
    var kind by rememberSaveable { mutableStateOf<Kind?>(null) }
    val scope = rememberCoroutineScope()

    // AC-14: one pull when the app opens on this screen, before the owner asks for anything.
    LaunchedEffect(Unit) { scheduler.enqueuePullNow() }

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
      counts = library.counts(kind),
      cards = library.cards(status, kind),
      emptyLibrary = library.items.isEmpty(),
      refreshing = refreshing,
      inboxCount = inbox.size,
      eventSink = { event ->
        when (event) {
          is HomeScreen.Event.SelectStatus -> status = event.status
          is HomeScreen.Event.SelectKind -> kind = event.kind
          is HomeScreen.Event.Increment -> scope.launch { repository.increment(event.itemId) }
          is HomeScreen.Event.OpenItem -> navigator.goTo(ItemScreen(event.itemId))
          HomeScreen.Event.OpenAccounts -> navigator.goTo(AccountsScreen)
          HomeScreen.Event.OpenAdd -> navigator.goTo(AddScreen())
          HomeScreen.Event.OpenImport -> navigator.goTo(ImportScreen)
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

/** AC-29: the selected tab's cards, narrowed by the kind filter and read through the [Library]. */
private fun Library.cards(status: Status, kind: Kind?): List<HomeScreen.Card> =
  items
    .filter { it.status == status && it.holds(kind) }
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
    .sortedBy { card -> card.title.lowercase() }

/** AC-30: a null filter is *All*; anything else narrows the tab to that kind. */
private fun Item.holds(kind: Kind?): Boolean = kind == null || this.kind == kind

/** AC-12 and AC-37: a link owes a write or its last write failed, so the card shows the dot. */
private val LinkSync.warns: Boolean
  get() = this == LinkSync.Pending || this is LinkSync.Failed
