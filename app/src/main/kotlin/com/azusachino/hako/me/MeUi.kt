package com.azusachino.hako.me

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.azusachino.hako.R
import com.azusachino.hako.shell.HakoScreenScaffold
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/** AC-28: Me lists the two settings screens, each a row with its icon and what it is for. */
@CircuitInject(MeScreen::class, AppScope::class)
@Inject
class MeUi : Ui<MeScreen.State> {
  @Composable
  override fun Content(state: MeScreen.State, modifier: Modifier) {
    HakoScreenScaffold(title = "Me", modifier = modifier) { innerPadding ->
      Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        ListItem(
          headlineContent = { Text("Accounts") },
          supportingContent = { Text("Sign in to Bangumi, AniList and Hardcover") },
          leadingContent = {
            Icon(painterResource(R.drawable.ic_nav_accounts), contentDescription = null)
          },
          modifier = Modifier.clickable { state.eventSink(MeScreen.Event.OpenAccounts) },
        )
        HorizontalDivider()
        ListItem(
          headlineContent = { Text("Import from Bangumi") },
          supportingContent = { Text("Bring your Bangumi collection in, and match it on AniList") },
          leadingContent = {
            Icon(painterResource(R.drawable.ic_nav_import), contentDescription = null)
          },
          modifier = Modifier.clickable { state.eventSink(MeScreen.Event.OpenImport) },
        )
      }
    }
  }
}
