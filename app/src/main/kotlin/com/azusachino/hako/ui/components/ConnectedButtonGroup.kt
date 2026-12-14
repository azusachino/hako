package com.azusachino.hako.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * AC-66's Grid/List toggle, built as the user stories' visual tokens describe the M3 Expressive
 * connected button group: one outer `20dp` pill on `surfaceContainer`, `40dp` high, whose segments
 * sit `2dp` apart; the selected one becomes a `20dp` pill on `secondaryContainer`, the unselected
 * ones are `8dp` on the outer surface. Segments carry their [label] as the content description, so
 * an icon-only toggle is still one node a test can read.
 */
@Composable
fun <T> ConnectedButtonGroup(
  options: List<ConnectedOption<T>>,
  selected: T,
  onSelect: (T) -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.surfaceContainer,
    contentColor = MaterialTheme.colorScheme.onSurface,
  ) {
    Row(Modifier.height(40.dp).padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
      options.forEach { option ->
        val isSelected = option.value == selected
        Surface(
          modifier =
            Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = option.label },
          onClick = { onSelect(option.value) },
          selected = isSelected,
          shape = if (isSelected) RoundedCornerShape(20.dp) else RoundedCornerShape(8.dp),
          color =
            if (isSelected) {
              MaterialTheme.colorScheme.secondaryContainer
            } else {
              MaterialTheme.colorScheme.surfaceContainer
            },
          contentColor =
            if (isSelected) {
              MaterialTheme.colorScheme.onSecondaryContainer
            } else {
              MaterialTheme.colorScheme.onSurfaceVariant
            },
        ) {
          Row(
            Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(option.label, style = MaterialTheme.typography.labelLarge)
          }
        }
      }
    }
  }
}

/** One connected group segment: its [value], and the [label] the segment shows. */
data class ConnectedOption<T>(val value: T, val label: String)
