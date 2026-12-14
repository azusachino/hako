package com.azusachino.hako.plugin

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerPlugin
import com.azusachino.hako.settings.PreferencesSettingsStore
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.trackers.TrackerPlugins
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * AC-72: the registry over `:trackers`' descriptors and the `enabledPlugins` /
 * `pinnedSearchPlugins` DataStore keys. One descriptor per registered tracker, the enable and pin
 * keys decide what pull, drain and Global Search see, and disabling a plugin removes it from the
 * query set without touching any descriptor.
 */
class TrackerPluginRegistryTest {
  @get:Rule val folder = TemporaryFolder()

  /** One store per call, as DataStore refuses a second instance for one file in a process. */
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

  /**
   * AC-72: one descriptor per registered tracker, and each kind the descriptor agrees with core.
   */
  @Test
  fun theRegistryListsOneDescriptorPerTracker() {
    withStore { store ->
      val registry = TrackerPluginRegistry(store)

      val ids = registry.descriptors().map { it.id }
      assertEquals(listOf(TrackerId.BANGUMI, TrackerId.ANILIST, TrackerId.HARDCOVER), ids)
      assertEquals(TrackerPlugins.all, registry.descriptors())
      assertEquals(TrackerPlugins.bangumi, registry.plugin(TrackerId.BANGUMI))
    }
  }

  /** AC-72: every plugin starts enabled and pinned, so search and sync run out of the box. */
  @Test
  fun everyPluginStartsEnabledAndPinned() = withStore { store ->
    val registry = TrackerPluginRegistry(store)

    assertEquals(TrackerPlugins.all, registry.enabled.first())
    assertEquals(
      TrackerPlugins.all.filter { it.supports(Kind.BOOK) },
      registry.pinnedFor(Kind.BOOK).first(),
    )
    assertEquals(
      TrackerPlugins.all.filter { it.supports(Kind.ANIME) },
      registry.pinnedFor(Kind.ANIME).first(),
    )
    // The defaults are the settings model's own, so a key added without a default fails here.
    assertEquals(Settings(), store.settings.first())
  }

  /** AC-72: disabling a plugin pauses its search while the descriptors stay whole. */
  @Test
  fun aDisabledPluginLeavesTheEnabledAndPinnedSetsUntilItIsEnabledAgain() = withStore { store ->
    val registry = TrackerPluginRegistry(store)
    store.update {
      it.copy(
        enabledPlugins = setOf(TrackerId.BANGUMI, TrackerId.HARDCOVER),
        pinnedSearchPlugins = setOf(TrackerId.HARDCOVER),
      )
    }

    assertEquals(
      listOf(TrackerId.BANGUMI, TrackerId.HARDCOVER),
      registry.enabled.first().map { it.id },
    )
    assertEquals(listOf(TrackerId.HARDCOVER), registry.pinnedFor(Kind.BOOK).first().map { it.id })
    assertEquals(emptyList<TrackerPlugin>(), registry.pinnedFor(Kind.ANIME).first())
    assertEquals(3, registry.descriptors().size)

    store.update {
      it.copy(enabledPlugins = setOf(TrackerId.BANGUMI, TrackerId.ANILIST, TrackerId.HARDCOVER))
    }
    assertEquals(TrackerPlugins.all, registry.enabled.first())
  }
}
