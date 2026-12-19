package com.azusachino.hako.shell

import androidx.annotation.DrawableRes
import com.azusachino.hako.R
import com.azusachino.hako.data.Library
import com.azusachino.hako.home.HomeScreen
import com.azusachino.hako.search.SearchScreen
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
 * stack: Home is the active desk, Collection the full shelf, Explore hosts Global Search until a
 * later slice adds the popular and calendar sections, Stats the activity read, and Settings the
 * index of its six sections — a section's own screen is pushed above it on the Settings tab's
 * stack, with its back arrow and title. [icon] is the app's own vector drawable; Explore and
 * Settings still carry the glyphs the top bar used for them until their compass and gear drawables
 * land.
 */
enum class Destination(
  val screen: Screen,
  val label: String,
  @field:DrawableRes val icon: Int,
) {
  HOME(HomeScreen, "Home", R.drawable.ic_nav_home),
  COLLECTION(CollectionScreen, "Collection", R.drawable.ic_nav_library),
  EXPLORE(SearchScreen, "Explore", R.drawable.ic_nav_search),
  STATS(StatsScreen, "Stats", R.drawable.ic_nav_stats),
  SETTINGS(SettingsScreen, "Settings", R.drawable.ic_nav_me);

  companion object {
    /** The destination a root screen belongs to, or `null` for a screen pushed above one. */
    fun of(screen: Screen?): Destination? = entries.firstOrNull { it.screen == screen }
  }
}

/**
 * AC-37's overall sync state, as the top-bar pill reads it out of the repository's library. A write
 * that failed — or that rule 10 holds on a signed-out tracker — reads failed; an owed write that
 * has not failed reads pending; anything else is synced.
 */
enum class SyncPill(val label: String) {
  SYNCED("Synced"),
  PENDING("Pending"),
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
          write.failure != null || tracker in library.signedOut
        } -> FAILED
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
    /** AC-57: every tab's back stack, in one Circuit nav stack. */
    val navStack: NavStack<out NavStack.Record>,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  sealed interface Event : CircuitUiEvent {
    /** AC-57: a tab was tapped; the same tab again pops it back to its root. */
    data class Select(val destination: Destination) : Event

    /** AC-37: the Sync pill was tapped; a pull and an outbox drain run now. */
    data object Sync : Event
  }
}
