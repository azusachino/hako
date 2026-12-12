package com.azusachino.hako

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import com.azusachino.hako.accounts.AniListAuth
import com.azusachino.hako.di.AppGraph
import com.azusachino.hako.home.HomeScreen
import com.slack.circuit.backstack.rememberSaveableBackStack
import com.slack.circuit.foundation.CircuitCompositionLocals
import com.slack.circuit.foundation.NavigableCircuitContent
import com.slack.circuit.foundation.rememberCircuitNavigator
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  private val graph: AppGraph by lazy { (application as HakoApplication).graph }

  private val scope = MainScope()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // AC-14: the six-hourly pull is registered once here; the one-shot pull for app start lives on
    // the home screen's presenter, which is where the app opens.
    graph.syncScheduler.ensurePeriodicPull()
    handleAniListRedirect(intent)
    setContent {
      MaterialTheme {
        CircuitCompositionLocals(graph.circuit) {
          val backStack = rememberSaveableBackStack(HomeScreen)
          val navigator = rememberCircuitNavigator(backStack)
          NavigableCircuitContent(navigator = navigator, backStack = backStack)
        }
      }
    }
  }

  /** `singleTop` sends the browser's redirect here instead of a second activity. */
  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleAniListRedirect(intent)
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
}
