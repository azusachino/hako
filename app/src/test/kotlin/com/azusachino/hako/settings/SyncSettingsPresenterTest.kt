package com.azusachino.hako.settings

import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.settings.sync.SyncSettingsPresenter
import com.azusachino.hako.settings.sync.SyncSettingsScreen
import com.azusachino.hako.sync.PeriodicPullScheduling
import com.azusachino.hako.sync.PullNow
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-48 from the screen's side: the three values the store holds are what the screen draws, each
 * change is written through the store's read-modify-write, and the two that describe the periodic
 * request hand the stored model to [PeriodicPullScheduling] — including `off`, which is what
 * cancels the request. The WorkManager evidence itself is `PeriodicPullSchedulingTest`'s.
 */
@RunWith(RobolectricTestRunner::class)
class SyncSettingsPresenterTest {
  /** A [SettingsStore] in memory: the section's reads and writes, with no DataStore file. */
  private class FakeStore(initial: Settings = Settings()) : SettingsStore {
    val state = MutableStateFlow(initial)

    override val settings: Flow<Settings> = state

    override suspend fun update(transform: (Settings) -> Settings) {
      state.value = transform(state.value)
    }
  }

  /** Records the model the screen asked the periodic request to follow. */
  private class FakeScheduling : PeriodicPullScheduling {
    val applied = mutableListOf<Settings>()

    override fun apply(settings: Settings) {
      applied += settings
    }
  }

  private suspend fun CircuitReceiveTurbine<SyncSettingsScreen.State>.awaitState(
    predicate: (SyncSettingsScreen.State) -> Boolean,
  ): SyncSettingsScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  private fun presenter(
    store: SettingsStore = FakeStore(),
    scheduling: PeriodicPullScheduling = FakeScheduling(),
    scheduler: FakeScheduler = FakeScheduler(),
  ) = SyncSettingsPresenter(FakeNavigator(SyncSettingsScreen), store, scheduling, scheduler)

  /**
   * AC-48: the screen shows what the store holds, not a hardcoded default. The store's `Flow` is
   * collected with the model's defaults as its initial value, so the stored state is the settled
   * one the predicate waits for.
   */
  @Test
  fun theScreenShowsTheStoredSettings() = runTest {
    val stored =
      Settings(syncInterval = SyncInterval.TWELVE_HOURS, wifiOnly = true, syncOnOpen = false)

    presenter(FakeStore(stored)).test {
      val state = awaitState { it.interval == SyncInterval.TWELVE_HOURS }

      assertEquals(SyncInterval.TWELVE_HOURS, state.interval)
      assertTrue(state.wifiOnly)
      assertEquals(false, state.syncOnOpen)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-48: *Sync now* asks for one pull and shows what that pull is doing until it ends. */
  @Test
  fun syncNowAsksForOnePullAndShowsItRunning() = runTest {
    val scheduler = FakeScheduler()

    presenter(scheduler = scheduler).test {
      awaitItem().eventSink(SyncSettingsScreen.Event.SyncNow)
      assertEquals(1, scheduler.pullsNow)

      scheduler.pullNow.value = PullNow.RUNNING
      awaitState { it.pullNow == PullNow.RUNNING }
      scheduler.pullNow.value = PullNow.IDLE
      awaitState { it.pullNow == PullNow.IDLE }
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-48 and rule 12: choosing an interval stores it and re-registers the pull at it. */
  @Test
  fun choosingAnIntervalStoresItAndAppliesIt() = runTest {
    val store = FakeStore()
    val scheduling = FakeScheduling()

    presenter(store, scheduling).test {
      awaitItem().eventSink(SyncSettingsScreen.Event.SetInterval(SyncInterval.ONE_HOUR))

      val state = awaitState { it.interval == SyncInterval.ONE_HOUR }

      assertEquals(SyncInterval.ONE_HOUR, state.interval)
      assertEquals(SyncInterval.ONE_HOUR, store.state.value.syncInterval)
      assertEquals(listOf(SyncInterval.ONE_HOUR), scheduling.applied.map { it.syncInterval })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-48 and rule 12: `off` is stored and reaches the scheduling, which cancels the request. */
  @Test
  fun offIsStoredAndApplied() = runTest {
    val store = FakeStore()
    val scheduling = FakeScheduling()

    presenter(store, scheduling).test {
      awaitItem().eventSink(SyncSettingsScreen.Event.SetInterval(SyncInterval.OFF))

      awaitState { it.interval == SyncInterval.OFF }

      assertEquals(SyncInterval.OFF, store.state.value.syncInterval)
      assertEquals(listOf(SyncInterval.OFF), scheduling.applied.map { it.syncInterval })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-48 and rule 12: *Wi-Fi only* is stored and re-applies the request's network. */
  @Test
  fun wifiOnlyIsStoredAndApplied() = runTest {
    val store = FakeStore()
    val scheduling = FakeScheduling()

    presenter(store, scheduling).test {
      awaitItem().eventSink(SyncSettingsScreen.Event.SetWifiOnly(true))

      val state = awaitState { it.wifiOnly }

      assertTrue(state.wifiOnly)
      assertTrue(store.state.value.wifiOnly)
      assertTrue(scheduling.applied.single().wifiOnly)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-48: *sync on app open* is a stored preference, and changes no periodic request. */
  @Test
  fun syncOnAppOpenIsStoredWithoutScheduling() = runTest {
    val store = FakeStore()
    val scheduling = FakeScheduling()

    presenter(store, scheduling).test {
      awaitItem().eventSink(SyncSettingsScreen.Event.SetSyncOnOpen(false))

      val state = awaitState { !it.syncOnOpen }

      assertEquals(false, state.syncOnOpen)
      assertEquals(false, store.state.value.syncOnOpen)
      assertTrue(scheduling.applied.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-46 and AC-48: the settings index opens this section's own screen for Sync. */
  @Test
  fun theIndexOpensTheSyncScreen() = runTest {
    val navigator = FakeNavigator(SettingsScreen)

    settingsIndexPresenter(navigator).test {
      awaitItem().eventSink(SettingsScreen.Event.Open(SettingsSection.SYNC))

      assertEquals(SyncSettingsScreen, navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-46's back arrow: the section returns to the settings index. */
  @Test
  fun backPopsTheSection() = runTest {
    val navigator = FakeNavigator(SyncSettingsScreen)

    SyncSettingsPresenter(navigator, FakeStore(), FakeScheduling(), FakeScheduler()).test {
      awaitItem().eventSink(SyncSettingsScreen.Event.Back)

      navigator.awaitPop()
      cancelAndIgnoreRemainingEvents()
    }
  }
}
