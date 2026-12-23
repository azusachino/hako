package com.azusachino.hako.accounts

import android.content.Intent
import android.net.Uri
import com.azusachino.hako.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * AC-84: [AuthRedirectActivity] owns the three `hako://` redirect filters, forwards only the three
 * known hosts to [MainActivity] with `FLAG_ACTIVITY_CLEAR_TOP or FLAG_ACTIVITY_SINGLE_TOP` and no
 * extras, drops unknown hosts/schemes, and finishes immediately.
 */
@RunWith(RobolectricTestRunner::class)
class AuthRedirectActivityTest {
  @Test
  fun forwardsKnownHostsToMainActivityWithClearTopSingleTopAndNoExtras() {
    val uris =
      listOf(
        Uri.parse("hako://anilist-auth#access_token=al-tok"),
        Uri.parse("hako://bangumi-auth?code=bgm-code&state=bgm-state"),
        Uri.parse(
          "hako://hardcover-auth?code=hc-code&state=hc-state&iss=https%3A%2F%2Fapi.hardcover.app",
        ),
      )

    for (uri in uris) {
      val incoming =
        Intent(Intent.ACTION_VIEW, uri).apply {
          putExtra("untrusted_extra", "must-not-be-copied")
        }
      val controller =
        Robolectric.buildActivity(AuthRedirectActivity::class.java, incoming).create()
      val activity = controller.get()

      val forwarded = shadowOf(activity).nextStartedActivity
      assertEquals(MainActivity::class.java.name, forwarded?.component?.className)
      assertEquals(
        Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
        forwarded?.flags,
      )
      assertEquals(uri, forwarded?.data)
      assertTrue(
        "forwarded intent must carry no extras",
        forwarded?.extras == null || forwarded.extras!!.isEmpty,
      )
      assertTrue("redirect activity must finish", activity.isFinishing)
      controller.destroy()
    }
  }

  @Test
  fun dropsUnknownHostWrongSchemeAndMissingData() {
    val ignored =
      listOf(
        Intent(Intent.ACTION_VIEW, Uri.parse("hako://unknown-host?code=123")),
        Intent(Intent.ACTION_VIEW, Uri.parse("https://bangumi-auth?code=123")),
        Intent(Intent.ACTION_VIEW),
      )

    for (incoming in ignored) {
      val controller =
        Robolectric.buildActivity(AuthRedirectActivity::class.java, incoming).create()
      val activity = controller.get()

      assertNull("unknown redirect must not be forwarded", shadowOf(activity).nextStartedActivity)
      assertTrue("redirect activity must finish", activity.isFinishing)
      controller.destroy()
    }
  }
}
