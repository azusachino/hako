package com.azusachino.hako.shell

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
 * design.md §2 — Material 3's own motion system, which the owner asked for on 2026-12-21 after the
 * full-width opaque slide felt wrong on Settings ("plz follow best practice"). The patterns, values
 * and choreography below are the M3 spec's (m3.material.io → Styles → Motion → Transitions) as the
 * reference implementations define them (`MaterialSharedAxis`, `MaterialFadeThrough` and their
 * `FadeThroughProvider` in Material Components Android): Compose ships no `MaterialSharedAxis`, so
 * each is built from Compose's own enter/exit transitions.
 *
 * **Shared axis X** — every hierarchical push and pop (Settings → a section, Collection → item
 * detail, Search, any pushed screen). Both screens keep a relationship along the X axis: the
 * arriving screen slides in from +30dp (M3's shared-axis distance) while fading in; the leaving one
 * slides to −30dp while fading out — *not* the full-width slide this file used to make. The slide
 * runs the M3 directional 300ms with the emphasized pair (the arriving screen decelerates into
 * place on `EasingEmphasizedDecelerate`, the leaving one accelerates away on
 * `EasingEmphasizedAccelerate`). The alphas follow M3's fade-through choreography
 * (`FadeThroughProvider.FADE_THROUGH_THRESHOLD = 0.35`): the leaving screen fades out over the
 * first 35% of the duration (105ms) and the arriving one fades in over the remaining 65% (195ms),
 * so neither side fades for most of the move — the outgoing screen's earlier fade-in-delay blank
 * frames (`ux/p2/fr/nav-roundtrip.png`, fixed opaque on 060eccf) are now filled by the arriving
 * screen still sliding into place. Back reverses both sides exactly.
 *
 * **Fade through** — switching bottom-nav tabs, M3's guidance for top-level destinations: the
 * outgoing screen fades out over 90ms; the incoming fades in with a slight scale from 0.92 to 1
 * over the next 210ms, the scale on `EasingEmphasizedDecelerate` and the fades linear, matching
 * `MaterialFadeThrough` (start scale 0.92, no scale on disappear). The brief surface showing
 * between the two fades is the pattern's own design.
 *
 * **Predictive back** on pushed screens drives *the shared-axis pop*: the decorator holds the state
 * a pop would land on and, over Circuit's `PredictiveBackEventHandler` (the primitive its own
 * `circuitx-gesture-navigation` builds on, wired to the activity's navigation-event dispatcher),
 * seeks a `SeekableTransitionState` toward it as the gesture progresses — the 30dp shift and the
 * fade follow the finger because the seek fraction drives the same enter/exit transforms the
 * committed pop uses. A completed gesture pops for real; Circuit then derives no nav event (the
 * active screen is the one the seek already showed) and settles the remainder without transforms. A
 * cancelled gesture settles back the same way. `circuitx-gesture-navigation`'s
 * `GestureNavigationDecorationFactory` was considered first and rejected: on SDK 34+ it *replaces*
 * the transition spec with `NavigatorDefaults .forward/backward` (the slow overlapping fades this
 * lane exists to remove) and its `fallback` factory is used only below SDK 34 — it composes with
 * neither this decorator's spec nor any other custom one. The system-level predictive preview (the
 * screen shrinking and shifting at the gesture edge) needs the
 * `android:enableOnBackInvokedCallback` opt-in, set in the manifest.
 *
 * This runs through Circuit's own decoration API — the `AnimatedNavDecorator.Factory` its docs name
 * for customising `NavigableCircuitContent` — so nothing here hand-rolls an `AnimatedContent`, and
 * the transform's z-index is the target's stack depth, so the moving screens draw in a fixed order
 * with no flicker.
 *
 * **Shared-element covers (AC-86, design §2 & §14 slice 5)**: `SharedTransitionLayout` wraps
 * `NavigableCircuitContent` at both widths in `ShellUi`, and this decorator supplies the
 * `AnimatedVisibilityScope` and the single active cover key for the current parent-child flight via
 * [LocalCoverTransition]. Tapped card covers on Home, Collection, Explore and Search fly into the
 * detail poster on push, button back, and predictive back gestures while shared axis and
 * fade-through continue to drive everything else.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
internal class HakoNavDecoratorFactory(
  private val sharedTransitionScope: SharedTransitionScope,
  private val flightTracker: CoverFlightTracker,
  private val topBarMotion: TopBarMotion,
  private val animationsEnabled: Boolean,
) : AnimatedNavDecorator.Factory {
  override fun <T : NavArgument> create(): AnimatedNavDecorator<T, *> =
    HakoNavDecorator(sharedTransitionScope, flightTracker, topBarMotion, animationsEnabled)
}

/**
 * The shell's top bar while screens change (#86). The bar belongs to a tab's root page, so it
 * slides and fades with that page instead of leaving the layout at once; between two tabs it stays
 * still. The decorator derives it from the transition that moves the pages, so a held back gesture
 * drives both.
 */
@Stable
internal class TopBarMotion {
  /** Whether a root page is on screen, moving or not. */
  var shown by mutableStateOf(true)
    private set

  private var alpha by mutableStateOf<State<Float>?>(null)
  private var offsetPx by mutableStateOf<State<Float>?>(null)

  /** The bar's modifier; it reads the motion while drawing, so a frame recomposes nothing. */
  val modifier: Modifier = Modifier.graphicsLayer {
    alpha = this@TopBarMotion.alpha?.value ?: 1f
    translationX = offsetPx?.value ?: 0f
  }

  @Composable
  fun Follow(transition: Transition<out AnimatedNavState>, axisOffsetPx: Int) {
    shown = transition.currentState.navStack.isAtRoot || transition.targetState.navStack.isAtRoot
    alpha =
      transition.animateFloat(
        transitionSpec = {
          val arriving = targetState.navStack.isAtRoot
          when {
            sameTab() && arriving -> tween(IN_MILLIS, OUT_MILLIS, LinearEasing)
            sameTab() -> tween(OUT_MILLIS, easing = LinearEasing)
            arriving -> tween(FADE_IN_MILLIS, FADE_OUT_MILLIS, LinearEasing)
            else -> tween(FADE_OUT_MILLIS, easing = LinearEasing)
          }
        },
        label = "TopBarAlpha",
      ) {
        if (it.navStack.isAtRoot) 1f else 0f
      }
    offsetPx =
      transition.animateFloat(
        transitionSpec = {
          val arriving = targetState.navStack.isAtRoot
          when {
            sameTab() -> tween(AXIS_MILLIS, easing = if (arriving) Arriving else Leaving)
            // A tab change slides nothing: the bar moves aside only once it has faded out.
            else -> snap(if (arriving) 0 else FADE_OUT_MILLIS)
          }
        },
        label = "TopBarOffset",
      ) {
        if (it.navStack.isAtRoot) 0f else -axisOffsetPx.toFloat()
      }
  }

  private fun Transition.Segment<out AnimatedNavState>.sameTab(): Boolean =
    initialState.navStack.rootItem == targetState.navStack.rootItem
}

/** The space a tab's root page leaves for the shell's top bar, which is drawn over it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun topBarHeight(): Dp =
  TopAppBarDefaults.TopAppBarExpandedHeight +
    TopAppBarDefaults.windowInsets.asPaddingValues().calculateTopPadding()

private val NavStackList<out NavArgument>.isAtRoot: Boolean
  get() = !backwardItems.iterator().hasNext()

private val NavStackList<out NavArgument>.rootItem: NavArgument
  get() = backwardItems.lastOrNull() ?: active

/**
 * The M3 motion tokens this decorator implements: the shared-axis distance and durations, and
 * fade-through's 90/210ms split with its 0.92 incoming start scale — the values m3.material.io's
 * transitions page and the reference `MaterialSharedAxis`/`MaterialFadeThrough` ship.
 */
private const val AXIS_MILLIS = 300
private val AXIS_DISTANCE = 30.dp
private const val FADE_OUT_MILLIS = 90
private const val FADE_IN_MILLIS = 210
private const val FADE_IN_START_SCALE = 0.92f

/** M3's fade-through threshold: the outgoing alpha reaches 0 at 35% of the transition. */
private const val FADE_THRESHOLD = 0.35f
private const val OUT_MILLIS = (AXIS_MILLIS * FADE_THRESHOLD).toInt()
private const val IN_MILLIS = AXIS_MILLIS - OUT_MILLIS

/**
 * Material 3's emphasized easing pair for directional motion: the screen arriving decelerates into
 * place, the one leaving accelerates away.
 */
private val Arriving = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private val Leaving = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

/** One screen's position in the animation: the stack snapshot the transition sits between. */
private data class HakoNavState<T : NavArgument>(override val navStack: NavStackList<T>) :
  AnimatedNavState

@OptIn(InternalCircuitApi::class, ExperimentalSharedTransitionApi::class)
private class HakoNavDecorator<T : NavArgument>(
  private val sharedTransitionScope: SharedTransitionScope,
  private val flightTracker: CoverFlightTracker,
  private val topBarMotion: TopBarMotion,
  private val animationsEnabled: Boolean,
) : AnimatedNavDecorator<T, HakoNavState<T>> {
  private var navigator: Navigator = Navigator.NoOp

  private lateinit var seekable: SeekableTransitionState<HakoNavState<T>>

  /** The live back-gesture progress; a snapshot flow turns each value into a seek. */
  private var swipeProgress by mutableFloatStateOf(0f)

  /** The shared-axis slide distance in px, read off the density at composition time. */
  private var axisOffsetPx by mutableIntStateOf(0)

  /** The active shared-element cover key for the transition currently running or settled. */
  private var activeFlightKey by mutableStateOf<String?>(null)

  /** The screen record currently at the top of the nav stack (not a back-gesture preview). */
  private var activeRecord by mutableStateOf<T?>(null)

  override fun updateNavigator(navigator: Navigator) {
    this.navigator = navigator
  }

  override fun targetState(args: NavStackList<T>): HakoNavState<T> = HakoNavState(args)

  @Composable
  override fun updateTransition(args: NavStackList<T>): Transition<HakoNavState<T>> {
    flightTracker.syncStack(args)
    activeRecord = args.active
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

    axisOffsetPx = with(LocalDensity.current) { AXIS_DISTANCE.roundToPx() }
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
    val transition = rememberTransition(seekable, label = "HakoNav")
    topBarMotion.Follow(transition, axisOffsetPx)
    activeFlightKey =
      flightTracker.activeKeyFor(
        current = transition.currentState.navStack,
        target = transition.targetState.navStack,
      )
    LaunchedEffect(transition.isRunning, transition.currentState, transition.targetState, current) {
      if (
        !transition.isRunning &&
          transition.currentState == current &&
          transition.targetState == current
      ) {
        flightTracker.prune(args)
      }
    }
    return transition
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
      AnimatedNavEvent.Forward -> sharedAxis(push = true)
      AnimatedNavEvent.Pop,
      AnimatedNavEvent.Backward -> sharedAxis(push = false)
      AnimatedNavEvent.RootReset -> fadeThrough()
    }

  /**
   * M3 shared axis X: both screens keep the relationship along the X axis — the arriving one slides
   * [AXIS_DISTANCE] toward its place while the leaving one slides [AXIS_DISTANCE] away in the same
   * direction, over [AXIS_MILLIS] with the emphasized pair; the fades run M3's fade-through
   * choreography inside that window, the outgoing gone at [FADE_THRESHOLD] and the incoming filling
   * the rest. The transform's z-index is the target's stack depth, so the moving screens draw in a
   * fixed order — a push's incoming screen over the leaving one, a pop's leaving screen over the
   * root it uncovers.
   */
  private fun AnimatedContentTransitionScope<AnimatedNavState>.sharedAxis(
    push: Boolean,
  ): ContentTransform {
    val offset = axisOffsetPx
    val (slideEnter, slideExit) =
      if (push) {
        slideInHorizontally(tween(AXIS_MILLIS, easing = Arriving)) { offset } to
          slideOutHorizontally(tween(AXIS_MILLIS, easing = Leaving)) { -offset }
      } else {
        slideInHorizontally(tween(AXIS_MILLIS, easing = Arriving)) { -offset } to
          slideOutHorizontally(tween(AXIS_MILLIS, easing = Leaving)) { offset }
      }
    val depth = targetState.navStack.count().toFloat()
    return ContentTransform(
      slideEnter + fadeIn(tween(IN_MILLIS, delayMillis = OUT_MILLIS, easing = LinearEasing)),
      slideExit + fadeOut(tween(OUT_MILLIS, easing = LinearEasing)),
      depth,
      null,
    )
  }

  /**
   * M3 fade through for top-level (bottom-nav) destinations: the outgoing screen fades out over
   * [FADE_OUT_MILLIS]; the incoming fades in with a slight scale from [FADE_IN_START_SCALE] over
   * the next [FADE_IN_MILLIS], the scale decelerating into place and the fades linear —
   * `MaterialFadeThrough`'s choreography. The brief surface showing between the two fades is the
   * pattern's own design.
   */
  private fun fadeThrough(): ContentTransform =
    ContentTransform(
      fadeIn(tween(FADE_IN_MILLIS, delayMillis = FADE_OUT_MILLIS, easing = LinearEasing)) +
        scaleIn(
          tween(FADE_IN_MILLIS, delayMillis = FADE_OUT_MILLIS, easing = Arriving),
          initialScale = FADE_IN_START_SCALE,
        ),
      fadeOut(tween(FADE_OUT_MILLIS, easing = LinearEasing)),
    )

  @Composable
  override fun AnimatedContentScope.Decoration(
    targetState: HakoNavState<T>,
    innerContent: @Composable (T) -> Unit,
  ) {
    val isActiveScreen = targetState.navStack.active == activeRecord
    val coverTransition =
      remember(
        sharedTransitionScope,
        this,
        activeFlightKey,
        animationsEnabled,
        isActiveScreen,
        flightTracker,
      ) {
        CoverTransition(
          sharedTransitionScope = sharedTransitionScope,
          animatedVisibilityScope = this,
          activeKey = activeFlightKey,
          animationsEnabled = animationsEnabled,
          isActiveScreen = isActiveScreen,
          onArm = flightTracker::arm,
        )
      }
    CompositionLocalProvider(LocalCoverTransition provides coverTransition) {
      Box(
        if (targetState.navStack.isAtRoot) Modifier.padding(top = topBarHeight()) else Modifier,
        propagateMinConstraints = true,
      ) {
        innerContent(targetState.navStack.active)
      }
    }
  }
}
