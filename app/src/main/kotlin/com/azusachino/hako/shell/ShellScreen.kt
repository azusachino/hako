package com.azusachino.hako.shell

import androidx.annotation.DrawableRes
import com.azusachino.hako.R
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.Library
import com.azusachino.hako.explore.ExploreScreen
import com.azusachino.hako.home.HomeScreen
import com.azusachino.hako.settings.SettingsScreen
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.navigation.NavStack
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-57's five destinations, in the bar and rail's order (the owner's decision of 2026-12-19, after
 * Search and Settings kept rendering under another tab's title). Each is the root of its own back
 * stack: Home is the active desk, Collection the full shelf, Explore the Bangumi trending grid
 * (design.md §5.1, §14 slice 1) with Global Search above it from the tab's top-bar glyph, Stats the
 * activity read, and Settings the index of its six sections — a section's own screen is pushed
 * above it on the Settings tab's stack, with its back arrow and title. [icon] is the app's own
 * vector drawable, a Material glyph.
 */
enum class Destination(
  val screen: Screen,
  val label: String,
  @field:DrawableRes val icon: Int,
) {
  HOME(HomeScreen, "Home", R.drawable.ic_nav_home),
  COLLECTION(CollectionScreen, "Collection", R.drawable.ic_nav_library),
  EXPLORE(ExploreScreen, "Explore", R.drawable.ic_nav_explore),
  STATS(StatsScreen, "Stats", R.drawable.ic_nav_stats),
  SETTINGS(SettingsScreen, "Settings", R.drawable.ic_nav_settings);

  companion object {
    /** The destination a root screen belongs to, or `null` for a screen pushed above one. */
    fun of(screen: Screen?): Destination? = entries.firstOrNull { it.screen == screen }
  }
}

/**
 * AC-37's overall sync state, as the top-bar pill reads it out of the repository's library. As the
 * owner's phone review of 2026-12-20 reshaped it: *failed* only for a failure that needs the owner
 * — rule 10's signed-out 401 or a rejected write; *retrying* while every failure is transient
 * (rate-limited, network) and a retry is due; *pending* while writes are owed and none has failed;
 * *synced* otherwise. The pill itself is hidden when no tracker is signed in (`State.signedIn`).
 */
enum class SyncPill(val label: String) {
  SYNCED("Synced"),
  PENDING("Pending"),
  RETRYING("Retrying"),
  FAILED("Failed");

  companion object {
    /** The pill for [library]'s owed writes and rule 10's signed-out trackers. */
    fun of(library: Library): SyncPill {
      val owed =
        library.items.flatMap { item ->
          item.links.mapNotNull { link -> link.owed?.let { link.tracker to it } }
        }
      return when {
        owed.any { (tracker, write) ->
          tracker in library.signedOut ||
            write.failure == TrackerFailure.Unauthorized ||
            write.failure is TrackerFailure.Rejected
        } -> FAILED
        owed.any { (_, write) ->
          write.failure == TrackerFailure.Transient ||
            write.failure is TrackerFailure.BadAnswer ||
            write.failure is TrackerFailure.RateLimited
        } -> RETRYING
        owed.isNotEmpty() -> PENDING
        else -> SYNCED
      }
    }
  }
}

/**
 * AC-57's shell: the adaptive bar or rail, the flat top bar, and the content between them. The
 * presenter owns the [navStack] the five destinations share, so a tab switch, a reselect and the
 * overall sync state are things a test can read; the Ui wraps the same stack in Circuit's
 * interactive navigator. Search and Settings are reached by selecting their tabs, from the bar or
 * through [switchTab] — never pushed above another tab, which is what put them under its title.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object ShellScreen : Screen {
  data class State(
    /** AC-57: the tab the stack's root belongs to while that tab is showing. */
    val selected: Destination,
    /** AC-37: the overall sync state the top-bar pill shows. */
    val sync: SyncPill,
    /** AC-37 (2026-12-20): the trackers with a stored token; the pill hides when this is empty. */
    val signedIn: Set<TrackerId> = emptySet(),
    /** AC-37 (2026-12-20): the library the pill's per-tracker sheet reads its lines out of. */
    val library: Library = Library(),
    /** AC-57: the one Circuit nav stack every tab runs over. */
    val navStack: NavStack<out NavStack.Record>,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  sealed interface Event : CircuitUiEvent {
    /** AC-57: a tab was tapped; the same tab again pops it back to its root. */
    data class Select(val destination: Destination) : Event

    /** AC-37: the pill sheet's *Sync now*; a pull and an outbox drain run now. */
    data object Sync : Event
  }
}
