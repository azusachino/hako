package com.azusachino.hako

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.azusachino.hako.accounts.AniListAuth
import com.azusachino.hako.accounts.BangumiRedirect
import com.azusachino.hako.accounts.HardcoverRedirect
import com.azusachino.hako.di.AppGraph
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.shell.ShellScreen
import com.azusachino.hako.sync.PeriodicPullScheduling
import com.azusachino.hako.ui.theme.AppNightMode
import com.azusachino.hako.ui.theme.HakoTheme
import com.azusachino.hako.ui.theme.appearance
import com.azusachino.hako.ui.theme.isDark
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
    handleAniListRedirect(intent)
    handleBangumiRedirect(intent)
    handleHardcoverRedirect(intent)
    // AC-48 and AC-45: one read of the settings file, before the activity draws. The stored Sync
    // settings schedule the periodic pull — an interval the owner chose is kept, and an *off* that
    // cancelled the request stays cancelled — and the same read is the appearance this cold start
    // draws with, so it does not flash the default scheme and switch a frame later.
    val stored = runBlocking {
      applyStoredSyncSchedule(
        graph.settingsStore,
        graph.periodicPullScheduling,
        graph.appNightMode,
      )
    }
    setContent {
      // AC-44 and AC-45: and from here on every write reaches this call as a new value, so the
      // preset, the mode and Pure black change without a restart.
      val settings by graph.settingsStore.settings.collectAsState(stored)
      val appearance = settings.appearance()
      val systemDark = isSystemInDarkTheme()
      val dark = appearance.isDark(systemDark)
      // AC-81: persist any mode change to UiModeManager so the next cold start's launch window
      // matches before the process runs; AppNightMode skips no-op repeats.
      LaunchedEffect(settings.themeMode) { graph.appNightMode.apply(settings.themeMode) }
      // AC-81: status and navigation bar icon contrast follows the app's effective mode, not only
      // the system's.
      LaunchedEffect(dark) {
        val style =
          if (dark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
          } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
          }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
      }
      HakoTheme(appearance = appearance, systemDark = systemDark) {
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
    handleHardcoverRedirect(intent)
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

  /**
   * AC-83: Hardcover's authorization code + PKCE grant returns
   * `hako://hardcover-auth?code=...&state=...&iss=...`.
   */
  private fun handleHardcoverRedirect(intent: Intent?) {
    val data = intent?.data ?: return
    if (data.scheme != HardcoverRedirect.REDIRECT_SCHEME) return
    if (data.host != HardcoverRedirect.REDIRECT_HOST) return
    scope.launch { graph.accountSignIn.signInWithHardcoverRedirect(data.query) }
  }
}

/**
 * AC-48: the cold start's periodic pull is the stored Sync settings, applied through the same
 * [PeriodicPullScheduling] the Sync screen writes through. Without this the start enqueued the
 * six-hourly default and an *off* the owner chose came back on the next launch.
 *
 * It answers the settings it read as well, so the activity reads the file once for both the
 * schedule and the appearance.
 */
internal suspend fun applyStoredSyncSchedule(
  store: SettingsStore,
  scheduling: PeriodicPullScheduling,
  nightMode: AppNightMode? = null,
): Settings {
  val stored = store.settings.first()
  scheduling.apply(stored)
  nightMode?.apply(stored.themeMode)
  return stored
}
