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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * design.md §5.1's presenter: one paged read of `TrendingSource` — the unauthenticated Bangumi
 * trending endpoint — appending page after page as [Event.LoadMore] arrives, with the first page
 * reloading on [Event.Retry] (§12). Cards are search's own rows (`Candidate.row`), so [Event.Open]
 * hands the tap to exactly the flow a search result opens: the item when the collection already
 * links it, the Add & Track sheet prefilled otherwise. Nothing here writes anything.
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
    // Paging state the Ui never draws: the offset the next page asks from, whether the tracker has
    // no more pages (an empty page says so), and the one retained read — a new page or a retry
    // cancels the still-outstanding one, so an old answer can never write into the new page list.
    var offset by remember { mutableStateOf(0) }
    var endReached by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    val tracked by repository.items().collectAsState(initial = emptyList())

    /** One page read, first page or append; the caller's guards decide which reads are allowed. */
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
        when (val page = trending.trending(PAGE_SIZE, asked)) {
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

    // The first page loads when the tab first shows; a tab revisit starts over, the way Kazumi's
    // popular page fetches fresh on each visit.
    LaunchedEffect(Unit) {
      if (cards.isEmpty() && !failed && !loading) read(firstPage = true)
    }

    val sink: (ExploreScreen.Event) -> Unit = sink@{ event ->
      when (event) {
        ExploreScreen.Event.Retry -> {
          // Retry starts the list over: the error state is only on screen while it is empty, but a
          // retry asked while an append is out must still reset to the first page, so the retained
          // read is cancelled first.
          job?.cancel()
          cards = emptyList()
          offset = 0
          endReached = false
          failed = false
          read(firstPage = true)
        }
        ExploreScreen.Event.LoadMore -> {
          // The Ui asks liberally as the grid nears its end; the guards keep it to one page at a
          // time, none past the end, and nothing before the first page has landed.
          if (loading || loadingMore || endReached || cards.isEmpty()) return@sink
          read(firstPage = false)
        }
        is ExploreScreen.Event.Open -> {
          val row =
            cards.firstOrNull { it.tracker == event.tracker && it.remoteId == event.remoteId }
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
          tracked.ownedBy()[row.tracker to row.remoteId]?.let {
            row.copy(inCollection = true, itemId = it)
          } ?: row
        },
      loading = loading,
      loadingMore = loadingMore,
      failed = failed,
      eventSink = sink,
    )
  }

  private companion object {
    /** Kazumi's popular page size (`bangumi_api.dart:171`: `limit = 24`). */
    const val PAGE_SIZE = 24
  }
}

/** AC-59's `In Collection` index, the one a search result's tap reads too: link -> item id. */
private fun List<Item>.ownedBy(): Map<Pair<TrackerId, String>, String> = buildMap {
  for (item in this@ownedBy) {
    for (link in item.links) put(link.tracker to link.remoteId, item.id)
  }
}
