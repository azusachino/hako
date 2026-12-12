package com.azusachino.hako.settings.about

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import com.azusachino.hako.shell.HakoScreenScaffold
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.ui.Ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject

/**
 * AC-56: the version, the license and a link to the source repository. The link opens through
 * Compose's `UriHandler`, so the screen hands it to whatever the device opens web addresses with
 * rather than growing a browser of its own.
 */
@CircuitInject(AboutScreen::class, AppScope::class)
@Inject
class AboutUi : Ui<AboutScreen.State> {
  @Composable
  override fun Content(state: AboutScreen.State, modifier: Modifier) {
    val uriHandler = LocalUriHandler.current
    HakoScreenScaffold(
      title = "About",
      modifier = modifier,
      onBack = { state.eventSink(AboutScreen.Event.Back) },
    ) { innerPadding ->
      Column(
        modifier =
          Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(innerPadding),
      ) {
        ListItem(
          headlineContent = { Text("Version") },
          supportingContent = { Text(state.version) },
        )
        HorizontalDivider()
        ListItem(
          headlineContent = { Text("License") },
          supportingContent = { Text(state.license) },
        )
        HorizontalDivider()
        ListItem(
          headlineContent = { Text("Source repository") },
          supportingContent = { Text(state.sourceUrl) },
          modifier =
            Modifier.clickable(onClickLabel = "Open source repository") {
              uriHandler.openUri(state.sourceUrl)
            },
        )
      }
    }
  }
}
