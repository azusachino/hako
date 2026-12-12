package com.azusachino.hako.shell

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.azusachino.hako.R

/**
 * AC-28 and AC-35: every screen draws one app bar and its content below it, with the scaffold's own
 * padding applied, so nothing sits under the status bar. The window insets are zeroed here because
 * the app bar above pads for the status bar itself and the shell below pads for the navigation bar
 * — asking the scaffold for the system bars as well would pad them twice.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HakoScreenScaffold(
  title: String,
  modifier: Modifier = Modifier,
  largeTitle: Boolean = false,
  onBack: (() -> Unit)? = null,
  floatingActionButton: @Composable () -> Unit = {},
  content: @Composable (PaddingValues) -> Unit,
) {
  Scaffold(
    modifier = modifier.fillMaxSize(),
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
    topBar = {
      val navigationIcon: @Composable () -> Unit = {
        if (onBack != null) {
          IconButton(onClick = onBack) {
            Icon(painterResource(R.drawable.ic_nav_back), contentDescription = "Back")
          }
        }
      }
      if (largeTitle) {
        LargeTopAppBar(title = { Text(title) }, navigationIcon = navigationIcon)
      } else {
        TopAppBar(title = { Text(title) }, navigationIcon = navigationIcon)
      }
    },
    floatingActionButton = floatingActionButton,
    content = content,
  )
}
