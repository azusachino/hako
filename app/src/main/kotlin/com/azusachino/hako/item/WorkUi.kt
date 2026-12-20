package com.azusachino.hako.item

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * A remote work's page: the shared [DetailPage] drawn from what the tapped row carried — the
 * header, the subject description when Bangumi answered, the episode count — and the one *Add to
 * tracking* action, whose tap opens the add flow pre-filled with the tap's own pick. Status and the
 * episode ticks are the item page's; nothing here applies until the work is tracked.
 */
@CircuitInject(WorkScreen::class, AppScope::class)
@Inject
class WorkUi : Ui<WorkScreen.State> {
  @Composable
  override fun Content(state: WorkScreen.State, modifier: Modifier) {
    DetailPage(
      DetailPageModel(
        // The page's own data arrives with the tap — the row carried it — so the page is settled
        // from its first frame; only the subject read streams in behind it.
        loaded = true,
        gone = false,
        title = state.title,
        coverUrl = state.coverUrl,
        otherNames = state.otherNames,
        kind = state.kind,
        total = state.total,
        subject = state.subject,
        bangumiId = state.bangumiId,
        onBack = { state.eventSink(WorkScreen.Event.Back) },
        item = null,
        remote = RemotePage(onAdd = { state.eventSink(WorkScreen.Event.Add) }),
      ),
      modifier,
    )
  }
}
