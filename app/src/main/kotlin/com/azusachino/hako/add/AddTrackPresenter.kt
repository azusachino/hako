package com.azusachino.hako.add

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.CandidateFacts
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerPlugin
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * AC-60 and AC-61's presenter: the Add & Track sheet behind [AddScreen]. On open it reads the
 * pick's facts (publicly, when the pick's plugin is a signed-out public-search one), then asks
 * every *other* enabled, signed-in plugin that supports the kind — one concurrent search each — and
 * pre-selects each answer's [bestMatch]. `Confirm`, `Change` (an inline re-search on that one
 * plugin) and `Skip` shape the links; `Add to Collection` and `Mark Finished` write the item and
 * its confirmed links once, through [ItemSetup.create]'s single `repository.add` (AC-61's owed
 * writes, drain and one LOCAL row are the repository's own, tested there).
 *
 * The [Navigator] and the [AddScreen] are Circuit's assisted parameters
 * (<https://zacsweers.github.io/metro/latest/circuit/#assisted-injection>), and every tracker call
 * goes through [ItemSetup], so the screen holds only what it shows.
 */
@AssistedInject
class AddTrackPresenter(
  @Assisted private val navigator: Navigator,
  @Assisted private val screen: AddScreen,
  private val setup: ItemSetup,
  private val registry: TrackerPluginRegistry,
  private val tokens: TokenStore,
) : Presenter<AddScreen.State> {
  @CircuitInject(AddScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator, @Assisted screen: AddScreen): AddTrackPresenter
  }

  @Composable
  override fun present(): AddScreen.State {
    var kind by remember { mutableStateOf(screen.prefill?.kind ?: Kind.ANIME) }
    var picked by remember { mutableStateOf<AddScreen.Row?>(null) }
    // US-2: the total starts at what the search result carried, before the facts answer overrides.
    var total by remember { mutableStateOf(screen.prefill?.total) }
    var counterparts by remember { mutableStateOf(emptyList<AddScreen.Counterpart>()) }
    var loading by remember { mutableStateOf(screen.prefill != null) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    /**
     * AC-60: the pick as `bestMatch` sees it — the prefill's names are what a counterpart has to
     * share, and the facts' ISBN is what a book answers by first.
     */
    var pickCandidate by remember { mutableStateOf<Candidate?>(null) }
    var facts by remember { mutableStateOf(CandidateFacts()) }

    /**
     * AC-60: one plugin's suggestions — searched by [ask] or by the owner's Change query, with
     * `bestMatch`'s answer pre-selected first. A failure lands on this row alone.
     */
    /** One counterpart row's state, replaced by [transform]'s answer. */
    fun upsert(plugin: TrackerId, transform: (AddScreen.Counterpart?) -> AddScreen.Counterpart) {
      val updated = transform(counterparts.firstOrNull { it.plugin == plugin })
      counterparts =
        (counterparts.filterNot { it.plugin == plugin } + listOfNotNull(updated)).sortedBy {
          it.plugin.ordinal
        }
    }

    suspend fun suggestOne(plugin: TrackerPlugin, asked: Kind, query: String) {
      upsert(plugin.id) { current ->
        current?.copy(query = query, searching = true, message = null)
          ?: AddScreen.Counterpart(
            plugin = plugin.id,
            query = query,
            candidates = emptyList(),
            selected = null,
            searching = true,
            message = null,
          )
      }
      val pick = pickCandidate
      when (val answer = setup.search(asked, plugin.id, query)) {
        is SearchOutcome.Found -> {
          val match = pick?.let { bestMatch(it, answer.candidates, asked, facts.isbn) }
          // AC-36: the best match is pre-selected *and* listed first, so the owner's confirm tap
          // is the only step left; the rest stay in the tracker's own order.
          val ordered =
            if (match == null) answer.candidates
            else listOf(match) + answer.candidates.filter { it.remoteId != match.remoteId }
          val rows = ordered.map { candidate ->
            candidate.row(plugin.id, selected = candidate.remoteId == match?.remoteId)
          }
          upsert(plugin.id) { current ->
            (current ?: AddScreen.Counterpart(plugin.id, query, emptyList(), null, false, null))
              .copy(candidates = rows, selected = match?.remoteId, searching = false)
          }
        }
        is SearchOutcome.Failed -> {
          upsert(plugin.id) { current ->
            (current ?: AddScreen.Counterpart(plugin.id, query, emptyList(), null, false, null))
              .copy(searching = false, message = answer.message)
          }
        }
      }
    }

    // AC-60: the sheet opens on the pick, hydrates what only its detail endpoint knows (a book's
    // ISBN and page count), and asks every other enabled, signed-in plugin for the kind at once.
    LaunchedEffect(screen.prefill) {
      val prefill = screen.prefill ?: return@LaunchedEffect
      val candidate =
        Candidate(
          remoteId = prefill.remoteId,
          title = prefill.title,
          alternateTitle = prefill.original,
          total = prefill.total,
        )
      pickCandidate = candidate
      picked =
        AddScreen.Row(
          tracker = prefill.tracker,
          remoteId = prefill.remoteId,
          // The header shows the pick's names native-first, the owner's title preference; the
          // candidate above keeps the raw name, which is what queryFor and matching read.
          title = prefill.names?.toTitles()?.display(fallback = prefill.title) ?: prefill.title,
          alternateTitle = prefill.original,
          coverUrl = prefill.coverUrl,
        )
      scope.launch {
        val known = setup.factsOf(prefill.tracker, prefill.remoteId)
        facts = known
        total = known.total ?: total
        val ask = setup.queryFor(prefill.tracker, candidate, known)
        val others =
          registry.enabled.first().filter {
            it.id != prefill.tracker && it.supports(prefill.kind) && tokens.token(it.id) != null
          }
        var outstanding = others.size
        for (plugin in others) {
          launch {
            suggestOne(plugin, prefill.kind, ask)
            outstanding -= 1
            if (outstanding == 0) loading = false
          }
        }
        if (outstanding == 0) loading = false
      }
    }

    /** AC-61: the one write — the pick plus every counterpart still holding a confirmation. */
    fun save(status: Status) {
      if (saving) return
      val pick = picked
      if (pick == null) {
        message = "Find a title in Global Search and tap a result to add it."
        return
      }
      scope.launch {
        saving = true
        message = null
        val picks = buildList {
          add(Pick(pick.tracker, pick.remoteId, pick.title))
          counterparts
            .filter { it.selected != null }
            .forEach { counterpart ->
              val candidate =
                counterpart.candidates.firstOrNull { it.remoteId == counterpart.selected }
              if (candidate != null) {
                add(Pick(counterpart.plugin, candidate.remoteId, candidate.title))
              }
            }
        }
        // US-2: Mark Finished is COMPLETED at total ?: 0; Add to Collection supplies no initial
        // progress, so a repeat add on an already-progressed work keeps its progress (AC-61),
        // and a fresh item still starts at the repository's zero.
        val initialProgress = if (status == Status.COMPLETED) total ?: 0 else null
        // AC-58: the pick's own cover and names travel with the write, so the item stores its
        // display data even when every counterpart is skipped and it stays 0-link.
        val item =
          setup.create(
            kind,
            picks,
            total,
            status,
            initialProgress,
            facts.isbn,
            coverUrl = pick.coverUrl,
            titles = screen.prefill?.names?.toTitles(),
          )
        // The write resumes this coroutine from Room's transaction executor; everything that
        // touches the composition's state or the navigator is hopped back onto the presenter's
        // own context first, so no snapshot write or navigation ever happens on that thread.
        withContext(context = scope.coroutineContext) {
          saving = false
          if (item == null) message = "Nothing to link yet." else navigator.pop()
        }
      }
    }

    val sink: (AddScreen.Event) -> Unit = sink@{ event ->
      when (event) {
        is AddScreen.Event.Confirm -> counterparts = counterparts.map { counterpart ->
            if (counterpart.plugin != event.plugin) counterpart
            else
              counterpart.copy(
                selected = event.remoteId,
                // The rows carry the highlight and the visible Confirm button (AddUi reads
                // `candidate.selected`), so they follow the confirmed id and the old
                // pre-selection lets go of both.
                candidates =
                  counterpart.candidates.map {
                    it.copy(selected = it.remoteId == event.remoteId)
                  },
              )
          }
        is AddScreen.Event.Skip -> counterparts = counterparts.filterNot {
            it.plugin == event.plugin
          }
        is AddScreen.Event.ChangeQuery -> counterparts = counterparts.map {
            if (it.plugin == event.plugin) it.copy(query = event.query) else it
          }
        is AddScreen.Event.SearchCounterpart -> {
          val prefill = screen.prefill ?: return@sink
          val counterpart = counterparts.firstOrNull { it.plugin == event.plugin } ?: return@sink
          val asked = counterpart.query.trim()
          if (asked.isEmpty()) return@sink
          scope.launch {
            // AC-60's Change: this plugin alone is asked again; the others' rows are untouched.
            suggestOne(registry.plugin(event.plugin) ?: return@launch, prefill.kind, asked)
          }
        }
        // The save runs as its own task on the presenter's scope: a state write made directly
        // inside the sink call does not surface as a recomposition in moleculeFlow's Immediate
        // mode, while one made from a launched task does.
        AddScreen.Event.AddToCollection -> scope.launch { save(Status.CURRENT) }
        // AC-61: Mark Finished is the completed save; the repository's own rule-4 drain never
        // lowers a tracker's progress, and completion at a known total stays rule 5's business.
        AddScreen.Event.MarkFinished -> scope.launch { save(Status.COMPLETED) }
        AddScreen.Event.Close -> navigator.pop()
      }
    }

    return AddScreen.State(
      kind = kind,
      picked = picked,
      total = total,
      counterparts = counterparts,
      loading = loading,
      saving = saving,
      message = message,
      eventSink = sink,
    )
  }
}

/**
 * AC-36's row: the name a tracker answered with — native first, the owner's title preference — and
 * the localized one beside it when it differs, [selected] marking the pre-selected best match.
 * `tracker` is which plugin the candidate came from, which is also the plugin a Confirm links.
 */
internal fun Candidate.row(tracker: TrackerId, selected: Boolean = false): AddScreen.Row {
  val headline = titles.display(fallback = title) ?: title
  val localized = titles.display(preferLocalized = true, fallback = alternateTitle)
  return AddScreen.Row(
    tracker = tracker,
    remoteId = remoteId,
    title = headline,
    alternateTitle = localized?.takeIf { it.isNotBlank() && it != headline },
    total = total,
    coverUrl = coverUrl,
    titles = titles.names(),
    selected = selected,
  )
}

/** AC-26's names, each once, in the order the trackers' fields are read. */
private fun com.azusachino.hako.core.model.Titles.names(): List<String> =
  listOfNotNull(original, romaji, english, localized).filter { it.isNotBlank() }.distinct()

/** AC-58: the pick's names as the item stores them, field for field. */
private fun AddScreen.Prefill.Names.toTitles(): com.azusachino.hako.core.model.Titles =
  com.azusachino.hako.core.model.Titles(original, localized, romaji, english)

/** AC-59 and AC-72: a kind's name as the screens show it. */
internal fun Kind.label(): String =
  when (this) {
    Kind.ANIME -> "Anime"
    Kind.MANGA -> "Manga"
    Kind.BOOK -> "Book"
  }
