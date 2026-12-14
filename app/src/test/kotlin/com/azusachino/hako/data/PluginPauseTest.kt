package com.azusachino.hako.data

import android.content.Context
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.sync.SyncDriver
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-72's pause: with a plugin disabled, `pull` asks nothing of it and `drain` sends none of its
 * owed writes — they stay queued — while its `Link` rows survive; re-enabled, the next drain sends
 * them exactly as they were owed.
 */
@RunWith(RobolectricTestRunner::class)
class PluginPauseTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private val scheduler = FakeScheduler()

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
  }

  @After
  fun tearDown() {
    database.close()
  }

  /** AniList disabled in the store, its tracker signed in, one owed write waiting on its link. */
  private fun repository(store: SettingsStore): Triple<HakoRepository, FakeTracker, TokenStore> {
    val tokens = newTokenStore(context)
    tokens.save(TrackerId.ANILIST, "token-anilist")
    val aniList =
      FakeTracker(
        TrackerId.ANILIST,
        entry = RemoteEntry("remote-anilist", Status.PLANNING, progress = 0, updatedAt = NOW),
      )
    val byId = mapOf(TrackerId.ANILIST to aniList)
    val repository =
      HakoRepository(
        database = database,
        driver = SyncDriver(byId),
        tokenStore = tokens,
        scheduler = scheduler,
        plugins = TrackerPluginRegistry(store),
        trackers = byId,
        clock = { NOW },
      )
    return Triple(repository, aniList, tokens)
  }

  private suspend fun HakoRepository.saveOwedItem() {
    save(
      SyncState(
        items =
          listOf(
            Item(
              id = "a1",
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 4,
              total = 12,
              statusChangedAt = NOW,
              links =
                listOf(
                  Link(
                    tracker = TrackerId.ANILIST,
                    remoteId = "remote-anilist",
                    offset = 0,
                    owed = OwedWrite(status = Status.CURRENT, progress = 4),
                  ),
                ),
            ),
          ),
      ),
    )
  }

  @Test
  fun aDisabledPluginIsNotAskedItsOwedWritesStayQueuedAndTheyResumeWhenEnabled() = runTest {
    val store =
      FakeSettingsStore(Settings(enabledPlugins = setOf(TrackerId.BANGUMI, TrackerId.HARDCOVER)))
    val (repository, aniList, tokens) = repository(store)
    repository.saveOwedItem()

    // Disabled: the pull asks the plugin for nothing — no read, no collection read either, so no
    // merge from it at all. Any call recorded means the pause leaked.
    val pulled = repository.pull()
    assertTrue("pull asked a disabled plugin", aniList.calls.isEmpty())

    // Disabled: the drain sends none of its owed writes; they stay queued for the resume. It
    // asks nothing of the plugin either — no read, no write, no call of any kind.
    val drained = repository.drain()
    assertTrue("drain asked a disabled plugin", aniList.calls.isEmpty())
    val held = repository.state().item("a1")!!.link(TrackerId.ANILIST)!!
    assertTrue("the owed write did not survive the pause", held.owed != null)
    assertEquals(4, held.owed!!.progress)
    assertEquals(Status.CURRENT, held.owed!!.status)
    // Held whole: never attempted, never failed, not waiting on a timer, the tracker neither
    // signed out nor stripped of its token while the pause held.
    assertEquals(0, held.owed!!.attempts)
    assertEquals(null, held.owed!!.failure)
    assertEquals(null, held.owed!!.dueAt)
    assertFalse(TrackerId.ANILIST in repository.state().signedOut)
    assertEquals("token-anilist", tokens.token(TrackerId.ANILIST))
    assertTrue(aniList.writes.isEmpty())
    // The link row itself survives whole.
    assertNotNull(held)
    // Disabled: the workers' reschedule must not put the drain on a timer — nothing sends the
    // write while the plugin is paused, so a zero-delay drain would spin until it is re-enabled.
    repository.rescheduleOwed(pulled)
    repository.rescheduleOwed(drained)
    assertTrue("a disabled plugin's owed write scheduled a drain", scheduler.drains.isEmpty())

    // Re-enabled: the next drain sends the write it owed all along.
    store.update { it.copy(enabledPlugins = TrackerId.entries.toSet()) }
    repository.drain()
    val resumed = repository.state().item("a1")!!.link(TrackerId.ANILIST)!!
    assertEquals(null, resumed.owed)
    assertEquals(listOf(Triple(TrackerId.ANILIST, Status.CURRENT, 4)), aniList.writes)
    assertFalse(aniList.calls.none { it == "write" })
  }

  /** The contrast case: the same steps with the plugin enabled talk to the tracker. */
  @Test
  fun anEnabledPluginIsReadAndWrittenAsUsual() = runTest {
    val store = FakeSettingsStore()
    val (repository, aniList, _) = repository(store)
    repository.saveOwedItem()

    repository.pull()
    assertTrue(aniList.calls.any { it == "read" })

    repository.drain()
    assertEquals(listOf(Triple(TrackerId.ANILIST, Status.CURRENT, 4)), aniList.writes)
    assertEquals(null, repository.state().item("a1")!!.link(TrackerId.ANILIST)!!.owed)
  }
}
