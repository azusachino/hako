package com.azusachino.hako.item

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject

/**
 * A remote work's presenter: the description's subject read — one unauthenticated ask of the pick's
 * Bangumi subject through [SubjectSource], the session's answer drawn first ([SubjectSessionCache],
 * the same cache the item's page reads, so a work opened here and later tracked asks once) — and
 * the two answers the page offers: *Add to tracking*, which opens the [AddScreen] sheet pre-filled
 * with the tap's own pick, and back. Nothing here writes anything; the save stays AC-61's one-step
 * sheet.
 *
 * The [Navigator] is Circuit's, taken as an assisted parameter because it exists per screen.
 */
@AssistedInject
class WorkPresenter(
  @Assisted private val navigator: Navigator,
  @Assisted private val screen: WorkScreen,
  private val subjectSource: SubjectSource,
  private val subjectCache: SubjectSessionCache,
) : Presenter<WorkScreen.State> {
  @CircuitInject(WorkScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator, @Assisted screen: WorkScreen): WorkPresenter
  }

  @Composable
  override fun present(): WorkScreen.State {
    // docs/spec.md's subject display data, for a Bangumi work: the page's one read, kept with the
    // session. An AniList work is drawn from what its row carried — no subject to ask for.
    val bangumiId = screen.tracker.takeIf { it == TrackerId.BANGUMI }?.let { screen.remoteId }
    var subjectRead by remember { mutableStateOf<ItemScreen.Subject?>(null) }
    LaunchedEffect(bangumiId) {
      val remoteId = bangumiId ?: return@LaunchedEffect
      val cached = subjectCache.subject(remoteId)
      if (cached != null) {
        subjectRead = cached
        return@LaunchedEffect
      }
      when (val read = subjectSource.subject(remoteId)) {
        is TrackerResult.Failed -> Unit
        is TrackerResult.Ok -> {
          val drawn = read.value.drawn()
          subjectCache.put(remoteId, drawn)
          subjectRead = drawn
        }
      }
    }

    val pick = screen.pick
    return WorkScreen.State(
      title = screen.title,
      coverUrl = pick.coverUrl,
      // The names the page draws beside the title: the pick's own, native first, minus the
      // headline — the same rule the item's header reads its other titles by.
      otherNames =
        listOfNotNull(
            pick.names?.original,
            pick.names?.romaji,
            pick.names?.english,
            pick.names?.localized,
          )
          .map { it.trim() }
          .filter { it.isNotEmpty() && it != screen.title }
          .distinct(),
      kind = pick.kind,
      total = pick.total,
      subject = subjectRead,
      bangumiId = bangumiId,
      eventSink = { event ->
        when (event) {
          // The add flow a tap used to open directly, with the same pick.
          WorkScreen.Event.Add -> navigator.goTo(AddScreen(prefill = pick))
          WorkScreen.Event.Back -> navigator.pop()
        }
      },
    )
  }
}
