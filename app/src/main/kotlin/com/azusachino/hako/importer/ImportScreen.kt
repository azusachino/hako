package com.azusachino.hako.importer

import com.azusachino.hako.core.model.TrackerId
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-19 to AC-21 from the screen's side: while [State.reading] is true the run is in progress and
 * shows `done / total`; afterwards [State.suggestions] are the counterparts the owner may confirm.
 * AC-36: the rows the import matched are ticked already, an unmatched row is not, and nothing is
 * linked until [Event.Confirm].
 *
 * AC-50 gives the import two sources, so it is two screens and not one: each names the collection
 * its run reads, and the pair is the same code with a different [State.source]. This one reads
 * Bangumi's collection and offers AniList counterparts, which is the run AC-19 describes.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object ImportScreen : Screen {
  data class State(
    /** AC-50: the tracker whose collection this run reads — Bangumi or AniList. */
    val source: TrackerId,
    /** AC-20: the tracker whose entries the rows offer as the match — the other of the pair. */
    val counterpart: TrackerId,
    val reading: Boolean,
    val done: Int,
    val total: Int,
    val created: Int,
    val suggestions: List<Row>,
    val message: String?,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  /** AC-20: one imported item and the candidate offered for it. */
  data class Row(
    val itemId: String,
    val title: String,
    val candidateTitle: String,
    /** AC-26 and AC-36: the candidate's cover, so the row shows what it would link. */
    val coverUrl: String? = null,
    val selected: Boolean,
  )

  sealed interface Event : CircuitUiEvent {
    data class Toggle(val itemId: String) : Event

    data object SelectAll : Event

    data object SelectNone : Event

    /** AC-20: link the selected suggestions, and only those. */
    data object Confirm : Event

    data object Back : Event
  }
}

/**
 * AC-50: the same import, reading AniList's collection and offering Bangumi counterparts, so an
 * AniList sign-in's *Bring in your N titles from AniList?* brings in the collection it counted.
 * Both screens carry [ImportScreen.State], because the run, its progress and its confirm step are
 * the same work on a different source.
 */
@CircuitSerializable(AppScope::class) @Serializable data object AniListImportScreen : Screen
