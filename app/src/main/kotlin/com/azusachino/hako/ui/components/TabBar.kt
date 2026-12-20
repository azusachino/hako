package com.azusachino.hako.ui.components

import androidx.compose.foundation.background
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
 * AC-65's status pill tabs, drawn by the stock M3 `ScrollableTabRow`: the tabs scroll, so none is
 * ever cut mid-word, and design §7's full pill — the selected tab's own slot filled `primary` at a
 * `24dp` radius over `48dp` — rides the selected tab's own background rather than the `indicator`
 * slot. Material3 places that slot's content *above* the tabs, so a full pill there covered the
 * selected label and "All 2" read as an empty blob (the owner's phone review, 2026-12-20; the same
 * fix Explore's calendar took in d69211d, which can adopt this shared component when its lane
 * reopens). A composable's background modifier draws before its own content, so the label renders
 * over the pill; the trade is the pill snapping between tabs instead of the indicator's slide,
 * which only exists in that above-the-tabs layer. The row itself scrolls the selected tab into view
 * on first layout and on every selection. The stock `PrimaryScrollableTabRow` stays because its
 * `minTabWidth = 64dp` keeps design §7's compact tabs — this material3's plain `ScrollableTabRow`
 * imposes a 90dp minimum per tab and pushed the last tab off-screen. A [PillTab.count] rides the
 * label the way AC-65's live counts do (`Current 12`), and the stock `Tab` carries the `selected`
 * semantics state, which a test reads.
 */
data class PillTab(val label: String, val count: Int? = null)

/**
 * Kazumi's pill tab: the pill fills the tab's own `48dp` slot
 * (`collect_library_controls.dart:44,62`).
 */
private val TabPillHeight = 48.dp

/** Kazumi's pill corner radius (`collect_library_controls.dart:44,62`). */
private val TabPillShape = RoundedCornerShape(24.dp)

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
    indicator = {},
  ) {
    tabs.forEachIndexed { index, tab ->
      val isSelected = index == selectedTab
      Tab(
        selected = isSelected,
        onClick = { onSelect(index) },
        modifier =
          Modifier.height(TabPillHeight)
            .clip(TabPillShape)
            .background(if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent),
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
