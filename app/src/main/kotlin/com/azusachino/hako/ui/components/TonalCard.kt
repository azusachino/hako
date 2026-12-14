package com.azusachino.hako.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * AC-76's tonal card (user stories' visual tokens): the surface tier, not a shadow, raises it —
 * `surfaceContainerLow`, `0dp` elevation, a `16dp` radius (`20dp` on wide containers such as the
 * Stats hero). On Pure Black screens `surfaceContainerLow` stays `neutral.tone(10)`, so the card
 * still reads as raised (AC-76).
 */
@Composable
fun TonalCard(
  modifier: Modifier = Modifier,
  radius: Dp = 16.dp,
  content: @Composable ColumnScope.() -> Unit,
) {
  Card(
    modifier = modifier,
    shape = RoundedCornerShape(radius),
    colors =
      CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    elevation =
      CardDefaults.cardElevation(
        defaultElevation = 0.dp,
        pressedElevation = 0.dp,
        focusedElevation = 0.dp,
        hoveredElevation = 0.dp,
        draggedElevation = 0.dp,
      ),
    content = content,
  )
}
