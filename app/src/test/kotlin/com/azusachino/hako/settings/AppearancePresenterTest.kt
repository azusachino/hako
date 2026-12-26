package com.azusachino.hako.settings

import androidx.compose.ui.graphics.Color
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.azusachino.hako.settings.appearance.AppearancePresenter
import com.azusachino.hako.settings.appearance.AppearanceScreen
import com.azusachino.hako.ui.theme.ThemePresets
import com.azusachino.hako.ui.theme.appearance
import com.azusachino.hako.ui.theme.isDark
import com.azusachino.hako.ui.theme.schemeFor
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-44 and AC-45 from the screen's side: the picker lists every swatch and starts on green, each
 * tap writes only its own key, the mode and Pure black reach the color scheme, and a choice read
 * back from the file is what a cold start draws.
 */
@RunWith(RobolectricTestRunner::class)
class AppearancePresenterTest {
  @get:Rule val folder = TemporaryFolder()

  private fun presenter(store: SettingsStore = FakeSettingsStore()): AppearancePresenter =
    AppearancePresenter(navigator = FakeNavigator(AppearanceScreen), settingsStore = store)

  /** AC-44: the picker offers the swatches in order, green's first, in light and in dark. */
  @Test
  fun thePickerOffersEverySwatchAndStartsOnGreen() = runBlocking {
    presenter().test {
      val state = awaitItem()

      assertEquals(ThemePresets.all.map { it.id }, state.presets.map { it.id })
      assertEquals(ThemePresets.all.map { it.name }, state.presets.map { it.name })
      assertEquals(ThemePresets.all.size, state.presets.map { it.light }.toSet().size)
      assertEquals(ThemePresets.all.size, state.presets.map { it.dark }.toSet().size)
      assertEquals(ThemePresets.green.id, state.chosenPresetId)
      assertFalse(state.dynamic)
      // minSdk is 33, so the wallpaper palette is always there to offer.
      assertTrue(state.dynamicAvailable)
      assertEquals(ThemeMode.SYSTEM, state.mode)
      assertFalse(state.pureBlack)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-44: a preset and Dynamic are one choice, so picking a card clears Dynamic and vice versa.
   */
  @Test
  fun choosingAPresetClearsDynamicAndChoosingDynamicKeepsThePreset() = runBlocking {
    val store = FakeSettingsStore(Settings(dynamicColor = true))
    presenter(store).test {
      awaitState { it.dynamic }
        .eventSink(AppearanceScreen.Event.ChoosePreset(ThemePresets.violet.id))

      val chosen = awaitState { !it.dynamic }

      assertEquals(ThemePresets.violet.id, chosen.chosenPresetId)
      cancelAndIgnoreRemainingEvents()
    }

    assertEquals(ThemePresets.violet.id, store.settings.first().themePreset)
    assertFalse(store.settings.first().dynamicColor)

    presenter(store).test {
      awaitState { it.chosenPresetId == ThemePresets.violet.id }
        .eventSink(AppearanceScreen.Event.ChooseDynamic)

      // AC-44: the swatch is remembered under Dynamic, so turning it off comes back to that card.
      val dynamic = awaitState { it.dynamic }
      assertEquals(ThemePresets.violet.id, dynamic.chosenPresetId)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-45: the mode and Pure black reach the color scheme, and both arrive on the open screen —
   * nothing here waits for a new presenter, which is what "without a restart" means.
   */
  @Test
  fun theModeAndPureBlackReachTheColorScheme() = runBlocking {
    val store = FakeSettingsStore()
    presenter(store).test {
      awaitState { it.mode == ThemeMode.SYSTEM }
        .eventSink(AppearanceScreen.Event.ChooseMode(ThemeMode.DARK))
      val dark = awaitState { it.mode == ThemeMode.DARK }
      assertFalse(dark.pureBlack)

      dark.eventSink(AppearanceScreen.Event.SetPureBlack(true))
      val toggled = awaitState { it.pureBlack }

      // AC-45: both changes landed on the screen already open; nothing was restarted to see them.
      assertEquals(ThemeMode.DARK, toggled.mode)
      cancelAndIgnoreRemainingEvents()
    }

    val appearance = store.settings.first().appearance()
    val scheme =
      schemeFor(
        preset = ThemePresets.byId(appearance.presetId),
        dark = appearance.isDark(systemDark = false),
        pureBlack = appearance.pureBlack,
      )

    assertTrue("Dark mode is dark whatever the device is set to", appearance.isDark(false))
    assertEquals(Color.Black, scheme.surface)
    assertEquals(ThemePresets.green.dark.primary, scheme.primary)
  }

  /**
   * AC-45: a stored choice is applied on a cold start. One store writes the file, a second store
   * opened over the same file is what the next launch reads, and that is the appearance the first
   * composition draws.
   */
  @Test
  fun aStoredChoiceIsAppliedOnAColdStart() {
    withStore { store ->
      store.update {
        it.copy(themePreset = ThemePresets.violet.id, themeMode = ThemeMode.DARK, pureBlack = true)
      }
    }

    val stored = withStore { store -> store.settings.first() }
    val appearance = stored.appearance()
    val scheme =
      schemeFor(
        preset = ThemePresets.byId(appearance.presetId),
        dark = appearance.isDark(systemDark = false),
        pureBlack = appearance.pureBlack,
      )

    assertEquals(ThemePresets.violet.id, appearance.presetId)
    assertTrue(appearance.isDark(systemDark = false))
    assertEquals(Color.Black, scheme.surface)
    assertEquals(ThemePresets.violet.dark.primary, scheme.primary)
  }

  /**
   * AC-92: the Collection's opening tab lives on Appearance under its own key, `All` selectable
   * from a stored non-default and any of the six stored back.
   */
  @Test
  fun theCollectionOpeningTabIsReadAndStoredHere() = runBlocking {
    val store = FakeSettingsStore(Settings(collectionTab = CollectionTab.COMPLETED))
    presenter(store).test {
      val stored = awaitState { it.collectionTab == CollectionTab.COMPLETED }
      assertEquals(CollectionTab.COMPLETED, stored.collectionTab)

      stored.eventSink(AppearanceScreen.Event.SetCollectionTab(CollectionTab.ALL))

      val all = awaitState { it.collectionTab == CollectionTab.ALL }
      assertEquals(CollectionTab.ALL, all.collectionTab)
      cancelAndIgnoreRemainingEvents()
    }
    assertEquals(CollectionTab.ALL, store.settings.first().collectionTab)

    presenter(store).test {
      awaitState { it.collectionTab == CollectionTab.ALL }
        .eventSink(AppearanceScreen.Event.SetCollectionTab(CollectionTab.PLANNING))

      assertEquals(
        CollectionTab.PLANNING,
        awaitState { it.collectionTab == CollectionTab.PLANNING }.collectionTab,
      )
      cancelAndIgnoreRemainingEvents()
    }
    assertEquals(CollectionTab.PLANNING, store.settings.first().collectionTab)
  }

  /**
   * The state a write produces, awaited rather than assumed: the presenter's first state is the
   * model's defaults, and the stored value arrives through the store's `Flow` a beat later.
   */
  private suspend fun CircuitReceiveTurbine<AppearanceScreen.State>.awaitState(
    predicate: (AppearanceScreen.State) -> Boolean,
  ): AppearanceScreen.State {
    repeat(AWAITED_STATES) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after $AWAITED_STATES items")
  }

  /**
   * One store per call: DataStore refuses a second instance for the same file in a process, so the
   * scope is cancelled and joined before the next store opens the file — the same rule
   * [SettingsStoreTest] follows.
   */
  private fun <T> withStore(block: suspend (SettingsStore) -> T): T = runBlocking {
    val scope = CoroutineScope(Dispatchers.IO + Job())
    try {
      block(
        PreferencesSettingsStore(
          PreferenceDataStoreFactory.create(scope = scope) {
            File(folder.root, "settings.preferences_pb")
          },
        ),
      )
    } finally {
      scope.coroutineContext[Job]!!.let { job ->
        job.cancel()
        job.join()
      }
    }
  }
}

/** How many emissions an assertion waits through: the defaults, then the stored value. */
private const val AWAITED_STATES = 20

/**
 * The store as the presenter sees it: a value another screen could write, and a write it can make.
 */
private class FakeSettingsStore(initial: Settings = Settings()) : SettingsStore {
  private val state = MutableStateFlow(initial)

  override val settings: Flow<Settings> = state

  override suspend fun update(transform: (Settings) -> Settings) {
    state.value = transform(state.value)
  }
}
