package com.azusachino.hako.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.accounts.AccountsScreen
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.Library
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
 * AC-9 to AC-12's list. Every row comes from [HakoRepository.library], which the engine writes
 * locally before any network call (rule 1), so +1 shows at once and owes its write afterwards. The
 * [Navigator] is Circuit's and arrives as an assisted parameter. Source:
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
      title = "hako",
      items =
        library.inProgress().map { item ->
          HomeScreen.Row(
            id = item.id,
            title = library.title(item.id),
            progress = item.progressLabel(),
            trackers = library.trackers(item),
          )
        },
      refreshing = refreshing,
      inboxCount = inbox.size,
      eventSink = { event ->
        when (event) {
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
