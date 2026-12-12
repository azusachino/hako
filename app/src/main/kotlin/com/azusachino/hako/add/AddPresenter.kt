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
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.launch

/**
 * AC-5 to AC-8's presenter. The [Navigator] and the [AddScreen] are Circuit's assisted parameters
 * (<https://zacsweers.github.io/metro/latest/circuit/#assisted-injection>), and every tracker call
 * goes through [ItemSetup], so the screen holds only what it shows.
 */
@AssistedInject
class AddPresenter(
  @Assisted private val navigator: Navigator,
  @Assisted private val screen: AddScreen,
  private val setup: ItemSetup,
) : Presenter<AddScreen.State> {
  @CircuitInject(AddScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator, @Assisted screen: AddScreen): AddPresenter
  }

  @Composable
  override fun present(): AddScreen.State {
    var kind by remember { mutableStateOf(Kind.ANIME) }
    var source by remember { mutableStateOf(TrackerId.BANGUMI) }
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf(emptyList<Candidate>()) }
    var picked by remember { mutableStateOf<Candidate?>(null) }
    var counterpart by remember { mutableStateOf<TrackerId?>(null) }
    var suggested by remember { mutableStateOf(emptyList<Candidate>()) }
    var best by remember { mutableStateOf<Candidate?>(null) }
    var links by remember { mutableStateOf(emptyList<Link>()) }
    var message by remember { mutableStateOf<String?>(null) }
    var total by remember { mutableStateOf<Int?>(null) }
    var facts by remember { mutableStateOf(CandidateFacts()) }
    val scope = rememberCoroutineScope()

    // AC-8: an existing item's links are what this screen is about when it names one.
    LaunchedEffect(screen.itemId) {
      val itemId = screen.itemId ?: return@LaunchedEffect
      val item = setup.item(itemId) ?: return@LaunchedEffect
      kind = item.kind
      source = setup.sourcesOf(item.kind).first()
      links = item.links
    }

    fun clearSearch() {
      found = emptyList()
      picked = null
      facts = CandidateFacts()
      counterpart = null
      suggested = emptyList()
      best = null
      message = null
    }

    /** AC-5 and AC-8: one search on [source], from the add journey or a link's re-search. */
    fun search(label: TrackerId, onFound: (List<Candidate>) -> Unit) {
      scope.launch {
        message = null
        when (val answer = setup.search(kind, label, query)) {
          is SearchOutcome.Found -> onFound(answer.candidates)
          is SearchOutcome.Failed -> {
            onFound(emptyList())
            message = answer.message
          }
        }
      }
    }

    /**
     * AC-6 and AC-7: after a pick, read the facts only its detail endpoint knows, then ask the
     * other side of the kind. A book's ISBN wins as the query; otherwise it is the pick's original
     * name. AC-36: the one candidate [bestMatch] chooses is pre-selected and listed first, so the
     * owner's confirm tap is the only step left.
     */
    fun suggest(candidate: Candidate) {
      val other = setup.counterpartOf(kind, source)
      if (other == null) {
        counterpart = null
        return
      }
      scope.launch {
        val known = setup.factsOf(source, candidate.remoteId)
        facts = known
        total = known.total ?: candidate.total
        val asked = setup.queryFor(source, candidate, known)
        counterpart = other
        query = asked
        when (val answer = setup.search(kind, other, asked)) {
          is SearchOutcome.Found -> {
            val match = bestMatch(candidate, answer.candidates, kind, known.isbn)
            best = match
            suggested =
              if (match == null) answer.candidates
              else listOf(match) + answer.candidates.filter { it.remoteId != match.remoteId }
          }
          is SearchOutcome.Failed -> {
            best = null
            suggested = emptyList()
            message = answer.message
          }
        }
      }
    }

    // AC-34: a search result arrives as a pick already made, so this journey skips the search the
    // owner just ran in the other tab and goes straight to the step a pick inside it leads to.
    LaunchedEffect(screen.prefill) {
      val prefill = screen.prefill ?: return@LaunchedEffect
      if (screen.editing || !prefill.kind.allows(prefill.tracker)) return@LaunchedEffect
      kind = prefill.kind
      source = prefill.tracker
      query = prefill.title
      val candidate = Candidate(remoteId = prefill.remoteId, title = prefill.title)
      picked = candidate
      suggest(candidate)
    }

    /** Everything the owner confirmed, the source pick first, so its status is the item's. */
    fun create(extra: Candidate?) {
      scope.launch {
        message = null
        val picks = buildList {
          picked?.let { add(Pick(source, it.remoteId, it.title)) }
          extra?.let { add(Pick(counterpart ?: source, it.remoteId, it.title)) }
        }
        val item = setup.create(kind, picks, total)
        if (item == null) message = "Nothing to link yet." else navigator.pop()
      }
    }

    fun refresh(item: Item?) {
      if (item != null) links = item.links
    }

    val sink: (AddScreen.Event) -> Unit = sink@{ event ->
      when (event) {
        is AddScreen.Event.ChooseKind -> {
          kind = event.kind
          source = setup.sourcesOf(event.kind).first()
          clearSearch()
        }
        is AddScreen.Event.ChooseSource -> {
          source = event.tracker
          clearSearch()
        }
        is AddScreen.Event.ChangeQuery -> {
          query = event.query
          message = null
        }
        AddScreen.Event.Search -> search(source) { found = it }
        is AddScreen.Event.Pick -> {
          val candidate = found.firstOrNull { it.remoteId == event.remoteId } ?: return@sink
          picked = candidate
          if (screen.editing) {
            val itemId = screen.itemId ?: return@sink
            scope.launch {
              refresh(setup.relink(itemId, Pick(source, candidate.remoteId, candidate.title)))
              message = "Linked ${candidate.title} on ${source.label()}."
            }
          } else {
            suggest(candidate)
          }
        }
        is AddScreen.Event.Confirm -> {
          val candidate = suggested.firstOrNull { it.remoteId == event.remoteId } ?: return@sink
          create(candidate)
        }
        AddScreen.Event.Skip -> create(null)
        is AddScreen.Event.ReSearch -> {
          source = event.tracker
          clearSearch()
        }
        is AddScreen.Event.RemoveLink ->
          scope.launch {
            val itemId = screen.itemId ?: return@launch
            refresh(setup.unlink(itemId, event.tracker))
            // Rule 11: nothing was written to the tracker, and the message says so.
            message = "Removed the ${event.tracker.label()} link; the tracker was not changed."
          }
        is AddScreen.Event.SetOffset ->
          scope.launch {
            val itemId = screen.itemId ?: return@launch
            refresh(setup.offset(itemId, event.tracker, event.offset))
          }
        AddScreen.Event.Back -> navigator.pop()
      }
    }

    return AddScreen.State(
      kind = kind,
      sources = setup.sourcesOf(kind),
      source = source,
      query = query,
      candidates = found.map { it.row(source) },
      picked = picked?.row(source),
      counterpart = counterpart,
      suggestions =
        suggested.map { it.row(counterpart ?: source, selected = it.remoteId == best?.remoteId) },
      links = links.map { it.row(kind) },
      message = message,
      eventSink = sink,
    )
  }
}

/**
 * AC-5's row: the Chinese name and, beside it, the original one. `tracker` is which tracker the
 * candidate came from, which is also the tracker that answers a pick's re-search. [selected] marks
 * AC-36's pre-selected best match.
 */
internal fun Candidate.row(tracker: TrackerId, selected: Boolean = false): AddScreen.Row =
  AddScreen.Row(
    tracker = tracker,
    remoteId = remoteId,
    title = title,
    alternateTitle = alternateTitle,
    total = total,
    coverUrl = coverUrl,
    titles = titles.names(),
    selected = selected,
  )

/** AC-26's names, each once, in the order the trackers' fields are read. */
private fun Titles.names(): List<String> =
  listOfNotNull(original, romaji, english, localized).filter { it.isNotBlank() }.distinct()

/**
 * AC-8: an anime link's episode offset is the one offset the spec makes editable; the progress
 * mapping is the only place an offset means anything.
 */
internal fun Link.row(kind: Kind): AddScreen.LinkRow =
  AddScreen.LinkRow(
    tracker = tracker,
    remoteId = remoteId,
    offset = offset,
    editableOffset = kind == Kind.ANIME,
    missing = missing,
  )
