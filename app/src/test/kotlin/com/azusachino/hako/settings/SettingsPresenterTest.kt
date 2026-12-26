package com.azusachino.hako.settings

import android.content.Context
import com.azusachino.hako.BuildConfig
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.settings.about.AboutScreen
import com.azusachino.hako.settings.appearance.AppearanceScreen
import com.azusachino.hako.settings.backup.BackupScreen
import com.azusachino.hako.settings.backup.auto.AutoBackupResult
import com.azusachino.hako.settings.sync.SyncSettingsScreen
import com.azusachino.hako.settings.trackers.TrackersScreen
import com.azusachino.hako.ui.theme.ThemePresets
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-46 and AC-92: the Settings index is three groups — Display (Appearance), Sync (Trackers, then
 * Sync), App (Backup, About) — each row showing the current value and opening its own screen. There
 * is no Collection row. The trackers count comes from the stored tokens with no network call, and
 * no account name ever reaches the index.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsPresenterTest {
  @get:Rule val folder = TemporaryFolder()

  private lateinit var context: Context
  private lateinit var database: HakoDatabase

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun row(state: SettingsScreen.State, section: SettingsSection): SettingsScreen.Row =
    state.groups.flatMap { it.rows }.first { it.section == section }

  private suspend fun CircuitReceiveTurbine<SettingsScreen.State>.awaitState(
    predicate: (SettingsScreen.State) -> Boolean,
  ): SettingsScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  /** AC-92: three groups in order, each holding its own rows, and no Collection row. */
  @Test
  fun theIndexHasThreeGroupsOfFiveRows() = runTest {
    settingsIndexPresenter(FakeNavigator(SettingsScreen)).test {
      val state = awaitItem()

      assertEquals(listOf("Display", "Sync", "App"), state.groups.map { it.title })
      assertEquals(
        listOf(
          listOf(SettingsSection.APPEARANCE),
          listOf(SettingsSection.TRACKERS, SettingsSection.SYNC),
          listOf(SettingsSection.BACKUP, SettingsSection.ABOUT),
        ),
        state.groups.map { group -> group.rows.map { it.section } },
      )
      assertEquals(
        listOf("Appearance", "Trackers", "Sync", "Backup", "About"),
        state.groups.flatMap { it.rows }.map { it.title },
      )
      assertFalse(state.groups.flatMap { it.rows }.any { it.title == "Collection" })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-46 and AC-92: each of the five sections opens the screen its own slice built. */
  @Test
  fun everySectionOpensItsOwnScreen() = runTest {
    assertEquals(
      mapOf(
        SettingsSection.APPEARANCE to AppearanceScreen,
        SettingsSection.TRACKERS to TrackersScreen,
        SettingsSection.SYNC to SyncSettingsScreen,
        SettingsSection.BACKUP to BackupScreen,
        SettingsSection.ABOUT to AboutScreen,
      ),
      SettingsSection.entries.associateWith { section ->
        val navigator = FakeNavigator(SettingsScreen)
        settingsIndexPresenter(navigator).test {
          awaitItem().eventSink(SettingsScreen.Event.Open(section))
          cancelAndIgnoreRemainingEvents()
        }
        navigator.awaitNextScreen()
      },
    )
  }

  /**
   * AC-92: every row states what is currently set — the theme mode and preset, the stored sign-ins,
   * the interval and network, the schedule, and the version — and never an account name.
   */
  @Test
  fun theRowsShowTheCurrentValuesAndNeverAnAccountName() = runTest {
    val tokens = TokenStore(folder.newFolder("tokens"))
    tokens.save(TrackerId.BANGUMI, "token-one")
    tokens.saveAccountName(TrackerId.BANGUMI, "private-account-one")
    tokens.save(TrackerId.HARDCOVER, "token-two")
    tokens.saveAccountName(TrackerId.HARDCOVER, "private-account-two")
    val store =
      RecordingSettingsStore(
        Settings(
          themeMode = ThemeMode.DARK,
          themePreset = ThemePresets.blue.id,
          dynamicColor = false,
          syncInterval = SyncInterval.SIX_HOURS,
          wifiOnly = true,
          autoBackup = AutoBackup.DAILY,
        ),
      )

    settingsIndexPresenter(FakeNavigator(SettingsScreen), store, tokens).test {
      val state = awaitState {
        row(it, SettingsSection.APPEARANCE).value == "Dark · Blue" &&
          row(it, SettingsSection.BACKUP).value == "Every day" &&
          row(it, SettingsSection.SYNC).value == "Every 6 hours · Wi-Fi only" &&
          row(it, SettingsSection.TRACKERS).value == "2 of 3 signed in"
      }

      assertEquals("Dark · Blue", row(state, SettingsSection.APPEARANCE).value)
      assertEquals("2 of 3 signed in", row(state, SettingsSection.TRACKERS).value)
      assertEquals("Every 6 hours · Wi-Fi only", row(state, SettingsSection.SYNC).value)
      assertEquals("Every day", row(state, SettingsSection.BACKUP).value)
      assertEquals(BuildConfig.VERSION_NAME, row(state, SettingsSection.ABOUT).value)
      val shown = state.groups.flatMap { group -> group.rows.map { it.title to it.value } }
      assertFalse(shown.any { (_, value) -> value.contains("private-account") })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-92: the row re-reads the stored sign-ins on the same change signal as the shell, so signing
   * in and out while the index is on screen moves the count without a recomposition-time decrypt.
   */
  @Test
  fun signingInAndOutWhileTheIndexIsOnScreenChangesTheCount() = runTest {
    val tokens = TokenStore(folder.newFolder("tokens"))
    val tracker = FakeTracker(TrackerId.BANGUMI)
    val account =
      testAccountSignIn(
        tokens,
        trackers = mapOf(TrackerId.BANGUMI to tracker),
        repository =
          newRepository(database, FakeScheduler(), mapOf(TrackerId.BANGUMI to tracker), tokens),
      )

    settingsIndexPresenter(FakeNavigator(SettingsScreen), tokens = tokens, accountSignIn = account)
      .test {
        val none = awaitState { row(it, SettingsSection.TRACKERS).value == "0 of 3 signed in" }
        assertEquals("0 of 3 signed in", row(none, SettingsSection.TRACKERS).value)

        account.signIn(TrackerId.BANGUMI, "test-token")

        val one = awaitState { row(it, SettingsSection.TRACKERS).value == "1 of 3 signed in" }
        assertEquals("1 of 3 signed in", row(one, SettingsSection.TRACKERS).value)

        account.signOut(TrackerId.BANGUMI)

        val out = awaitState { row(it, SettingsSection.TRACKERS).value == "0 of 3 signed in" }
        assertEquals("0 of 3 signed in", row(out, SettingsSection.TRACKERS).value)
        cancelAndIgnoreRemainingEvents()
      }
  }

  /** AC-92: Dynamic is named as the color, in the Appearance page's words. */
  @Test
  fun dynamicColorAndThemeModeReadAsTheAppearancePageNamesThem() = runTest {
    val store = RecordingSettingsStore(Settings(dynamicColor = true, themeMode = ThemeMode.SYSTEM))

    settingsIndexPresenter(FakeNavigator(SettingsScreen), store).test {
      val state = awaitState { row(it, SettingsSection.APPEARANCE).value == "System · Dynamic" }
      assertEquals("System · Dynamic", row(state, SettingsSection.APPEARANCE).value)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-92: a failed automatic backup states its reason beside the schedule. */
  @Test
  fun aFailedAutomaticBackupShowsOnTheBackupRow() = runTest {
    val store = RecordingSettingsStore(Settings(autoBackup = AutoBackup.WEEKLY))
    val results =
      FakeAutoBackupResultStore(AutoBackupResult(failure = "Folder permission was lost"))

    settingsIndexPresenter(FakeNavigator(SettingsScreen), store, results = results).test {
      val state = awaitState {
        row(it, SettingsSection.BACKUP).value ==
          "Every week · Last run failed: Folder permission was lost"
      }
      assertEquals(
        "Every week · Last run failed: Folder permission was lost",
        row(state, SettingsSection.BACKUP).value,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-92: Wi-Fi only off reads as any network, and the interval keeps its own name. */
  @Test
  fun syncWithoutWifiOnlyNamesAnyNetwork() = runTest {
    val store =
      RecordingSettingsStore(
        Settings(syncInterval = SyncInterval.TWELVE_HOURS, wifiOnly = false),
      )

    settingsIndexPresenter(FakeNavigator(SettingsScreen), store).test {
      val state = awaitState {
        row(it, SettingsSection.SYNC).value == "Every 12 hours · Any network"
      }
      assertEquals("Every 12 hours · Any network", row(state, SettingsSection.SYNC).value)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-92: a write to the store reaches the index on the flow's next emission. */
  @Test
  fun theIndexFollowsAStoredWriteWithoutARestart() = runTest {
    val store = RecordingSettingsStore()

    settingsIndexPresenter(FakeNavigator(SettingsScreen), store).test {
      assertEquals("System · Green", row(awaitItem(), SettingsSection.APPEARANCE).value)

      storeUpdate(store) { it.copy(themePreset = ThemePresets.violet.id) }

      assertEquals(
        "System · Violet",
        row(
            awaitState { row(it, SettingsSection.APPEARANCE).value.contains("Violet") },
            SettingsSection.APPEARANCE,
          )
          .value,
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  private suspend fun storeUpdate(
    store: SettingsStore,
    transform: (Settings) -> Settings,
  ) = store.update(transform)
}
