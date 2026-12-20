package com.azusachino.hako.shell

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.slack.circuit.foundation.animation.AnimatedNavDecorator
import com.slack.circuit.foundation.animation.AnimatedNavEvent
import com.slack.circuit.foundation.animation.AnimatedNavState
import com.slack.circuit.foundation.internal.PredictiveBackEventHandler
import com.slack.circuit.runtime.InternalCircuitApi
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.navigation.NavArgument
import com.slack.circuit.runtime.navigation.NavStackList
import com.slack.circuit.runtime.navigation.navStackListOf
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs

/**
 * design.md §2 (slice 10) at the speed the owner's phone review of 2026-12-20 asked for — fast and
 * not overlapping. A push slides the incoming screen over the full width, fully opaque, while the
 * outgoing parallaxes a quarter toward the start, also opaque; the pop reverses both. Neither side
 * fades: the fix round on 060eccf's frame strip (`ux/p2/fr/nav-roundtrip.png`) caught the outgoing
 * screen's 90ms fade-out ending 120ms before the incoming one's delayed fade-in began, so every
 * push and pop showed ~2 frames with neither screen. A tab switch stays the ~150ms crossfade — both
 * fades run over the same window from t=0, so that one never blanks. This runs through Circuit's
 * own decoration API — the `AnimatedNavDecorator.Factory` its docs name for customising
 * `NavigableCircuitContent` — so nothing here hand-rolls an `AnimatedContent`.
 *
 * Predictive back on pushed screens drives *this* pop: the decorator holds the state a pop would
 * land on and, over Circuit's `PredictiveBackEventHandler` (the primitive its own
 * `circuitx-gesture-navigation` builds on, wired to the activity's navigation-event dispatcher),
 * seeks a `SeekableTransitionState` toward it as the gesture progresses — the slide follows the
 * finger because the seek fraction drives the same enter/exit transforms the committed pop uses. A
 * completed gesture pops for real; Circuit then derives no nav event (the active screen is the one
 * the seek already showed) and settles the remainder without transforms. A cancelled gesture
 * settles back the same way. `circuitx-gesture-navigation`'s `GestureNavigationDecorationFactory`
 * was considered first and rejected: on SDK 34+ it *replaces* the transition spec with
 * `NavigatorDefaults.forward/backward` (the slow overlapping fades this lane exists to remove) and
 * its `fallback` factory is used only below SDK 34 — it composes with neither this decorator's spec
 * nor any other custom one. The system-level predictive animation needs the
 * `android:enableOnBackInvokedCallback` opt-in, set in the manifest.
 *
 * Screens draw in stack order — the transform's z-index is the target's stack depth — so on a push
 * the incoming screen covers the parallaxing one and on a pop the leaving screen slides away on
 * top; every frame of every transition shows at least one screen.
 */
object HakoNavDecoratorFactory : AnimatedNavDecorator.Factory {
  override fun <T : NavArgument> create(): AnimatedNavDecorator<T, *> = HakoNavDecorator()
}

/** The transition lengths: Material's 300ms directional move and the owner's ~150ms crossfade. */
private const val SLIDE_MILLIS = 300
private const val CROSSFADE_MILLIS = 150

/**
 * Material 3's emphasized easing pair for directional motion: the screen arriving decelerates into
 * place, the one leaving accelerates away.
 */
private val Arriving = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private val Leaving = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

/** One screen's position in the animation: the stack snapshot the transition sits between. */
private data class HakoNavState<T : NavArgument>(override val navStack: NavStackList<T>) :
  AnimatedNavState

@OptIn(InternalCircuitApi::class)
private class HakoNavDecorator<T : NavArgument> : AnimatedNavDecorator<T, HakoNavState<T>> {
  private var navigator: Navigator = Navigator.NoOp

  private lateinit var seekable: SeekableTransitionState<HakoNavState<T>>

  /** The live back-gesture progress; a snapshot flow turns each value into a seek. */
  private var swipeProgress by mutableFloatStateOf(0f)

  override fun updateNavigator(navigator: Navigator) {
    this.navigator = navigator
  }

  override fun targetState(args: NavStackList<T>): HakoNavState<T> = HakoNavState(args)

  @Composable
  override fun updateTransition(args: NavStackList<T>): Transition<HakoNavState<T>> {
    val current = remember(args) { targetState(args) }
    // The state a pop would land on — what the gesture seeks toward and shows behind the sliding
    // screen. Null at a tab's root, where back leaves the app and the shell's own back handler
    // (composed before this one, so lower in the dispatcher) takes the event.
    val previous =
      remember(args) {
        val hasBackward = args.backwardItems.iterator().hasNext()
        if (hasBackward) {
          val forward = listOf(args.active) + args.forwardItems
          val backward = args.backwardItems.drop(1)
          targetState(navStackListOf(forward, args.backwardItems.first(), backward))
        } else null
      }

    seekable = remember { SeekableTransitionState(current) }

    LaunchedEffect(current) { settle(current) }

    LaunchedEffect(previous, current) {
      if (previous != null) {
        snapshotFlow { swipeProgress }
          .collect { progress ->
            if (progress != 0f) {
              try {
                seekable.seekTo(fraction = abs(progress), targetState = previous)
              } catch (_: CancellationException) {
                // The next progress value seeks again from wherever the seek stopped.
              }
            }
          }
      }
    }

    PredictiveBackEventHandler(
      isEnabled = previous != null,
      onBackProgress = { progress, _ -> swipeProgress = progress },
      onBackCancelled = { settle(current) },
      onBackCompleted = { navigator.pop() },
    )
    return rememberTransition(seekable, label = "HakoNav")
  }

  /** Settles the transition onto [current], ending any seek or in-flight animation. */
  private suspend fun settle(current: HakoNavState<T>) {
    swipeProgress = 0f
    seekable.animateTo(current)
  }

  override fun AnimatedContentTransitionScope<AnimatedNavState>.transitionSpec(
    animatedNavEvent: AnimatedNavEvent,
  ): ContentTransform =
    when (animatedNavEvent) {
      AnimatedNavEvent.GoTo,
      AnimatedNavEvent.Forward -> slide(push = true)
      AnimatedNavEvent.Pop,
      AnimatedNavEvent.Backward -> slide(push = false)
      AnimatedNavEvent.RootReset ->
        fadeIn(tween(CROSSFADE_MILLIS, easing = LinearEasing)) togetherWith
          fadeOut(tween(CROSSFADE_MILLIS, easing = LinearEasing))
    }

  /**
   * The directional move, with no fade on either side: on a push the incoming screen slides from
   * the end, fully opaque, over the outgoing screen parallaxing a quarter toward the start; the pop
   * reverses both. The transform's z-index is the target's stack depth, so the sliding screen
   * always draws over the one it covers — a push's incoming screen over the parallaxing one, a
   * pop's leaving screen over the root it uncovers — and no frame of the transition is blank.
   */
  private fun AnimatedContentTransitionScope<AnimatedNavState>.slide(
    push: Boolean,
  ): ContentTransform {
    val (enter, exit) =
      if (push) {
        slideInHorizontally(tween(SLIDE_MILLIS, easing = Arriving)) { it } to
          slideOutHorizontally(tween(SLIDE_MILLIS, easing = Leaving)) { -it / 4 }
      } else {
        slideInHorizontally(tween(SLIDE_MILLIS, easing = Arriving)) { -it / 4 } to
          slideOutHorizontally(tween(SLIDE_MILLIS, easing = Leaving)) { it }
      }
    val depth = targetState.navStack.count().toFloat()
    return ContentTransform(enter, exit, depth, null)
  }

  @Composable
  override fun AnimatedContentScope.Decoration(
    targetState: HakoNavState<T>,
    innerContent: @Composable (T) -> Unit,
  ) {
    innerContent(targetState.navStack.active)
  }
}
