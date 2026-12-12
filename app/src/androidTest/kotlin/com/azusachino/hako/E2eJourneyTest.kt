package com.azusachino.hako

import android.content.Context
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestDriver
import androidx.work.testing.WorkManagerTestInitHelper
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.debug.FakeTrackers
import com.azusachino.hako.debug.debugGraph
import com.azusachino.hako.di.AppGraph
import com.azusachino.hako.sync.SyncScheduler
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * AC-24's journey, driven the way the owner drives it: the real screens, the real Room database and
 * the real WorkManager, against the debug-only fake trackers. One ordered test, because the steps
 * build on each other the way the spec's story does.
 *
 * Sources: <https://developer.android.com/develop/ui/compose/testing> for the screen driver and
 * <https://developer.android.com/develop/background-work/background-tasks/testing/persistent/integration-testing>
 * for the WorkManager test driver.
 */
@RunWith(AndroidJUnit4::class)
class E2eJourneyTest {
  /** First, because the graph and WorkManager must exist before the activity reads either. */
  @get:Rule(order = 0) val harness: Harness = Harness()

  @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

  @Test
  fun theWholeJourneyFromSignInToFanOut() {
    signInToAllThreeTrackers()
    addTheAnimeAndLinkBothTrackers()
    logOneEpisodeOffline()
    reconnectAndDrain()
    pullTheRemoteChangeAndSeeItFanOut()
  }

  // 1. AC-1's three sign-ins, through Settings → Trackers → Accounts (AC-46).
  private fun signInToAllThreeTrackers() {
    compose.onNodeWithText("Settings").performClick()
    awaitText("Trackers")
    compose.onNodeWithText("Trackers").performClick()
    awaitText("Accounts")
    compose.onNodeWithText("Accounts").performClick()
    // The accounts rows say this while every tracker is signed out, which is where a fresh run
    // starts; it is the wait that says the Accounts screen, not the Trackers row, is showing.
    awaitText("Not signed in")
    val tokens = listOf("bangumi-token", "anilist-token", "hardcover-token")
    for ((index, token) in tokens.withIndex()) {
      compose.onAllNodes(hasSetTextAction())[index].performScrollTo().performTextInput(token)
      compose.onAllNodesWithText("Sign in")[index].performScrollTo().performClick()
    }
    for (name in harness.fakes.viewerNames.values) awaitText(name)
  }

  // 2. AC-5 to AC-8: back to the Library tab, add, search Bangumi, pick the anime, confirm the
  // AniList counterpart.
  private fun addTheAnimeAndLinkBothTrackers() {
    compose.onNodeWithContentDescription("Back").performClick()
    compose.onNodeWithText("Library").performClick()
    compose.onNodeWithText("Add").performClick()
    compose.onNode(hasSetTextAction()).performTextInput(QUERY)
    compose.onNodeWithText("Search Bangumi").performClick()
    awaitText(BANGUMI_TITLE)
    compose.onNodeWithText(BANGUMI_TITLE).performClick()
    awaitText(ANILIST_TITLE)
    compose.onNodeWithText(ANILIST_TITLE).performClick()

    // The add journey pops back to the list, where the new item is `current` and owed nothing.
    awaitText(BANGUMI_TITLE)
    awaitText("$SYNCED_ROW")
  }

  // 3. AC-9 and AC-12: +1 lands at once with the writes still owed, while the trackers are down.
  private fun logOneEpisodeOffline() {
    harness.fakes.offline = true
    compose.onAllNodesWithText("+1")[0].performClick()
    awaitText(PENDING_ROW)
  }

  // 4. Rule 2 and rule 3: reconnect, run the drain WorkManager was holding, both trackers agree.
  private fun reconnectAndDrain() {
    harness.fakes.offline = false
    runHeldWork(SyncScheduler.DRAIN_WORK)
    awaitText(SYNCED_ROW)
    check(harness.fakes.writesTo(TrackerId.BANGUMI, BANGUMI_REMOTE).any { it.progress == 1 }) {
      "Bangumi never received the drained episode: ${harness.fakes.writes}"
    }
    check(harness.fakes.writesTo(TrackerId.ANILIST, ANILIST_REMOTE).any { it.progress == 1 }) {
      "AniList never received the drained episode: ${harness.fakes.writes}"
    }
  }

  // 5. AC-15, rules 8 and 9: the owner changed AniList on the website; the pull adopts it, fans it
  // out to Bangumi, and writes nothing back to the tracker it came from.
  private fun pullTheRemoteChangeAndSeeItFanOut() {
    harness.fakes.editRemote(
      TrackerId.ANILIST,
      ANILIST_REMOTE,
      progress = 3,
      at = Instant.now().plusSeconds(60),
    )
    harness.graph.syncScheduler.enqueuePullNow()
    runHeldWork(SyncScheduler.PULL_NOW_WORK)

    awaitText("3")
    check(harness.fakes.writesTo(TrackerId.BANGUMI, BANGUMI_REMOTE).any { it.progress == 3 }) {
      "Bangumi never received the fanned-out episode: ${harness.fakes.writes}"
    }
    check(harness.fakes.writesTo(TrackerId.ANILIST, ANILIST_REMOTE).none { it.progress == 3 }) {
      "the pull echoed the change back to the tracker it came from: ${harness.fakes.writes}"
    }
  }

  /**
   * The work is enqueued but held by its network constraint; meet it and let WorkManager run it.
   */
  private fun runHeldWork(uniqueName: String) {
    val infos = harness.workManager.getWorkInfosForUniqueWork(uniqueName).get()
    val held = infos.filter { it.state == WorkInfo.State.ENQUEUED }.map { it.id }
    check(held.isNotEmpty()) { "no work named $uniqueName was waiting: $infos" }
    for (id in held) harness.driver.setAllConstraintsMet(id)
  }

  private fun awaitText(text: String) {
    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }
  }

  /**
   * AC-24's harness: a clean database, a graph whose tracker map is the fakes, and a WorkManager
   * the test drives. Both are built before the activity exists, which is why this rule runs first.
   */
  class Harness : TestRule {
    lateinit var fakes: FakeTrackers
    lateinit var graph: AppGraph
    lateinit var workManager: WorkManager
    lateinit var driver: TestDriver

    override fun apply(base: Statement, description: Description): Statement =
      object : Statement() {
        override fun evaluate() {
          val application = ApplicationProvider.getApplicationContext<HakoApplication>()
          // A run starts where a fresh install does: no items, no tokens, no inbox.
          application.deleteDatabase(DATABASE_NAME)
          TokenStore(java.io.File(application.filesDir, TokenStore.DIR_NAME)).also {
            for (tracker in TrackerId.entries) it.delete(tracker)
          }

          fakes = FakeTrackers()
          seedFakes(fakes)

          // WorkManager's configuration needs a WorkerFactory, and the graph's needs WorkManager,
          // so this factory resolves the graph on first use instead of at construction.
          var resolved: AppGraph? = null
          WorkManagerTestInitHelper.initializeTestWorkManager(
            application,
            Configuration.Builder()
              .setExecutor(SynchronousExecutor())
              .setWorkerFactory(
                object : WorkerFactory() {
                  override fun createWorker(
                    appContext: Context,
                    workerClassName: String,
                    workerParameters: WorkerParameters,
                  ): ListenableWorker? =
                    checkNotNull(resolved) { "a worker ran before the test graph was built" }
                      .workerFactory
                      .createWorker(appContext, workerClassName, workerParameters)
                },
              )
              .build(),
          )
          graph = debugGraph(application, fakes)
          resolved = graph
          application.graphOverride = graph
          workManager = WorkManager.getInstance(application)
          driver = WorkManagerTestInitHelper.getTestDriver(application)!!

          base.evaluate()
        }
      }

    /** The two titles the journey adds, and the searches that find them. */
    private fun seedFakes(fakes: FakeTrackers) {
      fakes.seed(
        TrackerId.BANGUMI,
        BANGUMI_REMOTE,
        Kind.ANIME,
        RemoteEntry(BANGUMI_REMOTE, Status.CURRENT, 0, Instant.now(), title = BANGUMI_TITLE),
      )
      fakes.seed(
        TrackerId.ANILIST,
        ANILIST_REMOTE,
        Kind.ANIME,
        RemoteEntry(ANILIST_REMOTE, Status.CURRENT, 0, Instant.now(), title = ANILIST_TITLE),
      )
      fakes.answerSearch(
        TrackerId.BANGUMI,
        QUERY,
        listOf(
          Candidate(BANGUMI_REMOTE, BANGUMI_TITLE, alternateTitle = BANGUMI_ORIGINAL, total = null),
        ),
      )
      fakes.answerSearch(
        TrackerId.ANILIST,
        BANGUMI_ORIGINAL,
        listOf(Candidate(ANILIST_REMOTE, ANILIST_TITLE, total = null)),
      )
    }
  }

  private companion object {
    const val DATABASE_NAME: String = "hako.db"

    const val TIMEOUT_MILLIS: Long = 15_000

    /** What the owner types; it is neither title, so the row matchers stay unambiguous. */
    const val QUERY: String = "Frieren"

    const val BANGUMI_TITLE: String = "葬送のフリーレン"

    /** Bangumi's original name, which is what the AniList search is asked for (AC-6). */
    const val BANGUMI_ORIGINAL: String = "Sousou no Frieren"

    const val ANILIST_TITLE: String = "Frieren: Beyond Journey's End"

    const val BANGUMI_REMOTE: String = "bg-1"

    const val ANILIST_REMOTE: String = "al-1"

    /** AC-12's row text for the two links, as the home screen renders it. */
    const val SYNCED_ROW: String = "Bangumi synced · AniList synced"

    const val PENDING_ROW: String = "Bangumi pending · AniList pending"
  }
}
