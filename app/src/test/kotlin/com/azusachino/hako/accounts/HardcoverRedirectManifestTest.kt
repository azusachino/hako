package com.azusachino.hako.accounts

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** AC-83: the manifest answers `hako://hardcover-auth` in [com.azusachino.hako.MainActivity]. */
@RunWith(RobolectricTestRunner::class)
class HardcoverRedirectManifestTest {
  @Test
  fun manifestAnswersTheHardcoverRedirect() {
    val context = RuntimeEnvironment.getApplication()
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(HardcoverRedirect.REDIRECT_URI))

    val handlers = context.packageManager.queryIntentActivities(intent, 0)

    assertTrue(
      "No activity answers ${HardcoverRedirect.REDIRECT_URI}",
      handlers.any { it.activityInfo.name.endsWith("MainActivity") },
    )
  }
}
