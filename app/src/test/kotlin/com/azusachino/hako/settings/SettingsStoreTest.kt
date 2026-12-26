package com.azusachino.hako.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.azusachino.hako.core.model.TrackerId
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * AC-46: the store's two promises, against a real Preferences DataStore over a file in this test's
 * temporary folder — an empty file reads as the model's defaults, and a value written by one store
 * is there for the next store opened over the same file, which is what makes a choice survive a
 * restart. Source: <https://developer.android.com/topic/libraries/architecture/datastore>.
 */
class SettingsStoreTest {
  @get:Rule val folder = TemporaryFolder()

  /**
   * One store per call: DataStore refuses a second instance for the same file in a process, so the
   * scope is cancelled and joined before the next store opens the file.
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

  /** AC-44 to AC-55: every key of an empty file, at the value the spec states for it. */
  @Test
  fun anEmptyFileReadsAsEveryDefault() = withStore { store ->
    val settings = store.settings.first()

    assertEquals("green", settings.themePreset)
    assertEquals(ThemeMode.SYSTEM, settings.themeMode)
    assertEquals(false, settings.pureBlack)
    assertEquals(GridSize.COMFORTABLE, settings.gridSize)
    assertEquals(LibraryTab.CURRENT, settings.libraryTab)
    assertEquals(SortOrder.LAST_UPDATED, settings.sortOrder)
    assertEquals(true, settings.progressBadges)
    // AC-73: the Collection opens on `All`; AC-66: the grid is the default view; AC-72: every
    // registered plugin starts enabled and pinned for Global Search.
    assertEquals(CollectionTab.ALL, settings.collectionTab)
    assertEquals(CollectionViewMode.GRID, settings.collectionViewMode)
    assertEquals(
      setOf(TrackerId.BANGUMI, TrackerId.ANILIST, TrackerId.HARDCOVER),
      settings.enabledPlugins,
    )
    assertEquals(
      setOf(TrackerId.BANGUMI, TrackerId.ANILIST, TrackerId.HARDCOVER),
      settings.pinnedSearchPlugins,
    )
    assertEquals(SyncInterval.SIX_HOURS, settings.syncInterval)
    assertEquals(false, settings.wifiOnly)
    assertEquals(true, settings.syncOnOpen)
    assertEquals(emptySet<TrackerId>(), settings.importOfferAnswered)
    assertEquals(AutoBackup.OFF, settings.autoBackup)
    assertEquals(AutoBackupKeep.THREE, settings.autoBackupKeep)
    assertNull(settings.autoBackupFolder)
    // The stored model and the model's own defaults agree, so a key added without a mapping fails.
    assertEquals(Settings(), settings)
  }

  /**
   * AC-45 and AC-47: a value written by one store is read by a store opened over the file later.
   */
  @Test
  fun aWrittenValueSurvivesANewStore() {
    withStore { store ->
      store.update {
        it.copy(
          themeMode = ThemeMode.DARK,
          pureBlack = true,
          autoBackup = AutoBackup.WEEKLY,
          autoBackupKeep = AutoBackupKeep.FIVE,
        )
      }
    }

    withStore { store ->
      val settings = store.settings.first()
      assertEquals(ThemeMode.DARK, settings.themeMode)
      assertEquals(true, settings.pureBlack)
      assertEquals(AutoBackup.WEEKLY, settings.autoBackup)
      assertEquals(AutoBackupKeep.FIVE, settings.autoBackupKeep)
      assertEquals(GridSize.COMFORTABLE, settings.gridSize)
    }
  }

  /** AC-72 and AC-73: the plugin and Collection keys a write sets are there for the next store. */
  @Test
  fun thePluginAndCollectionKeysSurviveANewStore() {
    withStore { store ->
      store.update {
        it.copy(
          enabledPlugins = setOf(TrackerId.BANGUMI),
          pinnedSearchPlugins = setOf(TrackerId.BANGUMI, TrackerId.HARDCOVER),
          collectionViewMode = CollectionViewMode.LIST,
          collectionTab = CollectionTab.COMPLETED,
          sortOrder = SortOrder.PROGRESS,
        )
      }
    }

    withStore { store ->
      val settings = store.settings.first()
      assertEquals(setOf(TrackerId.BANGUMI), settings.enabledPlugins)
      assertEquals(setOf(TrackerId.BANGUMI, TrackerId.HARDCOVER), settings.pinnedSearchPlugins)
      assertEquals(CollectionViewMode.LIST, settings.collectionViewMode)
      assertEquals(CollectionTab.COMPLETED, settings.collectionTab)
      assertEquals(SortOrder.PROGRESS, settings.sortOrder)
    }
  }

  /** AC-47 and AC-48: a write reaches a reader without a new store, and names only its own key. */
  @Test
  fun aWriteReachesTheFlowAndLeavesOtherKeysAlone() = withStore { store ->
    store.settings.first()

    store.update { it.copy(wifiOnly = true) }
    store.update { it.copy(pureBlack = true) }

    val settings = store.settings.first()
    assertTrue(settings.wifiOnly)
    assertTrue(settings.pureBlack)
    assertEquals(SyncInterval.SIX_HOURS, settings.syncInterval)
    assertEquals("green", settings.themePreset)
  }

  /** AC-50 and AC-55: the offered trackers and a picked folder round-trip, and `null` clears it. */
  @Test
  fun theOfferedTrackersAndTheFolderRoundTrip() = withStore { store ->
    store.update {
      it.copy(
        importOfferAnswered = setOf(TrackerId.BANGUMI, TrackerId.ANILIST),
        autoBackupFolder = "content://hako/backups",
      )
    }
    assertEquals(
      setOf(TrackerId.BANGUMI, TrackerId.ANILIST),
      store.settings.first().importOfferAnswered,
    )
    assertEquals("content://hako/backups", store.settings.first().autoBackupFolder)

    store.update { it.copy(autoBackupFolder = null) }

    assertNull(store.settings.first().autoBackupFolder)
  }
}
