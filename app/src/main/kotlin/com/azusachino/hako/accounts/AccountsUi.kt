package com.azusachino.hako.accounts

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.shell.HakoScreenScaffold
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/** AC-1 to AC-4's screen: one row per tracker, a token field and a sign-out control. */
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
        state.accounts.forEach { account ->
          AccountRow(
            account = account,
            aniListOAuth = state.aniListOAuth.takeIf { account.tracker == TrackerId.ANILIST },
            eventSink = state.eventSink,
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
  aniListOAuth: AccountsScreen.AniListOAuth?,
  eventSink: (AccountsScreen.Event) -> Unit,
) {
  val tracker = account.tracker
  Text(text = tracker.label(), style = MaterialTheme.typography.titleMedium)
  Text(
    text = account.name ?: "Not signed in",
    style = MaterialTheme.typography.bodyMedium,
  )
  if (account.signedIn) {
    TextButton(onClick = { eventSink(AccountsScreen.Event.SignOut(tracker)) }) { Text("Sign out") }
  }
  var token by remember(tracker) { mutableStateOf("") }
  OutlinedTextField(
    value = token,
    onValueChange = { token = it },
    modifier = Modifier.fillMaxWidth(),
    label = { Text("Personal access token") },
    singleLine = true,
    visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
  )
  Button(
    onClick = { eventSink(AccountsScreen.Event.SignInWithToken(tracker, token)) },
    enabled = token.isNotBlank(),
  ) {
    Text("Sign in")
  }
  if (aniListOAuth != null) AniListOAuthButton(aniListOAuth)
}

/**
 * AC-3: the implicit grant opens AniList's authorize page in the browser; the manifest's
 * `hako://anilist-auth` filter brings the fragment back.
 */
@Composable
private fun AniListOAuthButton(oauth: AccountsScreen.AniListOAuth) {
  val context = LocalContext.current
  Button(
    onClick = {
      oauth.authorizeUrl?.let { url ->
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
      }
    },
    enabled = oauth.enabled,
  ) {
    Text("Sign in with AniList")
  }
  oauth.explanation?.let { explanation ->
    Text(text = explanation, style = MaterialTheme.typography.bodySmall)
  }
}

private fun TrackerId.label(): String =
  when (this) {
    TrackerId.BANGUMI -> "Bangumi"
    TrackerId.ANILIST -> "AniList"
    TrackerId.HARDCOVER -> "Hardcover"
  }

private fun AccountsScreen.SignInMessage.text(): String =
  when (this) {
    is AccountsScreen.SignInMessage.Rejected ->
      "${tracker.label()} rejected that token; nothing was saved."
    is AccountsScreen.SignInMessage.CouldNotCheck ->
      "Could not check that token with ${tracker.label()}; nothing was saved."
  }
