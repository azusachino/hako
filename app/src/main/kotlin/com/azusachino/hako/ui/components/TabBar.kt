package com.azusachino.hako.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * AC-65's status pill tabs, built as the user stories' visual tokens describe: a `48dp` high,
 * horizontally scrollable row of `24dp`-radius pills with no divider. The selected pill is filled
 * `primary` with `onPrimary` text; the others stay on the screen's own surface. A [PillTab.count]
 * rides the label the way AC-65's live counts do (`Current 12`), and the selected pill carries the
 * `selected` semantics state, which a test reads.
 */
data class PillTab(val label: String, val count: Int? = null)

@Composable
fun TabBar(
  tabs: List<PillTab>,
  selectedTab: Int,
  onSelect: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier.horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    tabs.forEachIndexed { index, tab ->
      val isSelected = index == selectedTab
      Box(
        modifier =
          Modifier.height(48.dp)
            .background(
              if (isSelected) {
                MaterialTheme.colorScheme.primary
              } else {
                MaterialTheme.colorScheme.surfaceContainerLow
              },
              RoundedCornerShape(24.dp),
            )
            .semantics { selected = isSelected }
            .clickable { onSelect(index) }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          tab.count?.let { "${tab.label} $it" } ?: tab.label,
          style = MaterialTheme.typography.labelLarge,
          fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
          color =
            if (isSelected) {
              MaterialTheme.colorScheme.onPrimary
            } else {
              MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
      }
    }
  }
}
