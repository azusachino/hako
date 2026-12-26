package com.azusachino.hako.shell

import android.content.Context
import com.azusachino.hako.accounts.AccountSignIn
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeSettingsStore
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.ItemEntity
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.data.newTokenStore
import com.azusachino.hako.explore.ExploreScreen
import com.azusachino.hako.home.HomeScreen
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsScreen
import com.azusachino.hako.settings.SettingsSection
import com.slack.circuit.foundation.Navigator as screenNavigator
import com.slack.circuit.runtime.screen.CircuitSaver
import com.slack.circuit.runtime.screen.LocalCircuitSaver
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.test
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-57 from the presenter's side, as the owner's decisions of 2026-12-19 and 2026-12-20 reshaped
 * it: the five tabs — Home, Collection, Explore, Stats and Settings — and their screens, that a tab
 * is always entered at its root (a switch drops what was pushed, on both sides), that Search and
 * Settings are tabs a screen inside another tab switches to rather than screens pushed above it,
 * and AC-37's overall sync state, which the top-bar pill reads out of the repository's owed writes
 * and failures.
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
   * test's does not; with the no-op saver the stack is simply remembered. The presenter reads
   * signed-in trackers out of the same file store the sign-in flow writes, the way the graph wires
   * it; no tracker map, because nothing here signs in through [AccountSignIn].
   */
  private fun presenterTest(
    repository: HakoRepository = repository(),
    tokens: TokenStore = newTokenStore(context),
    settings: Settings = Settings(),
    block: suspend CircuitReceiveTurbine<ShellScreen.State>.() -> Unit,
  ) = runTest {
    val accountSignIn = AccountSignIn(emptyMap(), tokens, repository, aniListClientId = null)
    val store = FakeSettingsStore(settings)
    ShellPresenter(repository, tokens, accountSignIn, scheduler, store).test(
      LocalCircuitSaver provides CircuitSaver.NoOp,
    ) {
      block()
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

  /**
   * AC-57: the bar has five tabs — Home, Collection, Explore, Stats, Settings — and the old ones
   * are gone.
   */
  @Test
  fun theBarHasFiveTabsAndTheOldOnesAreGone() {
    assertEquals(
      listOf("Home", "Collection", "Explore", "Stats", "Settings"),
      Destination.entries.map { it.label },
    )
    assertTrue(Destination.entries.none { it.label == "Library" })
    assertTrue(Destination.entries.none { it.label == "Inbox" })
  }

  /** AC-57: each tab roots its own screen, so a tab switch can land that root. */
  @Test
  fun theFiveTabsRootTheirOwnScreens() {
    assertEquals(
      listOf(HomeScreen, CollectionScreen, ExploreScreen, StatsScreen, SettingsScreen),
      Destination.entries.map { it.screen },
    )
  }

  /** AC-57: the app opens on Home. */
  @Test
  fun theAppOpensOnHome() = presenterTest {
    val state = awaitItem()

    assertEquals(Destination.HOME, state.selected)
    assertEquals(HomeScreen, state.navStack.rootRecord?.screen)
    cancelAndIgnoreRemainingEvents()
  }

  /** AC-14: the shell is composed when the app starts, so starting it asks for one pull. */
  @Test
  fun appStartEnqueuesOnePull() = presenterTest {
    awaitItem()

    assertEquals(1, pullsAfter(1))
    cancelAndIgnoreRemainingEvents()
  }

  /**
   * AC-48: *sync on app open* off, stored, means the app's opening pull never runs — the trigger
   * reads the store's answer rather than the composition's copy of it.
   */
  @Test
  fun syncOnOpenOffSkipsTheAppStartPull() =
    presenterTest(settings = Settings(syncOnOpen = false)) {
      awaitItem()

      assertEquals(0, pullsAfter(1))
      cancelAndIgnoreRemainingEvents()
    }

  /** The start effect runs off the composition, so the count is awaited, not assumed. */
  private suspend fun pullsAfter(count: Int): Int {
    withTimeoutOrNull(1.seconds) {
      while (scheduler.pullsNow < count) delay(1)
    }
    return scheduler.pullsNow
  }

  /** AC-57: a tab switch makes that tab's screen the stack's root. */
  @Test
  fun selectingATabSwitchesItsRoot() = presenterTest {
    val state = awaitItem()

    state.eventSink(ShellScreen.Event.Select(Destination.COLLECTION))

    val switched = awaitState { it.selected == Destination.COLLECTION }
    assertEquals(CollectionScreen, switched.navStack.rootRecord?.screen)
    state.eventSink(ShellScreen.Event.Select(Destination.EXPLORE))
    val onExplore = awaitState { it.selected == Destination.EXPLORE }
    assertEquals(ExploreScreen, onExplore.navStack.rootRecord?.screen)
    state.eventSink(ShellScreen.Event.Select(Destination.STATS))
    val onStats = awaitState { it.selected == Destination.STATS }
    assertEquals(StatsScreen, onStats.navStack.rootRecord?.screen)
    state.eventSink(ShellScreen.Event.Select(Destination.SETTINGS))
    val onSettings = awaitState { it.selected == Destination.SETTINGS }
    assertEquals(SettingsScreen, onSettings.navStack.rootRecord?.screen)
    cancelAndIgnoreRemainingEvents()
  }

  /**
   * AC-57 as the owner's phone review of 2026-12-20 reshaped it: a tab is always entered at its
   * root. A switch drops the pushed screens of both sides — nothing pushed survives a round trip
   * through another tab.
   */
  @Test
  fun aTabSwitchLandsTheRootAndDropsWhatWasPushed() = presenterTest {
    val state = awaitItem()
    state.navStack.push(ItemScreen("a1"))

    state.eventSink(ShellScreen.Event.Select(Destination.COLLECTION))
    val onCollection = awaitState { it.selected == Destination.COLLECTION }
    onCollection.navStack.push(ItemScreen("b1"))

    state.eventSink(ShellScreen.Event.Select(Destination.HOME))
    val backHome = awaitState { it.selected == Destination.HOME }
    assertEquals(HomeScreen, backHome.navStack.rootRecord?.screen)
    assertEquals(HomeScreen, backHome.navStack.topRecord?.screen)

    state.eventSink(ShellScreen.Event.Select(Destination.COLLECTION))
    val backCollection = awaitState { it.selected == Destination.COLLECTION }
    assertEquals(CollectionScreen, backCollection.navStack.rootRecord?.screen)
    assertEquals(CollectionScreen, backCollection.navStack.topRecord?.screen)
    cancelAndIgnoreRemainingEvents()
  }

  /**
   * AC-57: tapping the tab already showing pops it back to its root. The stacks are mutated in the
   * same frame the event is handled, so the assertion is on the stack itself rather than on a state
   * emission: the bar shows the same tab either way.
   */
  @Test
  fun reselectingTheCurrentTabPopsItToItsRoot() = presenterTest {
    val state = awaitItem()
    state.navStack.push(ItemScreen("a1"))
    assertEquals(2, state.navStack.size)

    state.eventSink(ShellScreen.Event.Select(Destination.HOME))

    assertEquals(1, state.navStack.size)
    assertEquals(HomeScreen, state.navStack.rootRecord?.screen)
    assertEquals(HomeScreen, state.navStack.topRecord?.screen)
    cancelAndIgnoreRemainingEvents()
  }

  /**
   * AC-57 as decided on 2026-12-19: Explore and Settings are tabs. A screen inside another tab —
   * Home's empty desk, say — reaches them through `switchTab`, which lands the tab's root on the
   * one stack the shell reads with nothing above it; `goTo` would push a second root above the
   * current tab, under its title, which is the defect the five tabs replace.
   */
  @Test
  fun aScreenInsideATabReachesSearchAndSettingsBySwitchingTabs() = presenterTest {
    val state = awaitItem()
    state.navStack.push(ItemScreen("a1"))
    // The screen's own navigator is the shell's: one navigator over the one stack.
    val navigator = screenNavigator(state.navStack) {}

    navigator.switchTab(Destination.EXPLORE)

    val onExplore = awaitState { it.selected == Destination.EXPLORE }
    assertEquals(ExploreScreen, onExplore.navStack.rootRecord?.screen)
    assertEquals(ExploreScreen, onExplore.navStack.topRecord?.screen)
    navigator.switchTab(Destination.SETTINGS)
    val onSettings = awaitState { it.selected == Destination.SETTINGS }
    assertEquals(SettingsScreen, onSettings.navStack.rootRecord?.screen)

    // Home's stack, the pushed item dropped with it (2026-12-20), is what coming back finds.
    navigator.switchTab(Destination.HOME)
    val backHome = awaitState { it.selected == Destination.HOME }
    assertEquals(HomeScreen, backHome.navStack.rootRecord?.screen)
    assertEquals(HomeScreen, backHome.navStack.topRecord?.screen)
    cancelAndIgnoreRemainingEvents()
  }

  /**
   * AC-46 as amended by AC-57 and AC-73: Settings keeps its six sections — the titles its index
   * names — as the Settings tab's root. Slice 11 renames "Library" to "Collection".
   */
  @Test
  fun settingsNamesItsSixSections() {
    assertEquals(
      listOf("Appearance", "Collection", "Sync", "Trackers", "Backup", "About"),
      SettingsSection.entries.map { it.title },
    )
  }

  /** AC-37: an empty repository owes nothing, so the pill reads synced. */
  @Test
  fun thePillReadsSyncedWhenNothingIsOwed() = presenterTest {
    val state = awaitItem()

    assertEquals(SyncPill.SYNCED, state.sync)
    cancelAndIgnoreRemainingEvents()
  }

  /**
   * AC-37 (2026-12-20): an owed write that has not failed reads pending, and the phone's case — an
   * AniList write rate-limited with a due retry — reads retrying, not failed: the same reading for
   * a plain transient failure, because neither needs the owner.
   */
  @Test
  fun thePillReadsPendingAndRetryingWhileEveryFailureIsTransient() {
    val repository = repository()
    runTest {
      repository.save(
        SyncState(
          items =
            listOf(item(link = Link(TrackerId.ANILIST, "2002", owed = OwedWrite(progress = 1)))),
        ),
      )
    }

    presenterTest(repository) {
      val state = awaitState { it.sync == SyncPill.PENDING }
      assertEquals(SyncPill.PENDING, state.sync)
      cancelAndIgnoreRemainingEvents()
    }

    runTest {
      repository.save(
        SyncState(
          items =
            listOf(
              item(
                link =
                  Link(
                    TrackerId.ANILIST,
                    "2002",
                    owed =
                      OwedWrite(
                        progress = 1,
                        attempts = 5,
                        failure = TrackerFailure.RateLimited(32.seconds),
                      ),
                  ),
              ),
            ),
        ),
      )
    }

    presenterTest(repository) {
      val state = awaitState { it.sync == SyncPill.RETRYING }
      assertEquals(SyncPill.RETRYING, state.sync)
      cancelAndIgnoreRemainingEvents()
    }

    runTest {
      repository.save(
        SyncState(
          items =
            listOf(
              item(
                link =
                  Link(
                    TrackerId.ANILIST,
                    "2002",
                    owed = OwedWrite(progress = 1, failure = TrackerFailure.Transient),
                  ),
              ),
            ),
        ),
      )
    }

    presenterTest(repository) {
      val state = awaitState { it.sync == SyncPill.RETRYING }
      assertEquals(SyncPill.RETRYING, state.sync)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-37 (2026-12-20): only a failure that needs the owner reads failed — a rejected write. */
  @Test
  fun thePillReadsFailedOnlyForAWriteTheTrackerRejected() {
    val repository = repository()
    runTest {
      repository.save(
        SyncState(
          items =
            listOf(
              item(
                link =
                  Link(
                    TrackerId.ANILIST,
                    "2002",
                    owed = OwedWrite(progress = 1, failure = TrackerFailure.Rejected("private")),
                  ),
              ),
            ),
        ),
      )
    }

    presenterTest(repository) {
      val state = awaitState { it.sync == SyncPill.FAILED }
      assertEquals(SyncPill.FAILED, state.sync)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-37: rule 10's signed-out flag holds a write that cannot go out until the owner signs back
   * in, so an owed write on a signed-out tracker reads failed; signed out with nothing owed reads
   * synced, because nothing waits.
   */
  @Test
  fun thePillReadsFailedWhileASignedOutTrackerOwesAWrite() {
    val repository = repository()
    runTest {
      repository.save(
        SyncState(
          items =
            listOf(item(link = Link(TrackerId.ANILIST, "2002", owed = OwedWrite(progress = 1)))),
          signedOut = setOf(TrackerId.ANILIST),
        ),
      )
    }

    presenterTest(repository) {
      val state = awaitState { it.sync == SyncPill.FAILED }
      assertEquals(SyncPill.FAILED, state.sync)
      state.eventSink(ShellScreen.Event.Select(Destination.COLLECTION))
      awaitState { it.selected == Destination.COLLECTION }
      cancelAndIgnoreRemainingEvents()
    }

    runTest {
      repository.save(
        SyncState(
          items = listOf(item(link = Link(TrackerId.ANILIST, "2002"))),
          signedOut = setOf(TrackerId.ANILIST),
        ),
      )
    }

    presenterTest(repository) {
      val state = awaitState { it.sync == SyncPill.SYNCED }
      assertEquals(SyncPill.SYNCED, state.sync)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-37 (2026-12-20): the pill hides until a tracker is signed in. The signed-in set is the
   * stored tokens the sign-in flow writes: no token, no pill; a token, a pill — read out of the
   * same store the graph hands the presenter.
   */
  @Test
  fun thePillHidesUntilATrackerIsSignedIn() {
    val repository = repository()
    val tokens = newTokenStore(context)

    presenterTest(repository, tokens) {
      val state = awaitState { it.sync == SyncPill.SYNCED }
      assertEquals(emptySet<TrackerId>(), state.signedIn)
      cancelAndIgnoreRemainingEvents()
    }

    tokens.save(TrackerId.ANILIST, "anilist-token")

    presenterTest(repository, tokens) {
      val state = awaitState { it.signedIn == setOf(TrackerId.ANILIST) }
      assertEquals(setOf(TrackerId.ANILIST), state.signedIn)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-37 (the Sync surface): the sheet's *Sync now* — the event the pill's tap now opens into —
   * runs pull + outbox drain now: the pull is the one the repository runs, and its ambiguous entry
   * landing in the inbox is the proof it ran. Two shelf items carry the entry's name — with the
   * owner's auto-import, a merely-unmatched entry would found an item and the inbox would stay
   * empty, which is exactly what the twins here rule out.
   */
  @Test
  fun tappingThePillPullsAndDrainsNow() {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "anilist-token")
    val aniList =
      FakeTracker(
        TrackerId.ANILIST,
        collectionEntries =
          listOf(RemoteEntry("2002", Status.PLANNING, 0, NOW, title = "Stray Entry")),
      )
    val repository = newRepository(database, scheduler, mapOf(TrackerId.ANILIST to aniList), tokens)

    presenterTest(repository) {
      // Two shelf items carry the entry's name, so the pull's decision is triage, not a founding.
      val titles = Titles(original = "Stray Entry")
      database
        .hakoDao()
        .insertItems(
          listOf(
            ItemEntity(
              id = "twin-1",
              title = "Stray Entry",
              kind = Kind.ANIME,
              status = Status.PLANNING,
              progress = 0,
              total = null,
              statusChangedAt = NOW,
              titles = titles,
            ),
            ItemEntity(
              id = "twin-2",
              title = "Stray Entry",
              kind = Kind.ANIME,
              status = Status.PLANNING,
              progress = 0,
              total = null,
              statusChangedAt = NOW,
              titles = titles,
            ),
          ),
        )

      val state = awaitItem()
      coroutineScope {
        val pulled = async { repository.inbox().first { it.isNotEmpty() } }

        state.eventSink(ShellScreen.Event.Sync)

        pulled.await()
      }
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** One item with one link, the smallest state the pill's derivation reads. */
  private fun item(link: Link): Item =
    Item(
      id = "a1",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      progress = 1,
      statusChangedAt = NOW,
      links = listOf(link),
    )
}
