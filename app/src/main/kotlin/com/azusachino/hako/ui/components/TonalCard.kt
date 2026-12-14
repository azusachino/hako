package com.azusachino.hako.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * AC-76's proof seam: the container color and the elevation the card applies, published as
 * semantics so `ComponentsUiTest` can assert the tonal zero-elevation contract without pixels.
 */
val TonalCardContainerColorKey = SemanticsPropertyKey<Color>("TonalCardContainerColor")
val TonalCardElevationKey = SemanticsPropertyKey<Dp>("TonalCardElevation")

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
  val container = MaterialTheme.colorScheme.surfaceContainerLow
  val elevation = 0.dp
  Card(
    modifier =
      modifier.semantics {
        this[TonalCardContainerColorKey] = container
        this[TonalCardElevationKey] = elevation
      },
    shape = RoundedCornerShape(radius),
    colors = CardDefaults.cardColors(containerColor = container),
    elevation =
      CardDefaults.cardElevation(
        defaultElevation = elevation,
        pressedElevation = elevation,
        focusedElevation = elevation,
        hoveredElevation = elevation,
        draggedElevation = elevation,
      ),
    content = content,
  )
}
