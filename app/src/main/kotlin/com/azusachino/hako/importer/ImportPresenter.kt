package com.azusachino.hako.importer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.accounts.label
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
 * AC-19 to AC-21: starts one [ImportJob] run when the screen opens, shows its progress, and links
 * only the suggestions the owner leaves selected. AC-36's pre-selection comes from the job: a
 * matched row is ticked from the start, an unmatched one is not. Nothing is linked before
 * [ImportScreen.Event.Confirm], which is why the suggestion rows carry the candidate rather than a
 * link that already exists.
 *
 * AC-50: the run reads the collection the screen names, so this presenter reads Bangumi's and
 * [AniListImportPresenter] reads AniList's; everything else is [importState], one implementation
 * with the source passed in.
 *
 * Source: Circuit's presenter/tests and Metro's assisted injection,
 * <https://slackhq.github.io/circuit/> and <https://zacsweers.github.io/metro/latest/circuit/>.
 */
@AssistedInject
class ImportPresenter(
  @Assisted private val navigator: Navigator,
  private val job: ImportJob,
) : Presenter<ImportScreen.State> {
  @CircuitInject(ImportScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): ImportPresenter
  }

  @Composable
  override fun present(): ImportScreen.State =
    importState(TrackerId.BANGUMI, TrackerId.ANILIST, job, navigator)
}

/** AC-50: the offer's AniList answer — AniList's own collection, with Bangumi counterparts. */
@AssistedInject
class AniListImportPresenter(
  @Assisted private val navigator: Navigator,
  private val job: ImportJob,
) : Presenter<ImportScreen.State> {
  @CircuitInject(AniListImportScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): AniListImportPresenter
  }

  @Composable
  override fun present(): ImportScreen.State =
    importState(TrackerId.ANILIST, TrackerId.BANGUMI, job, navigator)
}

/**
 * One import screen's state, for whichever screen opened it: [source] is the collection the run
 * reads and [counterpart] the tracker its rows offer as the match.
 */
@Composable
private fun importState(
  source: TrackerId,
  counterpart: TrackerId,
  job: ImportJob,
  navigator: Navigator,
): ImportScreen.State {
  var reading by remember { mutableStateOf(true) }
  var done by remember { mutableStateOf(0) }
  var total by remember { mutableStateOf(0) }
  var imported by remember { mutableStateOf<List<ImportedItem>>(emptyList()) }
  var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
  var message by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()

  LaunchedEffect(Unit) {
    val result =
      job.run(source) { read, all ->
        done = read
        total = all
      }
    reading = false
    imported = result.created
    // AC-36: only what the import matched starts ticked; an unmatched row waits for the owner.
    selected =
      result.created.filter { it.matched && it.suggestion != null }.map { it.itemId }.toSet()
    message = result.message
  }

  return ImportScreen.State(
    source = source,
    counterpart = counterpart,
    reading = reading,
    done = done,
    total = total,
    created = imported.size,
    suggestions =
      imported.mapNotNull { item ->
        item.suggestion?.let { candidate ->
          ImportScreen.Row(
            itemId = item.itemId,
            title = item.title,
            candidateTitle = candidate.title,
            coverUrl = candidate.coverUrl,
            selected = item.itemId in selected,
          )
        }
      },
    message = message,
    eventSink = { event ->
      when (event) {
        is ImportScreen.Event.Toggle ->
          selected =
            if (event.itemId in selected) selected - event.itemId else selected + event.itemId
        ImportScreen.Event.SelectAll ->
          selected = imported.filter { it.suggestion != null }.map { it.itemId }.toSet()
        ImportScreen.Event.SelectNone -> selected = emptySet()
        ImportScreen.Event.Confirm -> {
          val picked =
            imported
              .filter { it.itemId in selected }
              .mapNotNull { item -> item.suggestion?.let { item.itemId to it } }
          imported = imported.map { it.copy(suggestion = null) }
          selected = emptySet()
          message = "Linking ${picked.size}…"
          scope.launch {
            val linked = job.confirm(picked, counterpart)
            message =
              when {
                linked == 0 -> "No suggestion was linked."
                else ->
                  "Linked $linked title${if (linked == 1) "" else "s"} to ${counterpart.label()}."
              }
          }
        }
        ImportScreen.Event.Back -> navigator.pop()
      }
    },
  )
}
