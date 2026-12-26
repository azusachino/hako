package com.azusachino.hako.settings.trackers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.accounts.AccountSignIn
import com.azusachino.hako.accounts.SavedAccount
import com.azusachino.hako.accounts.SignInResult
import com.azusachino.hako.accounts.browserSignInBlocked
import com.azusachino.hako.accounts.initial
import com.azusachino.hako.accounts.signsInWithBrowser
import com.azusachino.hako.accounts.takesToken
import com.azusachino.hako.accounts.tokenPageUrl
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.importer.AniListImportScreen
import com.azusachino.hako.importer.ImportEntry
import com.azusachino.hako.importer.ImportJob
import com.azusachino.hako.importer.ImportScreen
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.screen.Screen
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * AC-49 and AC-3: the trackers list. Each row is one tracker's sign-in state; tapping a signed-out
 * row starts that tracker's sign-in, and tapping a signed-in row opens the sheet that holds its
 * account name and Sign out.
 *
 * AC-50: the first sign-in to Bangumi or AniList offers that tracker's own collection once, with
 * its size read before the question is drawn, and accepting runs the import on that same
 * collection; the answer is recorded in [SettingsStore], so it never returns for that tracker.
 * AC-51: the run itself is reached from that tracker's sheet, and from nowhere else.
 *
 * AC-72: the rows are the registry's descriptors — a disabled plugin keeps its row — and each row's
 * `Enable` / *Pin in Global Search* toggles read the settings flow live and write through
 * [TrackerPluginRegistry]'s keys, so a toggle pauses or resumes that plugin's pull, drain and
 * search without touching its stored `Link` rows.
 *
 * The [Navigator] is Circuit's, taken as an assisted parameter because it exists per screen
 * ([Metro's Circuit
 * integration](https://zacsweers.github.io/metro/latest/circuit/#assisted-injection)).
 */
@AssistedInject
class TrackersPresenter(
  @Assisted private val navigator: Navigator,
  private val accountSignIn: AccountSignIn,
  private val settingsStore: SettingsStore,
  private val registry: TrackerPluginRegistry,
  private val importJob: ImportJob,
) : Presenter<TrackersScreen.State> {
  @CircuitInject(TrackersScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): TrackersPresenter
  }

  @Composable
  override fun present(): TrackersScreen.State {
    var rows by remember { mutableStateOf(emptyList<TrackersScreen.Row>()) }
    // The list's own first-load gate: nothing draws under the title until the saved accounts are
    // read, so the screen never flashes an empty list.
    var rowsLoaded by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<TrackersScreen.Sheet?>(null) }
    var offer by remember { mutableStateOf<TrackersScreen.Offer?>(null) }
    var tokenInput by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<TrackersScreen.Message?>(null) }
    val changes by accountSignIn.changes.collectAsState()
    val redirect by accountSignIn.redirectResult.collectAsState()
    // AC-72: the toggles read the settings flow live, so a write is on the row at once.
    val preferences by settingsStore.settings.collectAsState(Settings())
    val scope = rememberCoroutineScope()

    // AC-1: the rows reload after every sign-in, sign-out and browser redirect, and AC-50's offer
    // is
    // asked for on the same pass, so a browser sign-in that lands here is offered as readily as the
    // token sheet's is not.
    // AC-49: the saved accounts draw first and the trackers are asked together afterwards, so a
    // slow
    // or unreachable tracker holds back neither the page nor another tracker's row.
    LaunchedEffect(changes) {
      rows = accountSignIn.savedAccounts().map(::row)
      rowsLoaded = true
      coroutineScope {
        TrackerId.entries.forEach { tracker ->
          launch {
            val checked = row(accountSignIn.checkAccount(tracker))
            rows = rows.map { if (it.tracker == tracker) checked else it }
          }
        }
      }
      offer = offer ?: offerDue(rows)
    }

    // AC-2: a redirect the viewer refused says the same thing a refused token does.
    LaunchedEffect(redirect) {
      redirect?.let { outcome -> message = outcome.result.message(outcome.tracker) }
    }

    return TrackersScreen.State(
      // AC-72: the stored enable/pin sets are joined onto the loaded rows here, so a toggle's write
      // reaches the row on the flow's next emission without rebuilding the account reads.
      rows =
        rows.map { row ->
          row.copy(
            enabled = row.tracker in preferences.enabledPlugins,
            pinned = row.tracker in preferences.pinnedSearchPlugins,
          )
        },
      loaded = rowsLoaded,
      sheet = sheet,
      offer = offer,
      tokenInput = tokenInput,
      message = message,
      // AC-3 and AC-39: built on the tap, because Bangumi's URL carries a fresh `state` per
      // attempt; `null` is the disabled case the row's explanation covers.
      browserAuthorizeUrl = { tracker ->
        when (tracker) {
          TrackerId.BANGUMI -> accountSignIn.beginBangumiSignIn()
          TrackerId.ANILIST -> accountSignIn.aniListAuthorizeUrl
          TrackerId.HARDCOVER -> accountSignIn.beginHardcoverSignIn()
        }
      },
      eventSink = { event ->
        when (event) {
          is TrackersScreen.Event.Tap -> {
            val row = rows.firstOrNull { it.tracker == event.tracker }
            when {
              row == null -> Unit
              // AC-49: a signed-in row opens the sheet its sign-out lives behind.
              row.signedIn ->
                sheet =
                  TrackersScreen.Sheet.Account(
                    tracker = row.tracker,
                    name = row.supporting,
                    canImport = ImportEntry.importsCollection(row.tracker),
                  )
              // AC-83 and AC-40: Hardcover's sheet offers browser OAuth as the main action and
              // keeps pasting a personal token as a secondary action until the owner's live check.
              row.takesToken -> {
                tokenInput = ""
                message = null
                sheet =
                  TrackersScreen.Sheet.Token(
                    tracker = row.tracker,
                    tokenPageUrl = row.tracker.tokenPageUrl(),
                    browserSignInBlocked = row.browserSignInBlocked,
                  )
              }
              // AC-3: a browser row is opened by the composable; a build without the client id
              // cannot, so the list says which property is missing.
              row.browserSignInBlocked != null ->
                message = TrackersScreen.Message.NotConfigured(row.tracker)
              else -> Unit
            }
          }
          is TrackersScreen.Event.EditToken -> tokenInput = event.text
          // AC-40: a paste fills the field and stops there; only the Sign in tap asks `viewer`.
          is TrackersScreen.Event.PasteToken -> {
            val pasted = event.text.pastedToken()
            if (pasted.isNotEmpty()) tokenInput = pasted
          }
          is TrackersScreen.Event.SignInWithToken ->
            scope.launch {
              val result = accountSignIn.signIn(event.tracker, tokenInput)
              message = result.message(event.tracker)
              // AC-40: nothing is kept in the field once the token is stored.
              if (result is SignInResult.SignedIn) {
                tokenInput = ""
                sheet = null
              }
            }
          is TrackersScreen.Event.SignOut ->
            scope.launch {
              accountSignIn.signOut(event.tracker)
              message = null
              sheet = null
            }
          // AC-40: a dismissed sheet drops the typed token instead of holding it in memory.
          TrackersScreen.Event.DismissSheet -> {
            sheet = null
            tokenInput = ""
          }
          // AC-51: the import, on the collection the row names.
          is TrackersScreen.Event.ImportCollection -> {
            sheet = null
            val screen = importScreen(event.tracker)
            if (screen == null || !importJob.ready(event.tracker)) {
              message = TrackersScreen.Message.CannotImport(event.tracker)
            } else {
              navigator.goTo(screen)
            }
          }
          // AC-50: accepting records the answer and runs the import on that tracker's collection,
          // whose rows start with AC-36's best match ticked. The answer is kept before the screen
          // opens, so the offer cannot come back if the app is closed on the way; a run that
          // cannot start is not an answer, so it says why and the offer stands.
          TrackersScreen.Event.AcceptOffer ->
            offer?.let { accepted ->
              scope.launch {
                if (importJob.ready(accepted.tracker)) {
                  recordAnswer(accepted.tracker)
                  offer = null
                  importScreen(accepted.tracker)?.let(navigator::goTo)
                } else {
                  message = TrackersScreen.Message.CannotImport(accepted.tracker)
                }
              }
            }
          // AC-50: declining creates nothing; only the answer is kept, so it is offered once.
          TrackersScreen.Event.DeclineOffer ->
            offer?.let { declined ->
              scope.launch {
                recordAnswer(declined.tracker)
                offer = null
              }
            }
          // AC-72: the toggles are one key each in the settings file, written through the same
          // read-modify-write every other section uses, so no other key is touched.
          is TrackersScreen.Event.SetEnabled ->
            scope.launch {
              settingsStore.update { value ->
                value.copy(
                  enabledPlugins =
                    if (event.enabled) {
                      value.enabledPlugins + event.tracker
                    } else {
                      value.enabledPlugins - event.tracker
                    },
                )
              }
            }
          is TrackersScreen.Event.SetPinned ->
            scope.launch {
              settingsStore.update { value ->
                value.copy(
                  pinnedSearchPlugins =
                    if (event.pinned) {
                      value.pinnedSearchPlugins + event.tracker
                    } else {
                      value.pinnedSearchPlugins - event.tracker
                    },
                )
              }
            }
          TrackersScreen.Event.Back -> navigator.pop()
        }
      },
    )
  }

  private fun row(account: SavedAccount): TrackersScreen.Row {
    val tracker = account.tracker
    return TrackersScreen.Row(
      tracker = tracker,
      name = account.name,
      initial = tracker.initial(),
      browserSignIn = tracker.signsInWithBrowser(),
      takesToken = tracker.takesToken(),
      browserSignInBlocked =
        if (!account.signedIn && tracker.signsInWithBrowser() && !browserReady(tracker)) {
          tracker.browserSignInBlocked()
        } else {
          null
        },
      signedIn = account.signedIn,
    )
  }

  /**
   * AC-50: the offer a sign-in owes, or `null` when none is due. A tracker that is signed in, whose
   * collection can be imported and whose question nobody answered yet owes one; the size is read
   * only then, because an empty collection has nothing to bring in and is not worth a question.
   */
  private suspend fun offerDue(rows: List<TrackersScreen.Row>): TrackersScreen.Offer? {
    val answered = settingsStore.settings.first().importOfferAnswered
    val pending =
      rows.firstOrNull { row ->
        row.signedIn && ImportEntry.offersAfterSignIn(row.tracker) && row.tracker !in answered
      } ?: return null
    val count = importJob.count(pending.tracker) ?: return null
    return TrackersScreen.Offer(pending.tracker, count).takeIf { count > 0 }
  }

  /**
   * AC-50: the answer, stored so the offer is made once per tracker rather than once per session.
   */
  private suspend fun recordAnswer(tracker: TrackerId) {
    settingsStore.update { it.copy(importOfferAnswered = it.importOfferAnswered + tracker) }
  }

  /**
   * AC-50 and AC-51: the screen that reads [tracker]'s collection. Each of the pair has its own, so
   * the run reads the collection the owner was offered rather than one tracker's always; `null` is
   * a tracker that keeps no collection to import.
   */
  private fun importScreen(tracker: TrackerId): Screen? =
    when (tracker) {
      TrackerId.BANGUMI -> ImportScreen
      TrackerId.ANILIST -> AniListImportScreen
      TrackerId.HARDCOVER -> null
    }

  /** AC-3, AC-39 and AC-83: whether this build carries the client id that tracker's grant needs. */
  private fun browserReady(tracker: TrackerId): Boolean =
    when (tracker) {
      TrackerId.BANGUMI -> accountSignIn.bangumiConfigured
      TrackerId.ANILIST -> accountSignIn.aniListAuthorizeUrl != null
      TrackerId.HARDCOVER -> accountSignIn.hardcoverConfigured
    }
}

/**
 * AC-2: a sign-in that did not become signed in says which of the ways it failed, and one that did
 * says nothing.
 */
private fun SignInResult.message(tracker: TrackerId): TrackersScreen.Message? =
  when (this) {
    is SignInResult.SignedIn -> null
    SignInResult.Rejected -> TrackersScreen.Message.Rejected(tracker)
    SignInResult.Mismatched -> TrackersScreen.Message.Mismatched(tracker)
    SignInResult.Unchecked -> TrackersScreen.Message.CouldNotCheck(tracker)
    SignInResult.NoBrowser -> TrackersScreen.Message.NoBrowser(tracker)
  }

/**
 * AC-40: the token page shows the token as `Bearer <token>`, and a clipboard carries whatever the
 * owner copied, so a paste drops the surrounding whitespace and that prefix. `HardcoverTracker`
 * strips the same prefix, so both a copied and a bare token work.
 */
private val BEARER_PREFIX = Regex("^Bearer\\s+", RegexOption.IGNORE_CASE)

private fun String.pastedToken(): String = trim().replace(BEARER_PREFIX, "").trim()
