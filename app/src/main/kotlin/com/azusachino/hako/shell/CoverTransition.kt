package com.azusachino.hako.shell

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import com.slack.circuit.runtime.navigation.NavArgument
import com.slack.circuit.runtime.navigation.NavStack
import com.slack.circuit.runtime.navigation.NavStackList

/**
 * AC-86's proof seam: the active shared-element key this cover currently holds. Absent when no
 * flight is active, when this card was not the one tapped, when animations are removed, or outside
 * the shell.
 */
val SharedCoverKey = SemanticsPropertyKey<String>("SharedCoverKey")

/**
 * AC-86: the shell's shared-element cover transition — one `SharedTransitionScope` from the shell's
 * `SharedTransitionLayout`, one `AnimatedVisibilityScope` from [HakoNavDecorator]'s
 * `AnimatedContent`, the single [activeKey] for the current parent-child flight, and whether system
 * animations are enabled.
 *
 * Outside the shell (tests, previews, screenshots) [LocalCoverTransition] is `null`, and
 * [Modifier.sharedCover] does nothing.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
class CoverTransition
internal constructor(
  val sharedTransitionScope: SharedTransitionScope,
  val animatedVisibilityScope: AnimatedVisibilityScope,
  val activeKey: String?,
  val animationsEnabled: Boolean,
  val isActiveScreen: Boolean = true,
  private val onArm: (String) -> Unit,
) {
  /** Arms [key] as the one card cover allowed to fly into the next pushed screen. */
  fun arm(key: String) {
    onArm(key)
  }
}

/** Provides [CoverTransition] inside the shell; `null` outside it so [sharedCover] is a no-op. */
val LocalCoverTransition = compositionLocalOf<CoverTransition?> { null }

/**
 * AC-86: attaches Compose's `sharedElement` to this cover when [key] matches the shell's active
 * flight and animations are enabled, clipping the overlay to [shape] so rounded corners stay intact
 * in flight. Outside the shell, when animations are removed, or on any card other than the one
 * tapped, this modifier does nothing.
 *
 * Place this before `.clip(shape)` and `.background(...)` per the Compose shared-element guide.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedCover(key: String?, shape: Shape): Modifier {
  val transition = LocalCoverTransition.current ?: return this
  if (!transition.animationsEnabled || key == null || key != transition.activeKey) return this
  return with(transition.sharedTransitionScope) {
    this@sharedCover.sharedElement(
        sharedContentState = rememberSharedContentState(key = key),
        animatedVisibilityScope = transition.animatedVisibilityScope,
        clipInOverlayDuringTransition = OverlayClip(shape),
      )
      .semantics { this[SharedCoverKey] = key }
  }
}

/**
 * Tracks one cover flight per pushed nav-stack record so only the tapped card and its destination
 * poster ever participate, even when the same work appears twice on screen (Explore's calendar row
 * and its trending grid). Opening a screen without tapping a card (deep link, Stats recent log,
 * Related works) records no flight and falls back to the shell's shared-axis transition.
 */
internal class CoverFlightTracker {
  private var pendingKey: String? = null
  private var lastActiveKey: String? = null
  private var knownKeys: Set<String> = emptySet()
  private val flights = mutableStateMapOf<String, String>()

  fun arm(key: String) {
    pendingKey = key
  }

  fun syncStack(navStack: NavStackList<out NavArgument>) {
    val activeKey = navStack.active.recordKey()
    val stackKeys = buildSet {
      add(activeKey)
      navStack.backwardItems.forEach { add(it.recordKey()) }
      navStack.forwardItems.forEach { add(it.recordKey()) }
    }
    if (activeKey != lastActiveKey) {
      if (activeKey !in knownKeys) {
        pendingKey?.let { flights[activeKey] = it }
      }
      pendingKey = null
      lastActiveKey = activeKey
    }
    knownKeys = stackKeys
  }

  /**
   * The active flight key for the transition between [current] and [target]: only a direct
   * parent-child push/pop (or a settled pushed screen) carries a flight; tab switches and screen
   * replacements carry none.
   */
  fun activeKeyFor(
    current: NavStackList<out NavArgument>,
    target: NavStackList<out NavArgument>,
  ): String? {
    val currentKey = current.active.recordKey()
    val targetKey = target.active.recordKey()
    return when {
      currentKey == targetKey -> flights[currentKey]
      target.backwardItems.firstOrNull()?.recordKey() == currentKey -> flights[targetKey]
      current.backwardItems.firstOrNull()?.recordKey() == targetKey -> flights[currentKey]
      else -> null
    }
  }

  /** Drops flights for records that are no longer on the stack once the transition settles. */
  fun prune(navStack: NavStackList<out NavArgument>) {
    val keep = buildSet {
      add(navStack.active.recordKey())
      navStack.backwardItems.forEach { add(it.recordKey()) }
      navStack.forwardItems.forEach { add(it.recordKey()) }
    }
    flights.keys.retainAll(keep)
  }

  private fun NavArgument.recordKey(): String = (this as? NavStack.Record)?.key ?: screen.toString()
}

/**
 * AC-86: respects Android's "Remove animations" accessibility setting, which sets
 * `Settings.Global.ANIMATOR_DURATION_SCALE` to `0`.
 */
@Composable
internal fun rememberAnimationsEnabled(): Boolean {
  val context = LocalContext.current
  var enabled by remember(context) { mutableStateOf(animationsEnabled(context)) }
  DisposableEffect(context) {
    val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
    val observer =
      object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
          enabled = animationsEnabled(context)
        }
      }
    context.contentResolver.registerContentObserver(uri, false, observer)
    enabled = animationsEnabled(context)
    onDispose { context.contentResolver.unregisterContentObserver(observer) }
  }
  return enabled
}

private fun animationsEnabled(context: Context): Boolean =
  Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) >
    0f
