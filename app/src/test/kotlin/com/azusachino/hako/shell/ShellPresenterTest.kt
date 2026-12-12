package com.azusachino.hako.shell

import android.content.Context
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.data.newTokenStore
import com.azusachino.hako.home.HomeScreen
import com.azusachino.hako.inbox.InboxScreen
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.search.SearchScreen
import com.azusachino.hako.settings.SettingsScreen
import com.azusachino.hako.settings.SettingsSection
import com.slack.circuit.runtime.screen.CircuitSaver
import com.slack.circuit.runtime.screen.LocalCircuitSaver
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.test
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-28 from the shell's side: which tab the bar shows, that a tab switch keeps the stack it left,
 * that tapping the selected tab drops back to its root, and that the badge counts the inbox.
 */
@RunWith(RobolectricTestRunner::class)
class ShellPresenterTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var scheduler: FakeScheduler

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    scheduler = FakeScheduler()
  }

  @After
  fun tearDown() {
    database.close()
  }

  /** No tracker is wired and no token stored: nothing here touches the network. */
  private fun repository(): HakoRepository = newRepository(database, scheduler)

  /**
   * The stack is saved through Circuit's saver, which the activity's composition provides and this
   * test's does not; with the no-op saver the stack is simply remembered.
   */
  private fun presenterTest(
    repository: HakoRepository = repository(),
    block: suspend CircuitReceiveTurbine<ShellScreen.State>.() -> Unit,
  ) = runTest {
    ShellPresenter(repository).test(LocalCircuitSaver provides CircuitSaver.NoOp) { block() }
  }

  /** AC-28: the app opens on Library, with no badge while the inbox is empty. */
  @Test
  fun appOpensOnLibraryWithNoBadge() = presenterTest {
    val state = awaitItem()

    assertEquals(Destination.LIBRARY, state.selected)
    assertEquals(HomeScreen, state.navStack.rootRecord?.screen)
    assertEquals(0, state.inboxCount)
    cancelAndIgnoreRemainingEvents()
  }

  /** AC-28: every destination is a real screen, so the bar can switch to it. */
  @Test
  fun everyDestinationHasItsRootScreen() {
    assertEquals(
      listOf(HomeScreen, SearchScreen, InboxScreen, SettingsScreen),
      Destination.entries.map { it.screen },
    )
  }

  /**
   * AC-46: the fourth tab reads Settings, and its screen names the six sections the settings slices
   * fill in — Appearance, Library, Sync, Trackers, Backup and About.
   */
  @Test
  fun theFourthTabIsSettingsAndNamesItsSixSections() {
    val fourth = Destination.entries[3]

    assertEquals("Settings", fourth.label)
    assertEquals(SettingsScreen, fourth.screen)
    assertEquals(
      listOf("Appearance", "Library", "Sync", "Trackers", "Backup", "About"),
      SettingsSection.entries.map { it.title },
    )
  }

  /** AC-28: a tab switch makes that destination's screen the stack's root. */
  @Test
  fun selectingATabSwitchesItsRoot() = presenterTest {
    val state = awaitItem()

    state.eventSink(ShellScreen.Event.Select(Destination.SEARCH))

    val switched = awaitState { it.selected == Destination.SEARCH }
    assertEquals(SearchScreen, switched.navStack.rootRecord?.screen)
    cancelAndIgnoreRemainingEvents()
  }

  /** AC-28: leaving a tab and coming back restores what that tab had pushed. */
  @Test
  fun returningToATabRestoresItsStack() = presenterTest {
    val state = awaitItem()
    state.navStack.push(ItemScreen("a1"))

    state.eventSink(ShellScreen.Event.Select(Destination.SETTINGS))
    val onSettings = awaitState { it.selected == Destination.SETTINGS }
    onSettings.eventSink(ShellScreen.Event.Select(Destination.LIBRARY))

    val back = awaitState { it.selected == Destination.LIBRARY }
    assertEquals(HomeScreen, back.navStack.rootRecord?.screen)
    assertEquals(ItemScreen("a1"), back.navStack.topRecord?.screen)
    cancelAndIgnoreRemainingEvents()
  }

  /**
   * AC-28: tapping the tab already showing pops it back to its root. The stacks are mutated in the
   * same frame the event is handled, so the assertion is on the stack itself rather than on a state
   * emission: the bar shows the same tab and the same badge either way.
   */
  @Test
  fun reselectingTheCurrentTabPopsItToItsRoot() = presenterTest {
    val state = awaitItem()
    state.navStack.push(ItemScreen("a1"))
    assertEquals(2, state.navStack.size)

    state.eventSink(ShellScreen.Event.Select(Destination.LIBRARY))

    assertEquals(1, state.navStack.size)
    assertEquals(HomeScreen, state.navStack.rootRecord?.screen)
    assertEquals(HomeScreen, state.navStack.topRecord?.screen)
    cancelAndIgnoreRemainingEvents()
  }

  /** AC-28: the badge counts the inbox that the pulls fill. */
  @Test
  fun theBadgeCountsTheInbox() {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "anilist-token")
    val aniList =
      FakeTracker(
        TrackerId.ANILIST,
        collectionEntries = listOf(RemoteEntry("2002", Status.PLANNING, 0, NOW)),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.ANILIST to aniList), tokens)
    runTest { repository.pull() }

    presenterTest(repository) {
      val state = awaitState { it.inboxCount == 1 }
      assertEquals(1, state.inboxCount)
      cancelAndIgnoreRemainingEvents()
    }
  }

  private suspend fun CircuitReceiveTurbine<ShellScreen.State>.awaitState(
    predicate: (ShellScreen.State) -> Boolean,
  ): ShellScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }
}
