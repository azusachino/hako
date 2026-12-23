package com.azusachino.hako.accounts

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-39: the browser can come back to the app, so something in the manifest must answer
 * `hako://bangumi-auth`, the redirect registered at <https://bgm.tv/dev/app>. Source:
 * [How to Auth](https://github.com/bangumi/api/blob/master/docs-raw/How-to-Auth.md).
 */
@RunWith(RobolectricTestRunner::class)
class BangumiRedirectManifestTest {
  @Test
  fun manifestAnswersTheBangumiRedirect() {
    val context = RuntimeEnvironment.getApplication()
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(BangumiRedirect.REDIRECT_URI))

    val handlers = context.packageManager.queryIntentActivities(intent, 0)

    assertTrue(
      "No activity answers ${BangumiRedirect.REDIRECT_URI}",
      handlers.any { it.activityInfo.name.endsWith("AuthRedirectActivity") },
    )
  }
}
