package com.azusachino.hako.accounts

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.shell.HakoScreenScaffold
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

/**
 * AC-1 to AC-4 and AC-40's screen: one settings row per tracker, with its actions and — for
 * Hardcover, the one tracker without a browser grant — its token field.
 */
@CircuitInject(AccountsScreen::class, AppScope::class)
@Inject
class AccountsUi : Ui<AccountsScreen.State> {
  @Composable
  override fun Content(state: AccountsScreen.State, modifier: Modifier) {
    HakoScreenScaffold(
      title = "Accounts",
      modifier = modifier,
      onBack = { state.eventSink(AccountsScreen.Event.Back) },
    ) { innerPadding ->
      Column(
        modifier =
          Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(innerPadding)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        val clipboard = LocalClipboard.current
        val scope = rememberCoroutineScope()
        val uriHandler = LocalUriHandler.current
        state.accounts.forEach { account ->
          AccountRow(
            account = account,
            browserAuthorizeUrl = state.browserAuthorizeUrl,
            eventSink = state.eventSink,
            onOpenTokenPage = { account.tokenPageUrl?.let(uriHandler::openUri) },
            onPaste = {
              scope.launch {
                clipboard.text()?.let { text ->
                  state.eventSink(AccountsScreen.Event.PasteToken(account.tracker, text))
                }
              }
            },
          )
          HorizontalDivider()
        }
        state.message?.let { message ->
          Text(
            text = message.text(),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      }
    }
  }
}

@Composable
private fun AccountRow(
  account: AccountsScreen.Account,
  browserAuthorizeUrl: (TrackerId) -> String?,
  eventSink: (AccountsScreen.Event) -> Unit,
  onOpenTokenPage: () -> Unit,
  onPaste: () -> Unit,
) {
  val tracker = account.tracker
  ListItem(
    supportingContent = {
      Column {
        Text(text = account.name ?: "Not signed in", style = MaterialTheme.typography.bodyMedium)
        // AC-3 and AC-40: only Hardcover still takes a pasted token, so only its row offers the
        // page to copy one from and the paste that fills the field.
        if (account.tokenField) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (account.tokenPageUrl != null) {
              TextButton(onClick = onOpenTokenPage) { Text("Get a token") }
            }
            TextButton(onClick = onPaste) { Text("Paste") }
          }
        }
      }
    },
    trailingContent =
      if (account.signedIn) {
        {
          TextButton(onClick = { eventSink(AccountsScreen.Event.SignOut(tracker)) }) {
            Text("Sign out")
          }
        }
      } else {
        null
      },
  ) {
    Text(text = tracker.label(), style = MaterialTheme.typography.titleMedium)
  }
  if (account.tokenField) {
    val tokenState = rememberTextFieldState(initialText = account.tokenInput)
    val currentTokenInput by rememberUpdatedState(account.tokenInput)
    LaunchedEffect(account.tokenInput) {
      if (tokenState.text.toString() != account.tokenInput) {
        tokenState.setTextAndPlaceCursorAtEnd(account.tokenInput)
      }
    }
    LaunchedEffect(tokenState) {
      snapshotFlow { tokenState.text.toString() }
        .collect { text ->
          if (text != currentTokenInput) {
            eventSink(AccountsScreen.Event.EditToken(tracker, text))
          }
        }
    }
    OutlinedSecureTextField(
      state = tokenState,
      modifier = Modifier.fillMaxWidth(),
      label = { Text("Personal access token") },
      textObfuscationMode = TextObfuscationMode.Hidden,
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
    Button(
      onClick = { eventSink(AccountsScreen.Event.SignInWithToken(tracker, account.tokenInput)) },
      enabled = account.tokenInput.isNotBlank(),
    ) {
      Text("Sign in")
    }
  }
  if (account.browserSignIn) BrowserSignInButton(account, browserAuthorizeUrl)
}

/**
 * AC-3 and AC-39: both browser grants open the tracker's authorize page in the browser, which comes
 * back to the manifest's filter. The URL is built on the tap, because Bangumi's carries a fresh
 * `state`; a disabled button says which build property is missing.
 */
@Composable
private fun BrowserSignInButton(
  account: AccountsScreen.Account,
  browserAuthorizeUrl: (TrackerId) -> String?,
) {
  val context = LocalContext.current
  Button(
    onClick = {
      browserAuthorizeUrl(account.tracker)?.let { url ->
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
      }
    },
    enabled = account.browserSignInBlocked == null,
  ) {
    Text("Sign in with ${account.tracker.label()}")
  }
  account.browserSignInBlocked?.let { explanation ->
    Text(text = explanation, style = MaterialTheme.typography.bodySmall)
  }
}

/**
 * AC-40: the clipboard's text, read with the Compose clipboard API the pinned BOM carries: a
 * [Clipboard] answers a `ClipEntry` whose `ClipData` holds the copied item. Sources:
 * <https://developer.android.com/develop/ui/compose/touch-input/copy-and-paste> and
 * <https://developer.android.com/reference/kotlin/androidx/compose/ui/platform/Clipboard>.
 */
private suspend fun Clipboard.text(): String? {
  val clip = getClipEntry()?.clipData ?: return null
  if (clip.itemCount == 0) return null
  return clip.getItemAt(0).text?.toString()
}

private fun AccountsScreen.SignInMessage.text(): String =
  when (this) {
    is AccountsScreen.SignInMessage.Rejected ->
      "${tracker.label()} rejected that sign-in; nothing was saved."
    is AccountsScreen.SignInMessage.Mismatched ->
      "That ${tracker.label()} sign-in could not be verified; nothing was saved."
    is AccountsScreen.SignInMessage.CouldNotCheck ->
      "Could not check that sign-in with ${tracker.label()}; nothing was saved."
  }
