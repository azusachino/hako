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
import com.azusachino.hako.accounts.SignInResult
import com.azusachino.hako.accounts.browserSignInBlocked
import com.azusachino.hako.accounts.initial
import com.azusachino.hako.accounts.signsInWithBrowser
import com.azusachino.hako.accounts.takesToken
import com.azusachino.hako.accounts.tokenPageUrl
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.importer.ImportScreen
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.launch

/**
 * AC-49 and AC-3: the trackers list. Each row is one tracker's sign-in state; tapping a signed-out
 * row starts that tracker's sign-in, and tapping a signed-in row opens the sheet that holds its
 * account name and Sign out.
 *
 * The [Navigator] is Circuit's, taken as an assisted parameter because it exists per screen
 * ([Metro's Circuit
 * integration](https://zacsweers.github.io/metro/latest/circuit/#assisted-injection)).
 */
@AssistedInject
class TrackersPresenter(
  @Assisted private val navigator: Navigator,
  private val accountSignIn: AccountSignIn,
) : Presenter<TrackersScreen.State> {
  @CircuitInject(TrackersScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): TrackersPresenter
  }

  @Composable
  override fun present(): TrackersScreen.State {
    var rows by remember { mutableStateOf(emptyList<TrackersScreen.Row>()) }
    var sheet by remember { mutableStateOf<TrackersScreen.Sheet?>(null) }
    var tokenInput by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<TrackersScreen.Message?>(null) }
    val changes by accountSignIn.changes.collectAsState()
    val redirect by accountSignIn.redirectResult.collectAsState()
    val scope = rememberCoroutineScope()

    // AC-1: the rows reload after every sign-in, sign-out and browser redirect.
    LaunchedEffect(changes) {
      rows =
        accountSignIn.accounts().map { account ->
          val tracker = account.tracker
          TrackersScreen.Row(
            tracker = tracker,
            name = account.name,
            initial = tracker.initial(),
            browserSignIn = tracker.signsInWithBrowser(),
            takesToken = tracker.takesToken(),
            browserSignInBlocked =
              if (account.name == null && tracker.signsInWithBrowser() && !browserReady(tracker)) {
                tracker.browserSignInBlocked()
              } else {
                null
              },
          )
        }
    }

    // AC-2: a redirect the viewer refused says the same thing a refused token does.
    LaunchedEffect(redirect) {
      redirect?.let { outcome -> message = outcome.result.message(outcome.tracker) }
    }

    return TrackersScreen.State(
      rows = rows,
      sheet = sheet,
      tokenInput = tokenInput,
      message = message,
      // AC-3 and AC-39: built on the tap, because Bangumi's URL carries a fresh `state` per
      // attempt; `null` is the disabled case the row's explanation covers.
      browserAuthorizeUrl = { tracker ->
        when (tracker) {
          TrackerId.BANGUMI -> accountSignIn.beginBangumiSignIn()
          TrackerId.ANILIST -> accountSignIn.aniListAuthorizeUrl
          TrackerId.HARDCOVER -> null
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
                row.name?.let { name -> sheet = TrackersScreen.Sheet.Account(row.tracker, name) }
              // AC-40: Hardcover's token is the one paste left.
              row.takesToken -> {
                tokenInput = ""
                message = null
                sheet = TrackersScreen.Sheet.Token(row.tracker, row.tracker.tokenPageUrl())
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
          // AC-19 to AC-21: the entry the removed Me tab held, still one tap away.
          TrackersScreen.Event.OpenImport -> navigator.goTo(ImportScreen)
          TrackersScreen.Event.Back -> navigator.pop()
        }
      },
    )
  }

  /** AC-3 and AC-39: whether this build carries the client id that tracker's grant needs. */
  private fun browserReady(tracker: TrackerId): Boolean =
    when (tracker) {
      TrackerId.BANGUMI -> accountSignIn.bangumiConfigured
      TrackerId.ANILIST -> accountSignIn.aniListAuthorizeUrl != null
      TrackerId.HARDCOVER -> false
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
  }

/**
 * AC-40: the token page shows the token as `Bearer <token>`, and a clipboard carries whatever the
 * owner copied, so a paste drops the surrounding whitespace and that prefix. `HardcoverTracker`
 * strips the same prefix, so both a copied and a bare token work.
 */
private val BEARER_PREFIX = Regex("^Bearer\\s+", RegexOption.IGNORE_CASE)

private fun String.pastedToken(): String = trim().replace(BEARER_PREFIX, "").trim()
