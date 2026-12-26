package com.azusachino.hako.item

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-63's Detail page: the item's own [DetailPage] — the shared Mihon-fashion screen — with the
 * item's numbers, controls and sections mapped onto it. The page hosts the `Tracking` sheet (the
 * button's tap opens it there) and rule 4's *correct progress* dialog; the status menu and the
 * episode taps answer through [ItemScreen.Event].
 */
@CircuitInject(ItemScreen::class, AppScope::class)
@Inject
class ItemUi : Ui<ItemScreen.State> {
  @Composable
  override fun Content(state: ItemScreen.State, modifier: Modifier) {
    DetailPage(
      DetailPageModel(
        loaded = state.loaded,
        gone = state.gone,
        title = state.title,
        coverUrl = state.coverUrl,
        otherNames = state.otherTitles,
        kind = state.kind,
        total = state.total,
        subject = state.subject,
        bangumiId = state.bangumiId,
        onBack = { state.eventSink(ItemScreen.Event.Back) },
        item =
          ItemPage(
            status = state.status,
            progress = state.progress,
            trackers = state.trackers.size,
            related = state.related,
            activity = state.activity,
            tracking = state.tracking,
            correcting = state.correcting,
            merged = state.merged,
            eventSink = state.eventSink,
          ),
        remote = null,
      ),
      modifier,
    )
  }
}
