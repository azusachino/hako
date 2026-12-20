package com.azusachino.hako.item

import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.core.model.Kind
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * A remote work's detail page (owner request 2026-12-20: "why not display a detail page for the
 * work? then add to tracking features"): a work tapped in Explore or Global Search that the
 * collection does not already link lands here — the shared Mihon-fashion [DetailPage] drawn from
 * what the tapped row carried, with docs/spec.md's subject description for a Bangumi work — and its
 * one action, *Add to tracking*, opens the [AddScreen] sheet pre-filled with [pick]: exactly the
 * flow the tap opened directly before this page existed. Status and the episode ticks belong to a
 * work already in the collection, so they do not apply here.
 *
 * [title] is the headline — the native name first, the owner's title preference, exactly what the
 * tapped row drew — while [pick] keeps the tracker's own name the add flow records (AC-9).
 */
@CircuitSerializable(AppScope::class)
@Serializable
data class WorkScreen(
  /** The tracker the tapped row came from; its subject is the one a Bangumi pick asks for. */
  val tracker: com.azusachino.hako.core.model.TrackerId,
  val remoteId: String,
  val title: String,
  /** The add flow's pick, carried whole: the tap hands this page what it handed the sheet. */
  val pick: AddScreen.Prefill,
) : Screen {
  data class State(
    val title: String,
    val coverUrl: String?,
    /** Every other name the pick carried, native first, each one once. */
    val otherNames: List<String>,
    val kind: Kind,
    /** The episode count the row carried, before the subject's own answer. */
    val total: Int?,
    /** docs/spec.md's subject display data; a Bangumi work only, `null` until it lands. */
    val subject: ItemScreen.Subject? = null,
    val bangumiId: String? = null,
    /**
     * The add sheet while it is open over this page (the owner's round-2 review: the pushed sheet
     * drew a blank screen over the work) — `null` closed, so the page stays the one thing drawn.
     */
    val add: AddScreen.State? = null,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  sealed interface Event : CircuitUiEvent {
    /** *Add to tracking*: the add flow, pre-filled with this work. */
    data object Add : Event

    data object Back : Event
  }
}
