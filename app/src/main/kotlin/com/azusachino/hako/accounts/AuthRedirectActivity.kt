package com.azusachino.hako.accounts

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.azusachino.hako.MainActivity

/**
 * AC-84: UI-less trampoline owning the three `hako://` OAuth redirect filters.
 *
 * When a browser without Auth Tab falls back to a Custom Tab inside hako's task, `MainActivity` is
 * beneath the Custom Tab so `singleTop` alone would launch a second `MainActivity`. Forwarding from
 * this activity with `FLAG_ACTIVITY_CLEAR_TOP or FLAG_ACTIVITY_SINGLE_TOP` clears the Custom Tab
 * above `MainActivity` and delivers the redirect to the existing `MainActivity.onNewIntent` (or
 * creates `MainActivity` if the process was gone).
 *
 * Forwards only the three known `hako://` hosts, copies no extras, and logs nothing.
 */
class AuthRedirectActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val incoming = intent
    val fromHistory =
      incoming != null && (incoming.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
    val data = incoming?.data
    if (!fromHistory && authRedirectTracker(data) != null) {
      val forward =
        Intent(this, MainActivity::class.java).apply {
          action = Intent.ACTION_VIEW
          setData(data)
          addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
      startActivity(forward)
    }
    finish()
  }
}
