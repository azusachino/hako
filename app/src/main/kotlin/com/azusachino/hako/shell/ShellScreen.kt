package com.azusachino.hako.shell

import androidx.annotation.DrawableRes
import com.azusachino.hako.R
import com.azusachino.hako.home.HomeScreen
import com.azusachino.hako.inbox.InboxScreen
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
 * AC-28 and AC-46: the app's four destinations, in the bottom navigation bar's order. Each is the
 * root of its own back stack — Library is the existing list, Search is a placeholder until slice 15
 * fills it, Inbox is the pulled entries, and Settings holds the six settings sections, with
 * Accounts and Import one tap further in from Trackers. [icon] is the app's own vector drawable;
 * the Settings tab keeps the one the tab carried as Me until an icon named for it lands.
 */
enum class Destination(
  val screen: Screen,
  val label: String,
  @field:DrawableRes val icon: Int,
) {
  LIBRARY(HomeScreen, "Library", R.drawable.ic_nav_library),
  SEARCH(SearchScreen, "Search", R.drawable.ic_nav_search),
  INBOX(InboxScreen, "Inbox", R.drawable.ic_nav_inbox),
  SETTINGS(SettingsScreen, "Settings", R.drawable.ic_nav_me);

  companion object {
    /** The destination a root screen belongs to, or `null` for a screen pushed above one. */
    fun of(screen: Screen?): Destination? = entries.firstOrNull { it.screen == screen }
  }
}

/**
 * AC-28's shell: the bottom navigation bar and the content above it. The presenter owns the
 * [navStack] the four destinations share, so a tab switch, a reselect and the inbox badge are state
 * a test can read; the Ui wraps the same stack in Circuit's interactive navigator.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object ShellScreen : Screen {
  data class State(
    /** AC-28: the tab the stack's root belongs to while that tab is showing. */
    val selected: Destination,
    /** AC-28: how many pulled entries wait in the inbox, shown as the Inbox badge when above 0. */
    val inboxCount: Int,
    /** AC-28: every destination's back stack, in one Circuit nav stack. */
    val navStack: NavStack<out NavStack.Record>,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  sealed interface Event : CircuitUiEvent {
    /** AC-28: a tab was tapped; the same tab again pops it back to its root. */
    data class Select(val destination: Destination) : Event
  }
}
