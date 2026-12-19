package com.azusachino.hako.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.azusachino.hako.R
import com.azusachino.hako.accounts.label
import com.azusachino.hako.core.model.TrackerId

/**
 * AC-49's logo, Mihon's [TrackLogoIcon] shape: the tracker's brand drawable in a `48dp` square
 * clipped by `MaterialTheme.shapes.medium`. Bangumi's and AniList's brand vectors come from Mihon
 * (Apache-2.0, `refs/media-tracking-apps/mihon`); Hardcover has no brand drawable, so its fallback
 * carries the initial on a rounded square in its own color — the same shape, so the three rows read
 * as one family.
 */
@Composable
fun TrackerLogo(tracker: TrackerId, modifier: Modifier = Modifier) {
  val brand: Int? =
    when (tracker) {
      TrackerId.BANGUMI -> R.drawable.brand_bangumi
      TrackerId.ANILIST -> R.drawable.brand_anilist
      TrackerId.HARDCOVER -> null
    }
  if (brand != null) {
    Image(
      painter = painterResource(brand),
      contentDescription = tracker.label(),
      modifier = modifier.size(48.dp).clip(MaterialTheme.shapes.medium),
    )
  } else {
    InitialLogo(tracker, modifier)
  }
}

/** Hardcover's fallback: the initial on a rounded square in the tracker's own color. */
@Composable
private fun InitialLogo(tracker: TrackerId, modifier: Modifier = Modifier) {
  Surface(
    shape = MaterialTheme.shapes.medium,
    color = tracker.logoColor(),
    contentColor = Color.White,
    modifier = modifier.size(48.dp),
  ) {
    Box(contentAlignment = Alignment.Center) {
      Text(text = tracker.label().first().toString(), style = MaterialTheme.typography.titleLarge)
    }
  }
}

/** One color per tracker, so the fallback logo and any tinted use stay recognizable. */
fun TrackerId.logoColor(): Color =
  when (this) {
    TrackerId.BANGUMI -> Color(0xFFF48FB1)
    TrackerId.ANILIST -> Color(0xFF02A9FF)
    TrackerId.HARDCOVER -> Color(0xFF7B5E3B)
  }
