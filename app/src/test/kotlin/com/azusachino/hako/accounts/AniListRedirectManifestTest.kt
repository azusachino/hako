package com.azusachino.hako.accounts

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-3: the browser can come back to the app, so something in the manifest must answer
 * `hako://anilist-auth`. AniList documents the redirect URI as the place the fragment returns to:
 * <https://docs.anilist.co/guide/auth/implicit>.
 */
@RunWith(RobolectricTestRunner::class)
class AniListRedirectManifestTest {
  @Test
  fun manifestAnswersTheAniListRedirect() {
    val context = RuntimeEnvironment.getApplication()
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(AniListAuth.REDIRECT_URI))

    val handlers = context.packageManager.queryIntentActivities(intent, 0)

    assertTrue(
      "No activity answers ${AniListAuth.REDIRECT_URI}",
      handlers.any { it.activityInfo.name.endsWith("AuthRedirectActivity") },
    )
  }
}
