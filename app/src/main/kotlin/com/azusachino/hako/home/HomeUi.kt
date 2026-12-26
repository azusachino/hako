package com.azusachino.hako.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.shell.LocalCoverTransition
import com.azusachino.hako.triage.TriageSheet
import com.azusachino.hako.ui.CoverImage
import com.azusachino.hako.ui.components.TonalCard
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

/**
 * AC-62's desk: the shell's flat top bar titles the tab, and between banner and cards this screen
 * draws one tonal card per work to continue with its cover, the tappable progress label that opens
 * the keypad sheet, and the snackbar whose `Undo` unlogs (rule 13). AC-69's triage banner sits atop
 * the list only while pulled entries wait, and its `Review` opens the [TriageSheet] over the desk.
 * AC-38's pull-to-refresh wraps it all, over the same one-shot pull the app start asks for (AC-14).
 */
@CircuitInject(HomeScreen::class, AppScope::class)
@Inject
class HomeUi : Ui<HomeScreen.State> {
  @Composable
  override fun Content(state: HomeScreen.State, modifier: Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    // The keypad sheet and the triage sheet are this visit's view state: which card is being
    // edited, the digits typed so far, whether the triage sheet is up.
    var keypadFor by rememberSaveable { mutableStateOf<String?>(null) }
    var keypadEntry by rememberSaveable { mutableStateOf("") }
    var triageOpen by rememberSaveable { mutableStateOf(false) }

    // Every entry answered closes the sheet; the banner goes with the next read of the inbox.
    LaunchedEffect(state.triage?.entries?.isEmpty()) {
      if (triageOpen && state.triage?.entries?.isEmpty() != false) triageOpen = false
    }

    // AC-85: recompute today's weekday when Home returns to the foreground after a pause, so
    // crossing midnight updates the "Airs today" mark without restarting the app.
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentEventSink by rememberUpdatedState(state.eventSink)
    DisposableEffect(lifecycleOwner) {
      var paused = false
      val observer = LifecycleEventObserver { _, event ->
        when (event) {
          Lifecycle.Event.ON_PAUSE -> paused = true
          Lifecycle.Event.ON_RESUME -> {
            if (paused) {
              paused = false
              currentEventSink(HomeScreen.Event.Resumed)
            }
          }
          else -> {}
        }
      }
      lifecycleOwner.lifecycle.addObserver(observer)
      onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
      modifier = modifier.fillMaxSize(),
      contentWindowInsets = WindowInsets(0, 0, 0, 0),
      snackbarHost = { SnackbarHost(snackbar) },
    ) { innerPadding ->
      Box(Modifier.fillMaxSize().padding(innerPadding)) {
        Column(Modifier.fillMaxSize()) {
          if (state.inboxCount > 0) {
            val entries = if (state.inboxCount == 1) "entry needs" else "entries need"
            ReviewBanner(
              "${state.inboxCount} remote $entries review",
              tag = "home.triageBanner",
              onReview = { triageOpen = true },
            )
          }
          if (state.duplicateCount > 0) {
            val works = if (state.duplicateCount == 1) "work is" else "works are"
            ReviewBanner(
              "${state.duplicateCount} $works in hako twice",
              tag = "home.duplicatesBanner",
              onReview = { state.eventSink(HomeScreen.Event.OpenDuplicates) },
            )
          }
          if (state.finishedCount > 0) {
            val works = if (state.finishedCount == 1) "work looks" else "works look"
            ReviewBanner(
              "${state.finishedCount} $works finished",
              tag = "home.finishedBanner",
              onReview = { state.eventSink(HomeScreen.Event.OpenFinished) },
            )
          }
          PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = { state.eventSink(HomeScreen.Event.Refresh) },
            modifier = Modifier.weight(1f).fillMaxWidth(),
          ) {
            when {
              // Before the library's first emission the desk is unknown, not empty: drawing
              // nothing keeps a read still waiting behind a pull from reading as "Nothing in
              // progress" (the pullstall report of 2026-12-20).
              !state.loaded -> {}
              state.cards.isEmpty() -> EmptyDesk(state)
              else ->
                DeskList(
                  state,
                  snackbar,
                  scope,
                  onKeypad = { id ->
                    keypadFor = id
                    keypadEntry = ""
                  },
                )
            }
          }
        }
        if (triageOpen) {
          state.triage?.let { sheet ->
            TriageSheet(sheet, onDismiss = { triageOpen = false })
          }
        }
        state.cards
          .firstOrNull { it.id == keypadFor }
          ?.let { card ->
            KeypadSheet(
              card = card,
              entry = keypadEntry,
              onDigit = { if (keypadEntry.length < 6) keypadEntry += it },
              onBackspace = { keypadEntry = keypadEntry.dropLast(1) },
              onSet = {
                keypadFor = null
                keypadEntry
                  .toIntOrNull()
                  ?.takeIf { it > 0 }
                  ?.let { page ->
                    state.eventSink(HomeScreen.Event.SetPage(card.id, page))
                    showUndoable(snackbar, scope, "Logged ${card.kind.unit()} $page", card) {
                      state.eventSink
                    }
                  }
              },
              onDismiss = { keypadFor = null },
            )
          }
      }
    }
  }
}

/** US-1: the cards themselves, one tonal row per work, in the presenter's order. */
@Composable
private fun DeskList(
  state: HomeScreen.State,
  snackbar: SnackbarHostState,
  scope: kotlinx.coroutines.CoroutineScope,
  onKeypad: (String) -> Unit,
) {
  val coverTransition = LocalCoverTransition.current
  val list = rememberLazyListState()
  // The calendar answers after the first draw and moves today's anime up. A keyed list would hold
  // on to the card that was first and leave them out of sight above it, so a desk at its top stays
  // there.
  SideEffect {
    if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) {
      list.requestScrollToItem(0)
    }
  }
  LazyColumn(
    state = list,
    modifier = Modifier.fillMaxSize().testTag("home.list"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    items(state.cards, key = { it.id }) { card ->
      val coverKey = "home:${card.id}"
      DeskCard(
        card = card,
        coverKey = coverKey,
        onOpen = {
          coverTransition?.arm(coverKey)
          state.eventSink(HomeScreen.Event.OpenItem(card.id))
        },
        onKeypad = { onKeypad(card.id) },
      )
    }
  }
}

/** AC-62: one Kazumi tonal card — cover, title, unit line, thin progress bar, its number. */
@Composable
private fun DeskCard(
  card: HomeScreen.Card,
  coverKey: String,
  onOpen: () -> Unit,
  onKeypad: () -> Unit,
) {
  TonalCard(modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
    Row(
      modifier = Modifier.padding(12.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (!card.coverUrl.isNullOrBlank()) {
        CoverImage(
          card.coverUrl,
          card.title,
          modifier = Modifier.size(80.dp, 120.dp),
          sharedCoverKey = coverKey,
        )
      }
      Column(modifier = Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            card.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.W700,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          if (card.needsAttention) {
            Spacer(Modifier.width(8.dp))
            Box(
              modifier =
                Modifier.size(8.dp)
                  .background(MaterialTheme.colorScheme.error, CircleShape)
                  .testTag(AttentionDotTag)
                  .semantics { contentDescription = "waiting to sync" },
            )
          }
        }
        val unitText =
          if (card.airingToday) {
            val accent = MaterialTheme.colorScheme.primary
            buildAnnotatedString {
              append(card.kind.unit())
              append(" · ")
              withStyle(SpanStyle(color = accent, fontWeight = FontWeight.W600)) {
                append(AIRS_TODAY_LABEL)
              }
            }
          } else {
            AnnotatedString(card.kind.unit())
          }
        Text(
          unitText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        card.total?.let { total ->
          LinearProgressIndicator(
            progress = { (card.progress.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(4.dp),
          )
        }
        Row(
          verticalAlignment = Alignment.CenterVertically,
        ) {
          // AC-62: the progress label is the keypad sheet's own door.
          Text(
            card.progressLabel,
            style = MaterialTheme.typography.bodyMedium,
            modifier =
              Modifier.clickable(onClick = onKeypad)
                .testTag("home.progress")
                // The one log control on the card, so its touch target is a full one.
                .padding(vertical = 12.dp)
                .padding(end = 24.dp),
          )
        }
      }
    }
  }
}

/** AC-69: the banner, only while the open inbox count is above zero — `Review` opens the sheet. */
@Composable
private fun ReviewBanner(text: String, tag: String, onReview: () -> Unit) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = Modifier.fillMaxWidth().testTag(tag),
  ) {
    Row(
      modifier = Modifier.padding(start = 16.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.weight(1f).padding(vertical = 12.dp),
      )
      TextButton(onClick = onReview) { Text("Review") }
    }
  }
}

/**
 * US-1: an empty desk still says where to go — *Search to Add* and *Browse Collection*, which
 * switch to the Explore and Collection tabs — and, with the whole app, carries no import control: a
 * collection is brought in from the Settings tab → Trackers.
 */
@Composable
private fun EmptyDesk(state: HomeScreen.State) {
  Column(
    modifier = Modifier.fillMaxSize().padding(16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
  ) {
    val waiting = state.unstartedCount
    Text(
      if (waiting > 0) "Nothing started yet" else "Nothing in progress",
      style = MaterialTheme.typography.bodyLarge,
    )
    Text(
      when (waiting) {
        0 -> "Titles you are reading or watching sit here"
        1 -> "1 current title is in your collection. It shows here once you log progress."
        else ->
          "$waiting current titles are in your collection. They show here once you log progress."
      },
      textAlign = TextAlign.Center,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(
      onClick = { state.eventSink(HomeScreen.Event.OpenSearch) },
    ) {
      Text("Search to Add")
    }
    OutlinedButton(
      onClick = { state.eventSink(HomeScreen.Event.OpenCollection) },
    ) {
      Text("Browse Collection")
    }
  }
}

/**
 * AC-62's keypad sheet: the same scrim-and-surface modal the [TriageSheet] draws, with a compact
 * numeric pad — digits, backspace, `Set` — for an exact page (or episode, or chapter) on the card
 * whose progress label opened it.
 */
@Composable
private fun KeypadSheet(
  card: HomeScreen.Card,
  entry: String,
  onDigit: (String) -> Unit,
  onBackspace: () -> Unit,
  onSet: () -> Unit,
  onDismiss: () -> Unit,
) {
  SheetSurface(onDismiss = onDismiss) {
    Text(
      "Set ${card.kind.unit()}",
      style = MaterialTheme.typography.headlineSmall,
      fontWeight = FontWeight.W700,
    )
    Text(
      "${card.title} — ${card.progressLabel}",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Box(
      modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).height(48.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        entry.ifEmpty { "·" },
        style = MaterialTheme.typography.displaySmall,
      )
    }
    for (row in listOf("123", "456", "789")) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        for (digit in row) {
          TextButton(onClick = { onDigit(digit.toString()) }, modifier = Modifier.weight(1f)) {
            Text(digit.toString(), style = MaterialTheme.typography.headlineSmall)
          }
        }
      }
    }
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      TextButton(onClick = onBackspace, modifier = Modifier.weight(1f)) { Text("⌫") }
      TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Cancel") }
      TextButton(onClick = onSet, enabled = entry.isNotEmpty(), modifier = Modifier.weight(1f)) {
        Text("Set")
      }
    }
  }
}

/** The `28dp` modal surface the visual tokens name, over a scrim that dismisses on tap. */
@Composable
private fun SheetSurface(onDismiss: () -> Unit, content: @Composable () -> Unit) {
  Box(
    modifier =
      Modifier.fillMaxSize()
        .background(Color.Black.copy(alpha = 0.4f))
        .clickable(onClick = onDismiss),
    contentAlignment = Alignment.BottomCenter,
  ) {
    Surface(
      shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
      color = MaterialTheme.colorScheme.surface,
      modifier =
        Modifier.fillMaxWidth()
          .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = {},
          ),
    ) {
      Column(Modifier.padding(16.dp)) { content() }
    }
  }
}

/**
 * US-1: the snackbar reads `Logged <Unit> <n>` with `Undo`, which sends the card's
 * [HomeScreen.Event.Undo]; one snack at a time, so a fast second log replaces the first.
 */
private fun showUndoable(
  snackbar: SnackbarHostState,
  scope: kotlinx.coroutines.CoroutineScope,
  message: String,
  card: HomeScreen.Card,
  eventSink: () -> (HomeScreen.Event) -> Unit,
) {
  scope.launch {
    snackbar.currentSnackbarData?.dismiss()
    val result = snackbar.showSnackbar(message, actionLabel = "Undo")
    if (result == SnackbarResult.ActionPerformed) eventSink()(HomeScreen.Event.Undo(card.id))
  }
}

/** AC-62: the unit the kind counts in, which the keypad and the snackbar both name. */
private fun Kind.unit(): String =
  when (this) {
    Kind.ANIME -> "Episode"
    Kind.MANGA -> "Chapter"
    Kind.BOOK -> "Page"
  }

/** The tag the card's warning dot carries, for the tests that read sync state off a card. */
const val AttentionDotTag: String = "card-needs-attention"

/** AC-85: the short label appended to the unit line when Bangumi lists the anime for today. */
private const val AIRS_TODAY_LABEL: String = "Airs today"
