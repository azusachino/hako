package com.azusachino.hako.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * AC-65's status pill tabs, drawn by the stock M3 `PrimaryScrollableTabRow`: the tabs scroll, so
 * none is ever cut mid-word, and the custom indicator is design §7's full pill — the selected tab's
 * own slot filled `primary` at a `24dp` radius over `48dp`, the unselected labels bare on the
 * screen's surface. A [PillTab.count] rides the label the way AC-65's live counts do (`Current
 * 12`), and the stock `Tab` carries the `selected` semantics state, which a test reads.
 */
data class PillTab(val label: String, val count: Int? = null)

/**
 * Kazumi's pill tab: the indicator fills the tab's own `48dp` slot
 * (`collect_library_controls.dart:44,62`).
 */
private val TabPillHeight = 48.dp

/**
 * Kazumi's pill tab minimum width (`collect_library_controls.dart:22-77`), so the row stays
 * compact.
 */
private val TabMinWidth = 64.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TabBar(
  tabs: List<PillTab>,
  selectedTab: Int,
  onSelect: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  PrimaryScrollableTabRow(
    selectedTabIndex = selectedTab,
    modifier = modifier,
    containerColor = Color.Transparent,
    edgePadding = 0.dp,
    minTabWidth = TabMinWidth,
    divider = {},
    indicator = {
      Box(
        Modifier.tabIndicatorOffset(selectedTab)
          .height(TabPillHeight)
          .clip(RoundedCornerShape(24.dp))
          .background(MaterialTheme.colorScheme.primary),
      )
    },
  ) {
    tabs.forEachIndexed { index, tab ->
      val isSelected = index == selectedTab
      Tab(
        selected = isSelected,
        onClick = { onSelect(index) },
        text = {
          Text(
            tab.count?.let { "${tab.label} $it" } ?: tab.label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color =
              if (isSelected) {
                MaterialTheme.colorScheme.onPrimary
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant
              },
          )
        },
      )
    }
  }
}
