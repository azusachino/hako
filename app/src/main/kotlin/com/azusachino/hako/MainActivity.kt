package com.azusachino.hako

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.browser.auth.AuthTabIntent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.azusachino.hako.accounts.AUTH_REDIRECT_SCHEME
import com.azusachino.hako.accounts.AuthTabOpener
import com.azusachino.hako.accounts.LocalAuthTabOpener
import com.azusachino.hako.accounts.authRedirectTracker
import com.azusachino.hako.accounts.redirectDigest
import com.azusachino.hako.core.model.TrackerId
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

  /**
   * AC-84: the tracker whose Auth Tab is currently open, persisted across recreation so a
   * verification failure result still names the right tracker.
   */
  private var pendingAuthTabTracker: TrackerId? = null

  /**
   * AC-84: SHA-256 digest of the last redirect intent handled by this activity, persisted in
   * `savedInstanceState` so activity recreation (including after process death) never re-handles an
   * old redirect intent or stores a raw token/code in the saved bundle.
   */
  private var lastHandledRedirectDigest: String? = null

  /**
   * AC-84: one Auth Tab launcher registered once before the activity starts, shared by both
   * Settings → Trackers and Accounts.
   */
  private val authTabLauncher: ActivityResultLauncher<Intent> =
    AuthTabIntent.registerActivityResultLauncher(this) { result ->
      val tracker = pendingAuthTabTracker
      pendingAuthTabTracker = null
      scope.launch {
        graph.accountSignIn.handleAuthTabResult(result.resultCode, result.resultUri, tracker)
      }
    }

  private val authTabOpener = AuthTabOpener { tracker, url -> openAuthTab(tracker, url) }

  override fun onCreate(savedInstanceState: Bundle?) {
    // AC-35: the app draws behind the system bars, and every screen pads for them itself.
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)
    pendingAuthTabTracker =
      savedInstanceState?.getString(STATE_PENDING_AUTH_TAB_TRACKER)?.let { name ->
        TrackerId.entries.firstOrNull { it.name == name }
      }
    lastHandledRedirectDigest = savedInstanceState?.getString(STATE_HANDLED_REDIRECT_DIGEST)
    handleRedirectIntent(intent)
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
      CompositionLocalProvider(LocalAuthTabOpener provides authTabOpener) {
        HakoTheme(appearance = appearance, systemDark = systemDark) {
          CircuitCompositionLocals(graph.circuit) {
            // AC-28: the shell is the app's only screen; it draws the bottom navigation bar over
            // the selected destination's own back stack.
            CircuitContent(screen = ShellScreen, modifier = Modifier.fillMaxSize())
          }
        }
      }
    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    pendingAuthTabTracker?.let { outState.putString(STATE_PENDING_AUTH_TAB_TRACKER, it.name) }
    lastHandledRedirectDigest?.let { outState.putString(STATE_HANDLED_REDIRECT_DIGEST, it) }
  }

  /** `singleTop` sends the browser's redirect here instead of a second activity. */
  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleRedirectIntent(intent)
  }

  override fun onDestroy() {
    scope.cancel()
    super.onDestroy()
  }

  /**
   * AC-84: launches [url] in an Auth Tab for scheme `hako`, catching [ActivityNotFoundException]
   * when no browser is installed so the screen shows a message instead of crashing.
   */
  internal fun openAuthTab(
    tracker: TrackerId,
    url: String,
    launcher: () -> Unit = {
      AuthTabIntent.Builder().build().launch(authTabLauncher, Uri.parse(url), AUTH_REDIRECT_SCHEME)
    },
  ) {
    pendingAuthTabTracker = tracker
    try {
      launcher()
    } catch (_: ActivityNotFoundException) {
      pendingAuthTabTracker = null
      graph.accountSignIn.reportNoBrowser(tracker)
    }
  }

  /**
   * AC-84: single redirect intent entry point for `onCreate` and `onNewIntent`. Picks the tracker
   * by host inside [com.azusachino.hako.accounts.AccountSignIn.handleRedirectUri], skips intents
   * replayed from history or across activity recreation, and logs nothing of the URI.
   */
  private fun handleRedirectIntent(intent: Intent?) {
    if (intent == null) return
    if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
    val data = intent.data ?: return
    if (authRedirectTracker(data) == null) return
    val digest = redirectDigest(data)
    if (digest == lastHandledRedirectDigest) return
    lastHandledRedirectDigest = digest
    scope.launch { graph.accountSignIn.handleRedirectUri(data) }
  }

  private companion object {
    const val STATE_PENDING_AUTH_TAB_TRACKER = "hako.pending_auth_tab_tracker"

    const val STATE_HANDLED_REDIRECT_DIGEST = "hako.handled_redirect_digest"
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
