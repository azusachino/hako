package com.azusachino.hako.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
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
import coil3.SingletonImageLoader
import coil3.compose.SubcomposeAsyncImage
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.azusachino.hako.shell.sharedCover
import java.net.URI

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

  BoxWithConstraints(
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
        model = cardCoverRequest(LocalContext.current, url, constraints.maxWidth),
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
        loading = { CoverPlaceholder(contentDescription) },
        error = { CoverPlaceholder(contentDescription) },
      )
    }
  }
}

/**
 * AC-97: the address a card loads for a stored cover. Bangumi's original (`large`) art is about 339
 * KB where a card needs about 60 KB, so Bangumi's own `common` (`/r/400/`) and `medium` (`/r/800/`)
 * forms serve cards, the wider form once the drawn card passes 400 px. Every other address —
 * AniList, Hardcover, one already under `/r/`, null, blank or unparsable — is returned unchanged.
 * The API documents both sizes: <https://bangumi.github.io/api/>, `Images`.
 */
fun cardCoverUrl(url: String?, cardWidthPx: Int): String? {
  if (url.isNullOrBlank()) return url
  val uri =
    try {
      URI(url)
    } catch (_: Exception) {
      return url
    }
  if (uri.scheme != "https" || uri.host != "lain.bgm.tv") return url
  val path = uri.rawPath ?: return url
  if (!path.startsWith("/pic/cover/l/")) return url
  val size = if (cardWidthPx > CARD_WIDE_PX) "800" else "400"
  return "https://lain.bgm.tv/r/$size$path" +
    (uri.rawQuery?.let { "?$it" } ?: "") +
    (uri.rawFragment?.let { "#$it" } ?: "")
}

/**
 * AC-97: the memory-cache key a card's cover bitmap lives under, following the address the card
 * loads. Bangumi then has one key for the 400 image and one for the 800, and every other address
 * has one key at every card width.
 */
fun cardCoverMemoryKey(url: String, cardWidthPx: Int): String =
  "card:${cardCoverUrl(url, cardWidthPx)}"

/** The memory-cache key the detail page's full cover lives under, never the card's key. */
fun fullCoverMemoryKey(url: String): String = "full:$url"

/**
 * AC-97: the card image memory holds for [url], wider first, or null when it holds neither. The
 * detail page uses this as its placeholder key so opening a work from any screen at any grid size
 * starts from the cached card image, without sharing the full cover's key.
 */
fun cardCoverPlaceholderMemoryKey(memoryCache: MemoryCache?, url: String): String? {
  if (memoryCache == null) return null
  val wide = cardCoverMemoryKey(url, CARD_WIDE_PX + 1)
  val narrow = cardCoverMemoryKey(url, CARD_WIDE_PX)
  return listOf(wide, narrow).distinct().firstOrNull { key ->
    memoryCache.get(MemoryCache.Key(key)) != null
  }
}

/** The one card request builder: the card address, the card memory key and the crossfade. */
fun cardCoverRequest(context: Context, url: String, cardWidthPx: Int): ImageRequest =
  ImageRequest.Builder(context)
    .data(cardCoverUrl(url, cardWidthPx))
    .memoryCacheKey(cardCoverMemoryKey(url, cardWidthPx))
    .placeholderMemoryCacheKey(
      cardCoverPlaceholderMemoryKey(SingletonImageLoader.get(context).memoryCache, url),
    )
    .crossfade(true)
    .build()

/** The tag the cover test finds; the grid and the detail page render many of these at once. */
const val CoverImageTag: String = "cover-image"

/** The tag the placeholder test finds when a cover has no URL to load. */
const val CoverImagePlaceholderTag: String = "cover-image-placeholder"

private const val COVER_ASPECT_RATIO = 2f / 3f

/** The viewport width above which a card asks Bangumi for its 800px `medium` image. */
private const val CARD_WIDE_PX = 400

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
