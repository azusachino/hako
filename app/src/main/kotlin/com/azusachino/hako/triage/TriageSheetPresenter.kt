package com.azusachino.hako.triage

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import com.azusachino.hako.add.bestMatch
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.InboxEntry
import com.azusachino.hako.data.Library
import com.slack.circuit.runtime.presenter.Presenter
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * AC-69's triage state: the open inbox entries read through [HakoRepository.inbox] — the DAO's
 * query already leaves the ignored ones out — each carrying the `Link to…` targets US-5 names: the
 * owner's same-kind items with a free slot for the entry's plugin, best match first ([bestMatch]'s
 * pick leads, the rest read A to Z). The three answers go through the repository's
 * `linkInboxEntry`, `newItemFromInbox` and `ignoreInboxEntry`, which remove the entry from the open
 * list as each one answers it. Home hosts this presenter while its banner is answered.
 */
class TriageSheetPresenter(private val repository: HakoRepository) : Presenter<TriageSheet.State> {
  @Composable
  override fun present(): TriageSheet.State {
    val read by
      combine(repository.inbox(), repository.library()) { inbox, library -> inbox to library }
        .collectAsState(emptyList<InboxEntry>() to Library())
    val scope = rememberCoroutineScope()
    val (inbox, library) = read

    return TriageSheet.State(
      entries = inbox.map { entry -> entry.row(library) },
      eventSink = { event ->
        scope.launch {
          when (event) {
            is TriageSheet.Event.Link ->
              repository.linkInboxEntry(event.tracker, event.remoteId, event.itemId)
            is TriageSheet.Event.Add -> repository.newItemFromInbox(event.tracker, event.remoteId)
            is TriageSheet.Event.Ignore ->
              repository.ignoreInboxEntry(event.tracker, event.remoteId)
          }
        }
      },
    )
  }
}

/** AC-69: one open entry and its link targets, best match first, the rest A to Z. */
private fun InboxEntry.row(library: Library): TriageSheet.Entry {
  // The owner's same-kind items with a free slot for this entry's plugin — US-5's candidates.
  val candidates = library.items.filter { it.kind == kind && it.link(tracker) == null }
  val suggested =
    bestMatch(
      picked = Candidate(remoteId = remoteId, title = label),
      candidates =
        candidates.map { item ->
          Candidate(
            remoteId = item.id,
            title = library.title(item.id),
            titles = item.titles,
            isbn = item.isbn,
          )
        },
      kind = kind,
    )
  val targets =
    candidates
      .map {
        TriageSheet.Target(it.id, library.title(it.id), suggested = it.id == suggested?.remoteId)
      }
      .sortedWith(
        compareByDescending<TriageSheet.Target> { it.suggested }.thenBy { it.title.lowercase() },
      )
  // The entry's own names native-first — the owner's title preference; the pulled title answers
  // when the pull carried no names at all. Matching still reads the pulled name (bestMatch above).
  val display = titles?.display(fallback = label) ?: label
  return TriageSheet.Entry(
    tracker = tracker,
    remoteId = remoteId,
    title = display,
    // AC-69: the cover and names the pull stored with the row, read back through the read model.
    coverUrl = coverUrl,
    titles = titles ?: Titles(),
    kind = kind,
    status = status,
    progress = progress,
    targets = targets,
  )
}
