package com.azusachino.hako.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.azusachino.hako.shell.sharedCover

/**
 * AC-29, AC-31, AC-34: one cover for every screen that shows a tracker's artwork — the library
 * grid, the detail page and a search result. Cover art is 2:3 portrait, cropped to fill the box,
 * with the app's medium corner shape. When the tracker has no image URL, or the load fails, the box
 * keeps its size and shows a tinted surface with a centred icon instead, so a row of covers stays a
 * grid.
 *
 * The image comes from Coil 3 through Compose's `SubcomposeAsyncImage`, whose slots report the
 * loading and error states without a `Painter`: <https://coil-kt.github.io/coil/compose/>. Coil 3
 * carries no networking itself and hako's fetcher is the OkHttp one, added alongside Ktor's OkHttp
 * engine: <https://coil-kt.github.io/coil/network/>. The crossfade transition is Coil's built-in
 * one, the only transition that works with the Compose API. Sources:
 * <https://coil-kt.github.io/coil/>, <https://coil-kt.github.io/coil/compose/>.
 *
 * @param url the tracker's cover URL, or null when the tracker sent none.
 * @param contentDescription what the cover shows, for accessibility and for tests.
 * @param modifier the caller's size and padding; a caller that fixes both dimensions overrides the
 *   default 2:3 shape.
 */
@Composable
fun CoverImage(
  url: String?,
  contentDescription: String,
  modifier: Modifier = Modifier,
  sharedCoverKey: String? = null,
) {
  val shape = MaterialTheme.shapes.medium
  val surface = MaterialTheme.colorScheme.surfaceVariant

  Box(
    modifier =
      modifier
        .aspectRatio(COVER_ASPECT_RATIO)
        .sharedCover(sharedCoverKey, shape)
        .clip(shape)
        .background(surface)
        .testTag(CoverImageTag),
    contentAlignment = Alignment.Center,
  ) {
    if (url.isNullOrBlank()) {
      CoverPlaceholder(contentDescription)
    } else {
      SubcomposeAsyncImage(
        model =
          ImageRequest.Builder(LocalContext.current)
            .data(url)
            .memoryCacheKey(url)
            .placeholderMemoryCacheKey(url)
            .crossfade(true)
            .build(),
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
        loading = { CoverPlaceholder(contentDescription) },
        error = { CoverPlaceholder(contentDescription) },
      )
    }
  }
}

/** The tag the cover test finds; the grid and the detail page render many of these at once. */
const val CoverImageTag: String = "cover-image"

/** The tag the placeholder test finds when a cover has no URL to load. */
const val CoverImagePlaceholderTag: String = "cover-image-placeholder"

private const val COVER_ASPECT_RATIO = 2f / 3f

/**
 * A cover's stand-in: the same surface the box already paints, with one icon so an empty cover
 * still reads as a cover rather than as a hole. The icon carries [contentDescription], so the
 * placeholder announces the work it stands for instead of going silent.
 */
@Composable
private fun CoverPlaceholder(contentDescription: String) {
  Icon(
    imageVector = Icons.Filled.List,
    contentDescription = contentDescription,
    tint = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.size(32.dp).testTag(CoverImagePlaceholderTag),
  )
}
