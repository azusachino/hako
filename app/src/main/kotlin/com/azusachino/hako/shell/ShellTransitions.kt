package com.azusachino.hako.shell

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import com.slack.circuit.foundation.animation.AnimatedNavDecorator
import com.slack.circuit.foundation.animation.AnimatedNavEvent
import com.slack.circuit.foundation.animation.AnimatedNavState
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.navigation.NavArgument
import com.slack.circuit.runtime.navigation.NavStackList

/**
 * design.md §2 (slice 10) at the speed the owner's phone review of 2026-12-20 asked for — fast and
 * not overlapping: a push slides the incoming screen in from the end with a short fade while the
 * outgoing parallaxes a quarter toward the start (Material motion, reversed on pop), and a tab
 * switch is a ~150ms crossfade with no slide. The detail page's slow cross-fade in which both
 * screens stayed visible was Circuit's own default transition; this replaces it through Circuit's
 * own decoration API — the `AnimatedNavDecorator.Factory` its docs name for customising
 * `NavigableCircuitContent` — so nothing here hand-rolls an `AnimatedContent`.
 *
 * Predictive back on pushed screens is Circuit's `rememberCircuitNavigator` back handler over the
 * same animated pop: a committed back gesture runs the pop slide, a cancelled one leaves the pushed
 * screen where it was; the system-level predictive animation is on by default at targetSdk 36+.
 * Screens draw in stack order — the transform's z-index is the target's stack depth — so on a push
 * the incoming screen covers the parallaxing one and on a pop the leaving screen slides away on
 * top.
 */
object HakoNavDecoratorFactory : AnimatedNavDecorator.Factory {
  override fun <T : NavArgument> create(): AnimatedNavDecorator<T, *> = HakoNavDecorator()
}

/** The transition lengths: Material's 300ms directional move and the owner's ~150ms crossfade. */
private const val SLIDE_MILLIS = 300
private const val FADE_MILLIS = 90
private const val FADE_DELAY_MILLIS = 210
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

private class HakoNavDecorator<T : NavArgument> : AnimatedNavDecorator<T, HakoNavState<T>> {
  override fun updateNavigator(navigator: Navigator) {
    // The decorator draws transitions; the shell's own navigators drive them.
  }

  override fun targetState(args: NavStackList<T>): HakoNavState<T> = HakoNavState(args)

  @Composable
  override fun updateTransition(args: NavStackList<T>): Transition<HakoNavState<T>> =
    updateTransition(targetState(args))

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
   * The directional move: on a push the incoming screen slides from the end while fading in over
   * its last third, over the outgoing screen parallaxing a quarter toward the start and fading out
   * at once; the pop reverses both. The transform's z-index is the target's stack depth, so the
   * sliding screen always draws over the one it covers — a push's incoming screen over the
   * parallaxing one, a pop's leaving screen over the root it uncovers — and neither transition
   * blends two half-transparent screens, the overlap the owner's phone review called out.
   */
  private fun AnimatedContentTransitionScope<AnimatedNavState>.slide(
    push: Boolean,
  ): ContentTransform {
    val (enter, exit) =
      if (push) {
        slideInHorizontally(tween(SLIDE_MILLIS, easing = Arriving)) { it } +
          fadeIn(tween(FADE_MILLIS, FADE_DELAY_MILLIS, easing = LinearEasing)) to
          slideOutHorizontally(tween(SLIDE_MILLIS, easing = Leaving)) { -it / 4 } +
            fadeOut(tween(FADE_MILLIS, easing = LinearEasing))
      } else {
        slideInHorizontally(tween(SLIDE_MILLIS, easing = Arriving)) { -it / 4 } +
          fadeIn(tween(FADE_MILLIS, FADE_DELAY_MILLIS, easing = LinearEasing)) to
          slideOutHorizontally(tween(SLIDE_MILLIS, easing = Leaving)) { it } +
            fadeOut(tween(FADE_MILLIS, easing = LinearEasing))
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
