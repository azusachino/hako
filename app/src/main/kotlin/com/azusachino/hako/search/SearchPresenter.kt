package com.azusachino.hako.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.add.ItemSetup
import com.azusachino.hako.add.SearchOutcome
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerPlugin
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * AC-59's presenter. The pinned plugin set comes from [TrackerPluginRegistry.pinnedFor] — the
 * Enable and *Pin in Global Search* preferences the settings own — and one query becomes one
 * concurrent search per plugin: each plugin's rows land as its own answer finishes, so a slow or
 * failing plugin never holds another's back. The searches are [ItemSetup.search] — the same call
 * the Add & Track sheet makes, on the same tokens — so this screen adds no second way to ask a
 * tracker, and nothing is written here except [Event.CreateLocalItem]'s 0-link item.
 *
 * The [Navigator] is Circuit's, taken as an assisted parameter because it exists per screen; on
 * this screen it only opens a result — the item, or the Add & Track sheet — because the search
 * itself is the Explore tab's root and is never pushed above another tab. Source:
 * <https://zacsweers.github.io/metro/latest/circuit/#assisted-injection>.
 */
@AssistedInject
class SearchPresenter(
  @Assisted private val navigator: Navigator,
  private val setup: ItemSetup,
  private val tokens: TokenStore,
  private val registry: TrackerPluginRegistry,
  private val repository: HakoRepository,
) : Presenter<SearchScreen.State> {
  @CircuitInject(SearchScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): SearchPresenter
  }

  @Composable
  override fun present(): SearchScreen.State {
    var kind by remember { mutableStateOf(Kind.ANIME) }
    var query by remember { mutableStateOf("") }
    var recents by remember { mutableStateOf(emptyList<String>()) }
    var rows by remember { mutableStateOf(emptyList<SearchScreen.Row>()) }
    var failures by remember { mutableStateOf(emptyMap<TrackerId, String>()) }
    var signedOut by remember { mutableStateOf(emptyList<TrackerId>()) }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    // The search runs as one retained job: a new query or kind cancels it, so a slow plugin's
    // still-outstanding ask from the last search can never write its rows or failures — or settle
    // `searching`/`searched` with its own outstanding count — into the answer now on screen.
    var searchJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    // AC-72: the pinned plugins are the settings' answer, live — a pin or an Enable change reaches
    // the chips and the next search without a restart.
    val pinned by registry.pinnedFor(kind).collectAsState(initial = emptyList())
    val tracked by repository.items().collectAsState(initial = emptyList())

    /** AC-59: (plugin, remote id) -> item id, for the `In Collection` badge and its tap. */
    val ownedBy = remember(tracked) { tracked.ownedBy() }

    fun clear() {
      searchJob?.cancel()
      searchJob = null
      rows = emptyList()
      failures = emptyMap()
      signedOut = emptyList()
      searching = false
      searched = false
    }

    /** AC-59: one plugin's answer, as this screen's rows or its own failure. */
    suspend fun askOne(plugin: TrackerPlugin, asked: Kind, typed: String) {
      // The auth gate is the plugin descriptor's: a public-search plugin is asked with the blank
      // token its endpoint expects when signed out (ItemSetup passes `token.orEmpty()`), while an
      // auth-gated one with no token is not asked at all and is named on the screen.
      if (plugin.searchRequiresAuth && tokens.token(plugin.id) == null) {
        signedOut = signedOut + plugin.id
        return
      }
      when (val answer = setup.search(asked, plugin.id, typed)) {
        is SearchOutcome.Found -> rows = rows + answer.candidates.map { it.row(asked, plugin.id) }
        is SearchOutcome.Failed -> failures = failures + (plugin.id to answer.message)
      }
    }

    fun search() {
      val typed = query.trim()
      if (typed.isEmpty()) return
      recents = (listOf(typed) + recents).distinct().take(RECENT_LIMIT)
      val asked = kind
      clear()
      searching = true
      searchJob = scope.launch {
        // The query set is read at the moment of the search, not from the composition's cached
        // list, so a pin changed a beat ago is honoured; it is the registry's answer for this kind.
        val plugins = registry.pinnedFor(asked).first()
        if (plugins.isEmpty()) {
          searching = false
          searched = true
          return@launch
        }
        var outstanding = plugins.size
        for (plugin in plugins) {
          // AC-59: one launch per plugin — a slow or failing plugin cannot block another's answer,
          // because each writes only its own rows and its own failure.
          launch {
            askOne(plugin, asked, typed)
            outstanding -= 1
            if (outstanding == 0) {
              searching = false
              searched = true
            }
          }
        }
      }
    }

    val sink: (SearchScreen.Event) -> Unit = sink@{ event ->
      when (event) {
        is SearchScreen.Event.ChooseKind -> {
          kind = event.kind
          clear()
        }
        is SearchScreen.Event.ChangeQuery -> {
          query = event.query
        }
        SearchScreen.Event.Search -> search()
        is SearchScreen.Event.Open -> {
          // The identity is (tracker, remote id) — the same key the In Collection badge and the
          // collection index use — because two plugins can answer the same remote id.
          val row =
            rows.firstOrNull { it.tracker == event.tracker && it.remoteId == event.remoteId }
              ?: return@sink
          val itemId = ownedBy[row.tracker to row.remoteId]
          if (itemId != null) {
            navigator.goTo(ItemScreen(itemId))
          } else {
            // AC-58: the pick's names per language ride along when the tracker sent any, so the
            // item stores its own titles; a candidate that carried none opens the sheet without.
            val names = row.titles.takeIf { it != Titles() }
            navigator.goTo(
              AddScreen(
                prefill =
                  AddScreen.Prefill(
                    tracker = row.tracker,
                    remoteId = row.remoteId,
                    kind = row.kind,
                    title = row.pickTitle,
                    // The original-language name itself, the one queryFor prefers for a Bangumi
                    // pick — not the row's secondary line, which now names the owner's language.
                    original = row.titles.original?.takeIf { it.isNotBlank() } ?: row.originalTitle,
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
        is SearchScreen.Event.RemoveRecent -> recents = recents.filterNot { it == event.query }
        SearchScreen.Event.ClearRecents -> recents = emptyList()
        is SearchScreen.Event.CreateLocalItem ->
          scope.launch {
            setup.createLocal(
              title = event.title,
              kind = kind,
              status = event.status,
              total = event.total,
            )
          }
      }
    }

    return SearchScreen.State(
      kind = kind,
      pinned = pinned.map { it.id },
      query = query,
      recents = recents,
      results =
        rows.map { row ->
          ownedBy[row.tracker to row.remoteId]?.let { row.copy(inCollection = true, itemId = it) }
            ?: row
        },
      failures = failures,
      signedOut = signedOut,
      searching = searching,
      searched = searched,
      eventSink = sink,
    )
  }

  private companion object {
    /** The recent queries the screen keeps, most recent first. */
    const val RECENT_LIMIT = 5
  }
}

/**
 * AC-59's row: the headline is the native name first — the owner's title preference — and the line
 * under it is the localized one when it differs (AC-26); [Candidate.titles] carries both, and a
 * candidate that carries none falls back to its `title` and `alternateTitle`.
 * [SearchScreen.Row.pickTitle] stays the pick's own name, which is what the sheet records (AC-9).
 */
internal fun Candidate.row(kind: Kind, tracker: TrackerId): SearchScreen.Row {
  val headline = titles.display(fallback = title) ?: title
  val localized = titles.display(preferLocalized = true, fallback = alternateTitle)
  return SearchScreen.Row(
    tracker = tracker,
    remoteId = remoteId,
    kind = kind,
    title = headline,
    originalTitle = localized?.takeIf { it.isNotBlank() && it != headline },
    pickTitle = title,
    coverUrl = coverUrl,
    total = total,
    titles = titles,
  )
}

/** AC-59's `In Collection` index: every link the collection holds, to the item that owns it. */
private fun List<Item>.ownedBy(): Map<Pair<TrackerId, String>, String> = buildMap {
  for (item in this@ownedBy) {
    for (link in item.links) put(link.tracker to link.remoteId, item.id)
  }
}
