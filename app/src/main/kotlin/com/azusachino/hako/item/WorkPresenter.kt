package com.azusachino.hako.item

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.azusachino.hako.add.AddSheetPresenter
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.Library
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
 * the two answers the page offers. *Add to tracking* opens the add sheet hosted over this very page
 * ([AddSheetPresenter]; the owner's round-2 review: the pushed sheet drew a blank screen over the
 * work), and the library decides what the page *is*: once an item links this tracker + remote id —
 * the sheet's own save did, or a pull landed the link — the page becomes that item's page, no
 * leaving and re-entering (the owner's round-2 review). Nothing here writes anything itself; the
 * save stays AC-61's one-step sheet.
 *
 * The [Navigator] is Circuit's, taken as an assisted parameter because it exists per screen.
 */
@AssistedInject
class WorkPresenter(
  @Assisted private val navigator: Navigator,
  @Assisted private val screen: WorkScreen,
  private val repository: HakoRepository,
  private val subjectSource: SubjectSource,
  private val subjectCache: SubjectSessionCache,
  private val addSheet: AddSheetPresenter,
) : Presenter<WorkScreen.State> {
  @CircuitInject(WorkScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator, @Assisted screen: WorkScreen): WorkPresenter
  }

  @Composable
  override fun present(): WorkScreen.State {
    // The add sheet is this page's own state: opened by the tap, closed by the host's onDone —
    // the save's success and the scrim's tap alike — never a pushed screen.
    var addOpen by remember { mutableStateOf(false) }

    // What the library makes this page: while no item links this tracker + remote id it is the
    // work's own page; the first emission that links one — the sheet's save, most often — turns
    // it into that item's page in place.
    val library by produceState<Library?>(null) { repository.library().collect { value = it } }
    val owned =
      library?.items?.firstOrNull { item ->
        item.links.any { it.tracker == screen.tracker && it.remoteId == screen.remoteId }
      }
    LaunchedEffect(owned?.id) {
      val itemId = owned?.id ?: return@LaunchedEffect
      // In one move: this screen comes off the stack and the item's page takes its place, so
      // back from it lands where the tap started.
      navigator.pop()
      navigator.goTo(ItemScreen(itemId))
    }

    // docs/spec.md's subject display data, for a Bangumi work: the page's one read, kept with the
    // session. An AniList work is drawn from what its row carried — no subject to ask for.
    val bangumiId = screen.tracker.takeIf { it == TrackerId.BANGUMI }?.let { screen.remoteId }
    var subjectRead by remember { mutableStateOf<ItemScreen.Subject?>(null) }
    LaunchedEffect(bangumiId) {
      val remoteId = bangumiId ?: return@LaunchedEffect
      val cached = subjectCache.subject(TrackerId.BANGUMI, remoteId)
      if (cached != null) {
        subjectRead = cached
        return@LaunchedEffect
      }
      when (val read = subjectSource.subject(TrackerId.BANGUMI, remoteId)) {
        is TrackerResult.Failed -> Unit
        is TrackerResult.Ok -> {
          val drawn = read.value.drawn(TrackerId.BANGUMI)
          subjectCache.put(TrackerId.BANGUMI, remoteId, drawn)
          subjectRead = drawn
        }
      }
    }

    // The sheet hosts only while the page is still the work's: the save that makes an item own
    // this work navigates away and takes the closed sheet with it.
    val add =
      if (addOpen && owned == null) addSheet.present(screen.pick, onDone = { addOpen = false })
      else null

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
      add = add,
      eventSink = { event ->
        when (event) {
          // The add sheet, hosted over this page with the same pick.
          WorkScreen.Event.Add -> addOpen = true
          WorkScreen.Event.Back -> navigator.pop()
        }
      },
    )
  }
}
