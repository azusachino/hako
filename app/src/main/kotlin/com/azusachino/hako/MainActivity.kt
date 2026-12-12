package com.azusachino.hako

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.azusachino.hako.accounts.AniListAuth
import com.azusachino.hako.accounts.BangumiRedirect
import com.azusachino.hako.di.AppGraph
import com.azusachino.hako.shell.ShellScreen
import com.azusachino.hako.ui.theme.HakoTheme
import com.azusachino.hako.ui.theme.appearance
import com.slack.circuit.foundation.CircuitCompositionLocals
import com.slack.circuit.foundation.CircuitContent
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class MainActivity : ComponentActivity() {
  private val graph: AppGraph by lazy { (application as HakoApplication).graph }

  private val scope = MainScope()

  override fun onCreate(savedInstanceState: Bundle?) {
    // AC-35: the app draws behind the system bars, and every screen pads for them itself.
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)
    // AC-14: the six-hourly pull is registered once here; the one-shot pull for app start lives on
    // the Library tab's presenter, which is where the app opens.
    graph.syncScheduler.ensurePeriodicPull()
    handleAniListRedirect(intent)
    handleBangumiRedirect(intent)
    // AC-45: the stored appearance is read before the first composition, so a cold start opens in
    // the owner's preset and mode instead of drawing the default and switching a frame later.
    val stored = runBlocking { graph.settingsStore.settings.first() }
    setContent {
      // AC-44 and AC-45: and from here on every write reaches this call as a new value, so the
      // preset, the mode and Pure black change without a restart.
      val settings by graph.settingsStore.settings.collectAsState(stored)
      HakoTheme(appearance = settings.appearance()) {
        CircuitCompositionLocals(graph.circuit) {
          // AC-28: the shell is the app's only screen; it draws the bottom navigation bar over the
          // selected destination's own back stack.
          CircuitContent(screen = ShellScreen, modifier = Modifier.fillMaxSize())
        }
      }
    }
  }

  /** `singleTop` sends the browser's redirect here instead of a second activity. */
  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleAniListRedirect(intent)
    handleBangumiRedirect(intent)
  }

  override fun onDestroy() {
    scope.cancel()
    super.onDestroy()
  }

  /**
   * AC-3: the implicit grant returns `hako://anilist-auth#access_token=...`; the token is validated
   * with AniList's `viewer` before it is stored, exactly like a pasted one.
   */
  private fun handleAniListRedirect(intent: Intent?) {
    val data = intent?.data ?: return
    if (data.scheme != AniListAuth.REDIRECT_SCHEME) return
    if (data.host != AniListAuth.REDIRECT_HOST) return
    scope.launch { graph.accountSignIn.signInWithRedirect(data.fragment) }
  }

  /**
   * AC-39: Bangumi's authorization code grant returns `hako://bangumi-auth?code=...&state=...`; the
   * code is exchanged, and the `state` decides whether it is exchanged at all. The tokens are
   * stored by `AccountSignIn` only after Bangumi's `viewer` accepted the access token.
   */
  private fun handleBangumiRedirect(intent: Intent?) {
    val data = intent?.data ?: return
    if (data.scheme != BangumiRedirect.REDIRECT_SCHEME) return
    if (data.host != BangumiRedirect.REDIRECT_HOST) return
    scope.launch { graph.accountSignIn.signInWithBangumiRedirect(data.query) }
  }
}
