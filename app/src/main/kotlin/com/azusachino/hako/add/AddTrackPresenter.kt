package com.azusachino.hako.add

import androidx.compose.runtime.Composable
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject

/**
 * AC-60 and AC-61's presenter behind the pushed [AddScreen]: the sheet state itself lives in
 * [AddSheetPresenter] — the machine the work's own page hosts over itself too — and this screen is
 * one host of it, [Navigator.pop] being what closing the sheet means here.
 *
 * The [Navigator] and the [AddScreen] are Circuit's assisted parameters
 * (<https://zacsweers.github.io/metro/latest/circuit/#assisted-injection>).
 */
@AssistedInject
class AddTrackPresenter(
  @Assisted private val navigator: Navigator,
  @Assisted private val screen: AddScreen,
  private val sheet: AddSheetPresenter,
) : Presenter<AddScreen.State> {
  @CircuitInject(AddScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator, @Assisted screen: AddScreen): AddTrackPresenter
  }

  @Composable
  override fun present(): AddScreen.State =
    sheet.present(screen.prefill, onDone = { navigator.pop() })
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
    format = format,
    year = year,
  )
}

/**
 * What tells this result from another of the same name: `TV · 2024 · 12 episodes`. It always starts
 * with a type, the item's own [kind] when the tracker names no form. A manga's count is left out: a
 * tracker answers it in chapters or in volumes and does not say which.
 */
internal fun AddScreen.Row.details(kind: Kind): String {
  val length = total?.let {
    when (kind) {
      Kind.ANIME -> if (it == 1) "1 episode" else "$it episodes"
      Kind.MANGA -> null
      Kind.BOOK -> "$it pages"
    }
  }
  return listOfNotNull(format ?: kind.label(), year?.toString(), length).joinToString(" · ")
}

/** AC-26's names, each once, in the order the trackers' fields are read. */
private fun com.azusachino.hako.core.model.Titles.names(): List<String> =
  listOfNotNull(original, romaji, english, localized).filter { it.isNotBlank() }.distinct()

/** AC-58: the pick's names as the item stores them, field for field. */
internal fun AddScreen.Prefill.Names.toTitles(): com.azusachino.hako.core.model.Titles =
  com.azusachino.hako.core.model.Titles(original, localized, romaji, english)

/** AC-59 and AC-72: a kind's name as the screens show it. */
internal fun Kind.label(): String =
  when (this) {
    Kind.ANIME -> "Anime"
    Kind.MANGA -> "Manga"
    Kind.BOOK -> "Book"
  }
