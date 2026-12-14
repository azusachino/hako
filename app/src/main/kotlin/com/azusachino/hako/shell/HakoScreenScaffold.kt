package com.azusachino.hako.shell

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.azusachino.hako.ui.components.SysAppBar

/**
 * AC-28 and AC-35: every screen draws one app bar and its content below it, with the scaffold's own
 * padding applied, so nothing sits under the status bar. The window insets are zeroed here because
 * the app bar above pads for the status bar itself and the shell below pads for the navigation bar
 * — asking the scaffold for the system bars as well would pad them twice. The bar itself is the
 * shared [SysAppBar], so every screen carries AC-57's flat, left-aligned top bar (AC-76).
 */
@Composable
internal fun HakoScreenScaffold(
  title: String,
  modifier: Modifier = Modifier,
  onBack: (() -> Unit)? = null,
  floatingActionButton: @Composable () -> Unit = {},
  content: @Composable (PaddingValues) -> Unit,
) {
  Scaffold(
    modifier = modifier.fillMaxSize(),
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
    topBar = { SysAppBar(title = title, onBack = onBack) },
    floatingActionButton = floatingActionButton,
    content = content,
  )
}
