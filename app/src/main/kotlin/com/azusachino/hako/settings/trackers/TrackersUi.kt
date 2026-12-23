package com.azusachino.hako.settings.trackers

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.azusachino.hako.accounts.LocalAuthTabOpener
import com.azusachino.hako.accounts.label
import com.azusachino.hako.shell.HakoScreenScaffold
import com.azusachino.hako.ui.components.TrackerLogo
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

/**
 * AC-49: the three trackers as Mihon's tracker rows — the `48dp` brand logo in a rounded square,
 * the tracker's name in `titleLarge` Medium with the account name or *Sign in* under it, and a
 * green check on the trailing side once signed in. Tapping a signed-out row starts that sign-in;
 * tapping a signed-in row opens its sheet, which holds the account, Sign out — with AC-51's *Import
 * collection* on either tracker whose collection the import can read — or, for Hardcover, the token
 * it signs in with (AC-40).
 *
 * AC-72: the plugin's `Enable` and *Pin in Global Search* switches moved off the rows into the
 * signed-in sheet, so a disabled plugin keeps its sign-in row while its pull, drain and search
 * pause, and a row's one tap is sign-in or sign-out — the keys and presenter are untouched.
 *
 * AC-50: the first-sign-in offer is a dialog over the list, so answering it is the only way past
 * it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@CircuitInject(TrackersScreen::class, AppScope::class)
@Inject
class TrackersUi : Ui<TrackersScreen.State> {
  @Composable
  override fun Content(state: TrackersScreen.State, modifier: Modifier) {
    val authTabOpener = LocalAuthTabOpener.current
    Box(modifier = modifier.fillMaxSize()) {
      HakoScreenScaffold(
        title = "Trackers",
        modifier = modifier,
        onBack = { state.eventSink(TrackersScreen.Event.Back) },
      ) { innerPadding ->
        Column(
          modifier =
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(innerPadding),
        ) {
          // The list's first-load gate: nothing under the title until the rows land — never an
          // empty list flashing for the ~200ms the account reads take.
          if (state.loaded) {
            state.rows.forEachIndexed { index, row ->
              if (index > 0) HorizontalDivider()
              TrackerRowItem(
                row = row,
                onClick = {
                  state.eventSink(TrackersScreen.Event.Tap(row.tracker))
                  // AC-3: a signed-out browser-only row opens the tracker's authorize page; a
                  // tracker that also carries the temporary secondary paste opens its sheet first.
                  if (
                    !row.signedIn &&
                      row.browserSignIn &&
                      !row.takesToken &&
                      row.browserSignInBlocked == null
                  ) {
                    state.browserAuthorizeUrl(row.tracker)?.let { url ->
                      authTabOpener.open(row.tracker, url)
                    }
                  }
                },
              )
            }
            state.message?.let { message ->
              HorizontalDivider()
              Text(
                text = message.text(),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp),
              )
            }
          }
        }
      }
      state.sheet?.let { sheet ->
        ModalBottomSheet(
          onDismissRequest = { state.eventSink(TrackersScreen.Event.DismissSheet) },
        ) {
          when (sheet) {
            is TrackersScreen.Sheet.Account -> AccountSheet(sheet, state.rows, state.eventSink)
            is TrackersScreen.Sheet.Token -> TokenSheet(sheet, state)
          }
        }
      }
      // AC-50: the one question a first sign-in asks; either answer is recorded, and a dismissal
      // counts as declining rather than as a question waiting to be asked again.
      state.offer?.let { offer ->
        AlertDialog(
          onDismissRequest = { state.eventSink(TrackersScreen.Event.DeclineOffer) },
          title = { Text("Bring in your collection") },
          text = { Text(offer.question) },
          confirmButton = {
            TextButton(onClick = { state.eventSink(TrackersScreen.Event.AcceptOffer) }) {
              Text("Bring them in")
            }
          },
          dismissButton = {
            TextButton(onClick = { state.eventSink(TrackersScreen.Event.DeclineOffer) }) {
              Text("Not now")
            }
          },
        )
      }
    }
  }
}

/**
 * AC-49 in Mihon's tracker-row shape: the `48dp` logo, the tracker's name in `titleLarge` Medium,
 * the account name under it in `bodyMedium` only once signed in (Mihon's TrackingPreferenceWidget
 * renders the line inside `if (isLoggedIn && displayName.isNotBlank())`), and the green `#4CAF50`
 * check on the trailing side once signed in. The whole row taps, so a signed-out row starts that
 * sign-in and a signed-in row opens its sheet.
 */
@Composable
private fun TrackerRowItem(row: TrackersScreen.Row, onClick: () -> Unit) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    TrackerLogo(tracker = row.tracker)
    Column(modifier = Modifier.weight(1f).padding(horizontal = 16.dp)) {
      Text(
        text = row.tracker.label(),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (row.signedIn) {
        Text(
          text = row.supporting,
          style = MaterialTheme.typography.bodyMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    if (row.signedIn) {
      Icon(
        imageVector = Icons.Filled.Check,
        contentDescription = "Signed in",
        tint = Color(0xFF4CAF50),
        modifier = Modifier.padding(4.dp).size(32.dp),
      )
    }
  }
}

/** AC-72: one labeled switch; the label and the switch send the same change. */
@Composable
private fun PluginToggle(label: String, checked: Boolean, onChange: () -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(text = label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
    Switch(checked = checked, onCheckedChange = { onChange() })
  }
}

/**
 * AC-49: a signed-in row's sheet: the logo, the account it is signed in as, and the way out. AC-72:
 * the `Enable` and *Pin in Global Search* switches read their row from the live state, so a move
 * lands on the list behind the sheet at once and writes the same store key as before.
 */
@Composable
private fun AccountSheet(
  sheet: TrackersScreen.Sheet.Account,
  rows: List<TrackersScreen.Row>,
  eventSink: (TrackersScreen.Event) -> Unit,
) {
  val row = rows.first { it.tracker == sheet.tracker }
  Column(
    modifier = Modifier.fillMaxWidth().padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      TrackerLogo(tracker = sheet.tracker)
      Column {
        Text(text = sheet.tracker.label(), style = MaterialTheme.typography.titleLarge)
        Text(text = sheet.name, style = MaterialTheme.typography.bodyLarge)
      }
    }
    PluginToggle("Enabled", row.enabled) {
      eventSink(TrackersScreen.Event.SetEnabled(sheet.tracker, !row.enabled))
    }
    PluginToggle("Pin in Global Search", row.pinned) {
      eventSink(TrackersScreen.Event.SetPinned(sheet.tracker, !row.pinned))
    }
    // AC-51: the import runs from here, on the tracker whose collection it reads.
    if (sheet.canImport) {
      Button(
        onClick = { eventSink(TrackersScreen.Event.ImportCollection(sheet.tracker)) },
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text("Import collection")
      }
    }
    Button(
      onClick = { eventSink(TrackersScreen.Event.SignOut(sheet.tracker)) },
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text("Sign out")
    }
  }
}

/**
 * AC-83 and AC-40: Hardcover's sign-in sheet. Browser OAuth is the primary action (disabled with
 * the missing property explanation when `hako.hardcover.clientId` is absent); pasting a personal
 * access token stays below as a secondary action until the owner's live check confirms OAuth.
 */
@Composable
private fun TokenSheet(sheet: TrackersScreen.Sheet.Token, state: TrackersScreen.State) {
  val clipboard = LocalClipboard.current
  val scope = rememberCoroutineScope()
  val uriHandler = LocalUriHandler.current
  val authTabOpener = LocalAuthTabOpener.current
  Column(
    modifier = Modifier.fillMaxWidth().padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(text = sheet.tracker.label(), style = MaterialTheme.typography.titleLarge)
    Button(
      onClick = {
        state.browserAuthorizeUrl(sheet.tracker)?.let { url ->
          state.eventSink(TrackersScreen.Event.DismissSheet)
          authTabOpener.open(sheet.tracker, url)
        }
      },
      enabled = sheet.browserSignInBlocked == null,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text("Sign in with ${sheet.tracker.label()}")
    }
    sheet.browserSignInBlocked?.let { explanation ->
      Text(text = explanation, style = MaterialTheme.typography.bodySmall)
    }
    HorizontalDivider()
    Text(
      text = "Or paste a personal access token.",
      style = MaterialTheme.typography.bodyMedium,
    )
    OutlinedTextField(
      value = state.tokenInput,
      onValueChange = { state.eventSink(TrackersScreen.Event.EditToken(it)) },
      modifier = Modifier.fillMaxWidth(),
      label = { Text("Personal access token") },
      singleLine = true,
      visualTransformation = PasswordVisualTransformation(),
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      sheet.tokenPageUrl?.let { url ->
        TextButton(onClick = { uriHandler.openUri(url) }) { Text("Get a token") }
      }
      TextButton(
        onClick = {
          scope.launch {
            clipboard.text()?.let { text -> state.eventSink(TrackersScreen.Event.PasteToken(text)) }
          }
        },
      ) {
        Text("Paste")
      }
    }
    OutlinedButton(
      onClick = { state.eventSink(TrackersScreen.Event.SignInWithToken(sheet.tracker)) },
      enabled = state.tokenInput.isNotBlank(),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text("Sign in")
    }
  }
}

private fun TrackersScreen.Message.text(): String =
  when (this) {
    is TrackersScreen.Message.Rejected ->
      "${tracker.label()} rejected that sign-in; nothing was saved."
    is TrackersScreen.Message.Mismatched ->
      "That ${tracker.label()} sign-in could not be verified; nothing was saved."
    is TrackersScreen.Message.CouldNotCheck ->
      "Could not check that sign-in with ${tracker.label()}; nothing was saved."
    is TrackersScreen.Message.NoBrowser ->
      "No browser is installed to sign in with ${tracker.label()}."
    is TrackersScreen.Message.NotConfigured ->
      "Set this build's ${tracker.label()} client id to sign in with the browser."
    is TrackersScreen.Message.CannotImport ->
      "Could not import from ${tracker.label()}: sign in to it first."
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
