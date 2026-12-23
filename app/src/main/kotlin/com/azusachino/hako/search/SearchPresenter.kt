package com.azusachino.hako.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.azusachino.hako.add.ItemSetup
import com.azusachino.hako.add.SearchOutcome
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerPlugin
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.foundation.LocalRecordLifecycle
import com.slack.circuit.foundation.NonPausablePresenter
import com.slack.circuit.retained.rememberRetained
import com.slack.circuit.runtime.Navigator
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * AC-59's presenter, searching as the owner types (design.md §5.4): the query and the kind are
 * debounced 400 ms, so the trackers — AniList rate-limits — are asked once per settled query and
 * never per keystroke; the IME search action asks at once. The pinned plugin set comes from
 * [TrackerPluginRegistry.pinnedFor] — the Enable and *Pin in Global Search* preferences the
 * settings own — and one query becomes one concurrent search per plugin: each plugin's rows land as
 * its own answer finishes, so a slow or failing plugin never holds another's back. The searches are
 * [ItemSetup.search] — the same call the Add & Track sheet makes, on the same tokens — so this
 * screen adds no second way to ask a tracker, and nothing is written here except
 * [Event.CreateLocalItem]'s 0-link item.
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
) : NonPausablePresenter<SearchScreen.State> {
  @CircuitInject(SearchScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): SearchPresenter
  }

  @Composable
  override fun present(): SearchScreen.State {
    // What the owner typed and what the trackers answered outlive a page pushed above this screen,
    // so Back returns to the same search and asks nothing again. The running job does not: its
    // scope ends with the composition, so a search left unanswered is asked again on return.
    var kind by rememberRetained { mutableStateOf(Kind.ANIME) }
    var query by rememberRetained { mutableStateOf("") }
    var recents by rememberRetained { mutableStateOf(emptyList<String>()) }
    var rows by rememberRetained { mutableStateOf(emptyList<SearchScreen.Row>()) }
    // The previous search's rows, held while the running search has none of its own yet: the old
    // results stay visible until new ones arrive, with no flash of empty between queries.
    var keptRows by remember { mutableStateOf(emptyList<SearchScreen.Row>()) }
    var failures by rememberRetained { mutableStateOf(emptyMap<TrackerId, String>()) }
    var signedOut by rememberRetained { mutableStateOf(emptyList<TrackerId>()) }
    var searching by remember { mutableStateOf(false) }
    // The (query, kind) pair whose search completed — every plugin answered — or `null` while the
    // standing search has not. One value, written whole: the state's `searched` is this pair
    // equaling what is on screen, so *No results* can only name a query whose own search has run,
    // and a composition between two writes can never name one that has not.
    var answeredFor by rememberRetained { mutableStateOf<Pair<String, Kind>?>(null) }
    // The search's identity: the query and kind the running — or completed — search was for. The
    // dedup asks nothing for a pair already in flight or answered; the debounced flow cancels the
    // standing job the moment a different pair arrives; and `searched` on the state is true only
    // while the completed search is this pair.
    var askedQuery by rememberRetained { mutableStateOf<String?>(null) }
    var askedKind by rememberRetained { mutableStateOf<Kind?>(null) }
    // The search runs as one retained job: a new query or kind cancels it, so a slow plugin's
    // still-outstanding ask from the last search can never write its rows or failures — or settle
    // `searching`/`searched` with its own outstanding count — into the answer now on screen.
    var searchJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    // AC-72: the pinned plugins are the settings' answer, live — a pin or an Enable change reaches
    // the chips and the next search without a restart.
    val pinned by registry.pinnedFor(kind).collectAsState(initial = emptyList())
    var lastTracked by rememberRetained { mutableStateOf(emptyList<Item>()) }
    val tracked by
      produceState(lastTracked) {
        repository.items().collect {
          lastTracked = it
          value = it
        }
      }

    /** AC-59: (plugin, remote id) -> item id, for the `In Collection` badge and its tap. */
    val ownedBy = remember(tracked) { tracked.ownedBy() }

    fun clear() {
      searchJob?.cancel()
      searchJob = null
      askedQuery = null
      askedKind = null
      rows = emptyList()
      keptRows = emptyList()
      failures = emptyMap()
      signedOut = emptyList()
      searching = false
      answeredFor = null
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

    /**
     * One search, from either trigger: the debounced settle and the IME submit both land here. The
     * dedup is the submit's rule — the same query and kind already in flight or answered is not
     * asked again — and a new search cancels the standing one, whose outstanding asks can then
     * write nothing (the `searchJob` rule). Only the submit records a recent: a debounced search is
     * a stream of typing, and typing fills no recents.
     */
    fun searchNow(typed: String, asked: Kind, record: Boolean) {
      // In flight is the job's own liveness, not `searching`: a standing search a newer edit just
      // cancelled keeps `searching` true until its replacement settles, but it is no longer a
      // search to dedup against — the same query retyped then asks again.
      if (
        typed == askedQuery &&
          asked == askedKind &&
          (searchJob?.isActive == true || answeredFor == (typed to asked))
      ) {
        return
      }
      if (record) {
        recents = (listOf(typed) + recents).distinct().take(RECENT_LIMIT)
      }
      askedQuery = typed
      askedKind = asked
      searchJob?.cancel()
      failures = emptyMap()
      signedOut = emptyList()
      // The held rows are exactly the ones on screen when the new search starts. While a
      // predecessor search is still in flight its held rows are on screen, so they stay held — a
      // restart whose predecessor never answered cannot wipe them. But a search that settled —
      // empty included, the no-plugins early return as much as a finished ask — left *No results*
      // on the screen: nothing of the older queries is held, and none of their answers walks back
      // on while the newer search runs.
      keptRows = rows.ifEmpty { if (searching) keptRows else emptyList() }
      searching = true
      answeredFor = null
      rows = emptyList()
      searchJob = scope.launch {
        // The query set is read at the moment of the search, not from the composition's cached
        // list, so a pin changed a beat ago is honoured; it is the registry's answer for this kind.
        val plugins = registry.pinnedFor(asked).first()
        if (plugins.isEmpty()) {
          searching = false
          answeredFor = typed to asked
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
              answeredFor = typed to asked
            }
          }
        }
      }
    }

    // Search as you type (design.md §5.4): the query and the kind observed as one snapshot flow,
    // 400 ms of quiet after the last edit asking the trackers once. A blank or below-minimum
    // query clears the results and asks nothing — now, not after the wait, which is why this is
    // debounce's shape by hand (`collectLatest` + `delay`) rather than the `debounce` operator.
    // `collectLatest` drops a not-yet-run search the moment a newer edit or kind arrives — and a
    // different pair cancels the standing search *before* the wait, not after it: the old job's
    // outstanding asks may otherwise write rows, failures or a stale settle straight through the
    // quiet window (the `searchJob` rule, honoured at the edit rather than at the settle).
    val isActive = LocalRecordLifecycle.current.isActive
    LaunchedEffect(isActive) {
      if (!isActive) return@LaunchedEffect
      snapshotFlow { query.trim() to kind }
        .distinctUntilChanged()
        .collectLatest { (typed, asked) ->
          if (!meetsMinimumQuery(typed)) {
            clear()
            return@collectLatest
          }
          if (typed != askedQuery || asked != askedKind) searchJob?.cancel()
          delay(SEARCH_DEBOUNCE_MS)
          searchNow(typed, asked, record = false)
        }
    }

    val sink: (SearchScreen.Event) -> Unit = sink@{ event ->
      when (event) {
        is SearchScreen.Event.ChooseKind -> {
          // The kind rides the same debounced flow as the query: the change re-runs the search
          // for the new kind, and the old kind's results stay on screen until its first answer.
          kind = event.kind
        }
        is SearchScreen.Event.ChangeQuery -> {
          query = event.query
        }
        SearchScreen.Event.Search -> {
          // The IME action: no debounce. searchNow's dedup keeps a query already in flight or
          // answered from being asked again.
          val typed = query.trim()
          if (meetsMinimumQuery(typed)) searchNow(typed, kind, record = true)
        }
        is SearchScreen.Event.Open -> {
          // The identity is (tracker, remote id) — the same key the In Collection badge and the
          // collection index use — because two plugins can answer the same remote id. The item
          // when the collection links it; the work's own detail page otherwise, whose *Add to
          // tracking* opens the pre-filled sheet (owner request 2026-12-20).
          val row =
            rows.firstOrNull { it.tracker == event.tracker && it.remoteId == event.remoteId }
              ?: return@sink
          // A result opened is a search that proved itself: the query joins the recents the way
          // an IME submit's does. A debounced search alone never records one.
          val typed = query.trim()
          if (meetsMinimumQuery(typed)) {
            recents = (listOf(typed) + recents).distinct().take(RECENT_LIMIT)
          }
          navigator.goTo(row.openTarget(ownedBy))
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
        // The old results stay on screen until the running search's first answer replaces them;
        // a completed search that found nothing falls through to *No results*.
        rows
          .ifEmpty { if (searching) keptRows else emptyList() }
          .map { row ->
            ownedBy[row.tracker to row.remoteId]?.let { row.copy(inCollection = true, itemId = it) }
              ?: row
          },
      failures = failures,
      signedOut = signedOut,
      searching = searching,
      // *No results* is the completed search's own answer, and only while its query and kind are
      // still the ones on screen: during the wait for a newer edit the old completion names
      // nothing.
      searched = answeredFor == (query.trim() to kind),
      eventSink = sink,
    )
  }

  private companion object {
    /** The recent queries the screen keeps, most recent first. */
    const val RECENT_LIMIT = 5
  }
}

/** The quiet a query must settle for before the trackers are asked (design.md §5.4). */
internal const val SEARCH_DEBOUNCE_MS = 400L

/**
 * The minimum-query rule (design.md §5.4): blank or whitespace asks nothing, two characters are the
 * minimum, and one is enough when the text carries CJK — Han, Hiragana, Katakana or Hangul —
 * because one of those characters already carries a word. Below the minimum the trackers are not
 * asked (AniList rate-limits) and no *No results* is shown.
 */
internal fun meetsMinimumQuery(typed: String): Boolean =
  typed.isNotBlank() && (typed.length >= 2 || typed.any { it.isCjk() })

/** One character of Han, Hiragana, Katakana or Hangul. */
private fun Char.isCjk(): Boolean {
  val code = code
  return (code in 0x3400..0x4DBF || // Han, CJK Extension A
    code in 0x4E00..0x9FFF || // Han, Unified Ideographs
    code in 0x3040..0x309F || // Hiragana
    code in 0x30A0..0x30FF || // Katakana
    code in 0x1100..0x11FF || // Hangul Jamo
    code in 0x3130..0x318F || // Hangul Compatibility Jamo
    code in 0xAC00..0xD7AF) // Hangul Syllables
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
