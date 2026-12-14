package com.azusachino.hako.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import com.azusachino.hako.R

/**
 * AC-57's flat top bar and the one every screen draws (user stories' visual tokens): the title is
 * left-aligned `headlineSmall` in bold, and the bar stays `surface` whether or not content scrolls
 * under it — `scrolledContainerColor` is the same `surface`, so nothing raises and nothing recolors
 * (AC-76's zero-elevation hierarchy; Material 3 1.5 folded the old `scrolledUnderElevation` away,
 * and the same-color surface is what holds the bar flat). The shell passes its Search, Sync pill
 * and Settings in [actions]; a pushed screen passes [onBack].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SysAppBar(
  title: String,
  modifier: Modifier = Modifier,
  onBack: (() -> Unit)? = null,
  actions: @Composable RowScope.() -> Unit = {},
) {
  TopAppBar(
    title = {
      Text(
        title,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
      )
    },
    modifier = modifier,
    navigationIcon = {
      if (onBack != null) {
        IconButton(onClick = onBack) {
          Icon(painterResource(R.drawable.ic_nav_back), contentDescription = "Back")
        }
      }
    },
    actions = actions,
    colors =
      TopAppBarDefaults.topAppBarColors(
        containerColor = MaterialTheme.colorScheme.surface,
        scrolledContainerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
      ),
  )
}
