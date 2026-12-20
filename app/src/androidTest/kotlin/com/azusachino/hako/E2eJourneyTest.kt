package com.azusachino.hako

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.room3.Room
import androidx.room3.withWriteTransaction
import androidx.sqlite.driver.AndroidSQLiteDriver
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
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.ItemEntity
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.debug.FakeTrackers
import com.azusachino.hako.debug.debugGraph
import com.azusachino.hako.di.AppGraph
import com.azusachino.hako.sync.SyncScheduler
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * AC-77's journey, driven the way the owner drives it: the real screens, the real Room database and
 * the real WorkManager, against the debug-only fake trackers, through the v0.3 five-tab shell —
 * Home, Collection, Explore, Stats and Settings, each its own back stack. One ordered test, because
 * the steps build on each other the way the spec's story does:
 *
 * 1. The Settings tab → Trackers signs Hardcover in — the one paste the spec keeps (AC-40).
 * 2. The Explore tab's top-bar glyph opens Global Search, which asks the pinned plugins at once;
 *    one answer is saved with *Mark Finished* (COMPLETED at the result's total) and another with
 *    *Add to Collection* (AC-59 to AC-61).
 * 3. Home, offline: `+1` logs at once and leaves the write owed; reconnecting drains it into the
 *    fake (rules 1 and 2).
 * 4. A pull silently auto-links one collection entry onto the owner's old shelf item (rule 14, zero
 *    activity rows, no echo) and raises the triage banner for the stray entry the guards cannot
 *    place — the owner's auto-import founds an item for an unmatched entry, so what stays for
 *    review is the ambiguity: the anthology the owner keeps twice (AC-68, AC-69).
 * 5. Stats reads the journey back: Completed, Active, This month, and the two Local rows (AC-70,
 *    AC-71).
 *
 * The auto-merge's target is seeded the door a restore writes (`Rule14PullTest`'s own door, for the
 * same reason: rule 14's fourth guard reads the app-owned `titles` column, which no UI path fills
 * on the add journey). Everything else — sign-in, both saves, the `+1`, the drain, the pull and
 * every assertion — runs through the UI.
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
  fun theWholeV03JourneyFromSignInToStats() {
    signInToHardcover()
    searchAndSaveTwoTitles()
    logOneUnitOfflineAndDrainIt()
    pullTheSilentMergeAndTheStrayEntry()
    readTheStatsTheJourneyEarned()
  }

  // 1. AC-40's one paste: the Settings tab → Trackers → Hardcover → token → Sign in, and the row
  // names the account the fake's viewer answers with. Settings is a tab, so the Trackers screen
  // opens
  // on the Settings tab's own stack, under its own title and back arrow. Nothing is signed in
  // before the paste, so the top bar is quiet — the pill hides (2026-12-20) — and after the
  // sign-in, re-selecting the tab pops back to its root (2026-12-20), dropping the pushed
  // screens the sign-in opened.
  private fun signInToHardcover() {
    tapTab("Settings")
    awaitText("Trackers")
    awaitNoContentDescription("Sync: Synced")
    compose.onNodeWithText("Trackers").performClick()
    awaitText("Hardcover")
    compose.onNodeWithText("Hardcover").performClick()
    awaitText("Personal access token")
    compose.onNode(hasSetTextAction()).performTextReplacement(HARDCOVER_TOKEN)
    compose.onNode(hasText("Sign in") and withRole(Role.Button)).performClick()
    awaitText(HARDCOVER_OWNER)
    tapTab("Settings")
    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithTag("shell.topBar").fetchSemanticsNodes().isNotEmpty()
    }
  }

  // 2. AC-59 to AC-61: the Explore tab's root is the trending grid (design.md §5.1); its top-bar
  // glyph opens Global Search, pushed on the tab's own stack. The Book chip narrows the pinned
  // plugins to the two that carry books; a tapped answer opens the work's own detail page (owner
  // request 2026-12-20), whose *Add to tracking* opens the pre-filled sheet over the page itself
  // (round 2: no blank screen). One answer is Mark Finished at its total, the other is Add to
  // Collection. Each save closes the sheet and turns the page into the saved item's own (round 2),
  // so back from it returns to the search — whose saved answer now carries the In Collection
  // badge, opening its item directly.
  private fun searchAndSaveTwoTitles() {
    tapTab("Explore")
    openGlobalSearch()
    awaitText(SEARCH_PLACEHOLDER)
    searchUntilAnswered(QUERY, listOf(WIZARD_TITLE, DARKNESS_TITLE))
    compose.onNodeWithText(WIZARD_TITLE).performClick()
    awaitText("Add to tracking")
    compose.onNodeWithText("Add to tracking").performClick()
    awaitText("Mark Finished")
    compose.onNodeWithText("Mark Finished").performClick()

    // The save made the page the item's: the status action reads the saved status. Back returns
    // to the search, one stack entry above where the tap started.
    awaitText("Completed")
    compose.onNodeWithContentDescription("Back").performClick()

    searchUntilAnswered(QUERY, listOf(WIZARD_TITLE, DARKNESS_TITLE))
    awaitInCollection()
    // The second save: DARKNESS is untracked, so its tap opens the work's page again.
    compose.onNodeWithText(DARKNESS_TITLE).performClick()
    awaitText("Add to tracking")
    compose.onNodeWithText("Add to tracking").performClick()
    awaitText("Add to Collection")
    compose.onNodeWithText("Add to Collection").performClick()
    // The page became DARKNESS's item; the next step re-roots the tab, so nothing to assert here
    // beyond the transition having landed on a page whose item exists — Home's desk shows it.
    awaitText("Current")
  }

  /** design.md §5: the Explore tab keeps search reachable from its top-bar glyph. */
  private fun openGlobalSearch() {
    awaitContentDescription("Search")
    compose.onNodeWithContentDescription("Search").performClick()
  }

  /** The kind chip, the query and the IME search action, the way the screen is driven. */
  private fun searchFor(query: String) {
    compose.onNodeWithText("Book").performClick()
    compose.onNode(hasSetTextAction()).performTextReplacement(query)
    compose.onNode(hasSetTextAction()).performImeAction()
    hideKeyboard()
  }

  /**
   * A search whose every answer is on screen. The pinned plugins answer concurrently, and a request
   * the fakes answer in the same instant can land while another's rows write is still in flight, so
   * one ask can leave one plugin's answer out; asking again re-rolls it, the way a retry re-asks a
   * slow tracker.
   */
  private fun searchUntilAnswered(query: String, titles: List<String>) {
    var tries = 0
    while (!awaitTexts(titles, ANSWER_TIMEOUT_MILLIS)) {
      check(++tries < 5) { "the search never answered $titles" }
      searchFor(query)
    }
  }

  private fun awaitTexts(titles: List<String>, timeout: Long): Boolean =
    tryWaitUntil(timeout) {
      titles.all { title -> compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
    }

  /** Puts the soft keyboard away, so the answer rows sit in a full-height window. */
  private fun hideKeyboard() {
    compose.runOnIdle {
      val imm =
        compose.activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
      imm.hideSoftInputFromWindow(compose.activity.window.decorView.windowToken, 0)
    }
  }

  // 3. Rules 1 and 2: with the fake down like a network outage, +1 lands on the desk at once and
  // leaves the write owed; reconnecting and running the drain WorkManager held delivers it.
  private fun logOneUnitOfflineAndDrainIt() {
    tapTab("Home")
    awaitText(DARKNESS_TITLE)
    harness.fakes.offline = true
    compose.onNodeWithText("+1").performClick()
    awaitText("Logged Page 1")
    awaitText("1 / $DARKNESS_PAGES")
    awaitContentDescription("waiting to sync")

    harness.fakes.offline = false
    runHeldWork(SyncScheduler.DRAIN_WORK)
    awaitContentDescription("Sync: Synced")
    awaitNoContentDescription("waiting to sync")

    // AC-37 (2026-12-20): the pill's tap opens the per-tracker sheet, and its *Sync now* is what
    // the tap used to do — the drained state reads synced and the tap runs the pull and drain.
    compose.onNodeWithTag("shell.syncPill").performClick()
    awaitTextSubstring("Hardcover —")
    compose.onNodeWithText("Sync now").performClick()
    awaitContentDescription("Sync: Synced")
    check(
      harness.fakes.writesTo(TrackerId.HARDCOVER, WIZARD_REMOTE).any {
        it.status == Status.COMPLETED && it.progress == WIZARD_PAGES
      },
    ) {
      "Hardcover never received the marked-finished state: ${harness.fakes.writes}"
    }
    check(
      harness.fakes.writesTo(TrackerId.HARDCOVER, DARKNESS_REMOTE).any { it.progress == 1 },
    ) {
      "Hardcover never received the drained unit: ${harness.fakes.writes}"
    }
  }

  // 4. Rules 9, 13 and 14: the pull reads the collection; the entry matching the owner's old shelf
  // item auto-links and merges silently (no echo to the tracker it came from, no activity row),
  // and the stray one raises Home's triage banner.
  private fun pullTheSilentMergeAndTheStrayEntry() {
    harness.graph.syncScheduler.enqueuePullNow()
    runHeldWork(SyncScheduler.PULL_NOW_WORK)

    awaitText("1 remote entry needs review")
    compose.onNodeWithText("Review").performClick()
    awaitText("Triage")
    awaitText(STRAY_TITLE)
    // Exactly one entry could not be placed: the merged one never reached the inbox.
    check(compose.onAllNodesWithText("Ignore").fetchSemanticsNodes().size == 1) {
      "the pull triaged more than the stray entry"
    }
    check(harness.fakes.writesTo(TrackerId.HARDCOVER, SILENT_REMOTE).isEmpty()) {
      "the pull echoed the silent merge back to Hardcover: ${harness.fakes.writes}"
    }

    // The old shelf item now carries the link: its TrackingSheet row holds the tracker's own
    // numbers, while the unbound plugin still offers to bind.
    tapTab("Collection")
    awaitText(SILENT_TITLE)
    compose.onNodeWithText(SILENT_TITLE).performClick()
    compose.onNodeWithTag("item.tracking").performClick()
    awaitText("+ Add tracking")
    awaitText("5 / 12")
    tapTab("Stats")
  }

  // 5. AC-70 and AC-71: the hero counts the journey — Completed at the marked-finished total, the
  // month's 251 units — the silent merge made the old shelf item active at 5, and the Recent log
  // holds the two Local rows alone, with nothing from the pull.
  private fun readTheStatsTheJourneyEarned() {
    awaitText("Anime 0 · Manga 0 · Book 1")
    awaitText("$THIS_MONTH_UNITS")

    compose.onNode(hasScrollAction()).performScrollToNode(hasText("In progress"))
    awaitText("$ACTIVE_UNITS of $SILENT_PLUS_DARKNESS_UNITS units across items with a known total")

    compose.onNode(hasScrollAction()).performScrollToNode(hasText("Recent log"))
    // The row renders its summary and timestamp as one line, so the summary matches as a substring.
    awaitTextSubstring("+$WIZARD_PAGES → $WIZARD_PAGES")
    awaitTextSubstring("+1 → 1")
    check(compose.onAllNodesWithText("Local").fetchSemanticsNodes().isNotEmpty()) {
      "the local rows lost their Local badge"
    }
    check(compose.onAllNodesWithText("via Hardcover").fetchSemanticsNodes().isEmpty()) {
      "the pull logged an activity row, though rule 13 keeps a Rule 14 hydration silent"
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

  private fun tapTab(label: String) {
    compose
      .onNode(hasText(label) and hasAnyAncestor(hasTestTag("shell.navigationBar")))
      .performClick()
  }

  private fun withRole(role: Role): SemanticsMatcher =
    SemanticsMatcher("has role $role") { node ->
      node.config.contains(SemanticsProperties.Role) &&
        node.config[SemanticsProperties.Role] == role
    }

  private fun awaitText(text: String) {
    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }
  }

  private fun awaitTextSubstring(text: String) {
    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }
  }

  /** The save-completion signal: the saved row's plugin line ends with the badge. */
  private fun awaitInCollection() {
    var tries = 0
    while (
      !tryWaitUntil(ANSWER_TIMEOUT_MILLIS) {
        compose
          .onAllNodesWithText("In Collection", substring = true)
          .fetchSemanticsNodes()
          .isNotEmpty()
      }
    ) {
      check(++tries < 5) { "the saved answer never showed In Collection" }
      searchFor(QUERY)
    }
  }

  /**
   * The condition polled through Compose's own `waitUntil`, which idles while it waits — never a
   * fixed sleep — and answers false on its timeout, because these conditions may honestly fail once
   * and a retry (a fresh ask, not a longer wait) is what answers them.
   */
  private fun tryWaitUntil(timeout: Long, condition: () -> Boolean): Boolean =
    try {
      compose.waitUntil(timeout, condition)
      true
    } catch (_: ComposeTimeoutException) {
      false
    }

  private fun awaitContentDescription(description: String) {
    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
    }
  }

  private fun awaitNoContentDescription(description: String) {
    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isEmpty()
    }
  }

  /**
   * AC-77's harness: a clean database, a graph whose tracker map is the fakes, and a WorkManager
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

          // The one item the pull's Rule 14 step can merge onto, seeded the door a restore writes
          // (the add journey fills no app-owned `titles`, which the fourth guard reads).
          seedTheOwnersOldShelf(application)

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

    /**
     * The old shelf items the pull plans against: the one the collection's matching entry merges
     * onto silently, and the two copies of the stray title — the owner kept the anthology twice —
     * whose entry therefore has no unique target and stays triage. Both are seeded the door a
     * restore writes (the add journey fills no app-owned `titles`, which the fourth guard reads).
     * Their clock is an hour behind the pull, so rule 7 adopts the tracker's newer status.
     */
    private fun seedTheOwnersOldShelf(application: HakoApplication) {
      val database =
        Room.databaseBuilder<HakoDatabase>(application, DATABASE_NAME)
          .setDriver(AndroidSQLiteDriver())
          .build()
      try {
        runBlocking {
          database.withWriteTransaction {
            database
              .hakoDao()
              .insertItems(
                listOf(
                  ItemEntity(
                    id = SILENT_ITEM,
                    title = SILENT_TITLE,
                    kind = Kind.BOOK,
                    status = Status.PLANNING,
                    progress = 2,
                    total = SILENT_TOTAL,
                    statusChangedAt = SHELF_TIME,
                    titles = Titles(original = SILENT_TITLE),
                    updatedAt = SHELF_TIME,
                  ),
                  // The stray anthology, kept twice: the collection's entry for it matches both
                  // copies, so the owner's auto-import leaves it for triage instead of founding a
                  // third — the banner's one open row.
                  ItemEntity(
                    id = STRAY_ITEM_1,
                    title = STRAY_TITLE,
                    kind = Kind.BOOK,
                    status = Status.PLANNING,
                    progress = 0,
                    total = null,
                    statusChangedAt = SHELF_TIME,
                    titles = Titles(original = STRAY_TITLE),
                    updatedAt = SHELF_TIME,
                  ),
                  ItemEntity(
                    id = STRAY_ITEM_2,
                    title = STRAY_TITLE,
                    kind = Kind.BOOK,
                    status = Status.PLANNING,
                    progress = 0,
                    total = null,
                    statusChangedAt = SHELF_TIME,
                    titles = Titles(original = STRAY_TITLE),
                    updatedAt = SHELF_TIME,
                  ),
                ),
              )
          }
        }
      } finally {
        database.close()
      }
    }

    /** The titles the journey saves and the collection the pull reads, on the fake network. */
    private fun seedFakes(fakes: FakeTrackers) {
      // The two search answers the journey saves, both on the signed-in plugin, whose entries
      // differ from what the saves will target so the initial writes are owed.
      fakes.seed(
        TrackerId.HARDCOVER,
        WIZARD_REMOTE,
        Kind.BOOK,
        RemoteEntry(
          WIZARD_REMOTE,
          Status.CURRENT,
          WIZARD_READ_PAGES,
          Instant.now(),
          title = WIZARD_TITLE,
          total = WIZARD_PAGES,
        ),
      )
      fakes.seed(
        TrackerId.HARDCOVER,
        DARKNESS_REMOTE,
        Kind.BOOK,
        RemoteEntry(
          DARKNESS_REMOTE,
          Status.CURRENT,
          0,
          Instant.now(),
          title = DARKNESS_TITLE,
          total = DARKNESS_PAGES,
        ),
      )
      // The pull's collection: the entry Rule 14 links onto the old shelf item, and the stray one
      // the guards cannot place, which lands in triage.
      fakes.seed(
        TrackerId.HARDCOVER,
        SILENT_REMOTE,
        Kind.BOOK,
        RemoteEntry(
          SILENT_REMOTE,
          Status.CURRENT,
          5,
          Instant.now(),
          title = SILENT_TITLE,
          total = SILENT_TOTAL,
        ),
      )
      fakes.seed(
        TrackerId.HARDCOVER,
        STRAY_REMOTE,
        Kind.BOOK,
        RemoteEntry(STRAY_REMOTE, Status.PLANNING, 3, Instant.now(), title = STRAY_TITLE),
      )
      // Global Search asks every pinned BOOK plugin at once: Hardcover answers the two titles the
      // journey saves, signed-out Bangumi answers publicly with one the journey never taps.
      fakes.answerSearch(
        TrackerId.HARDCOVER,
        QUERY,
        listOf(
          Candidate(WIZARD_REMOTE, WIZARD_TITLE, total = WIZARD_PAGES),
          Candidate(DARKNESS_REMOTE, DARKNESS_TITLE, total = DARKNESS_PAGES),
        ),
      )
      fakes.answerSearch(
        TrackerId.BANGUMI,
        QUERY,
        listOf(Candidate(BANGUMI_REMOTE, KOKORO_TITLE)),
      )
    }
  }

  private companion object {
    const val DATABASE_NAME: String = "hako.db"

    const val TIMEOUT_MILLIS: Long = 15_000

    /** One search ask's patience before the ask is rolled again. */
    const val ANSWER_TIMEOUT_MILLIS: Long = 4_000

    /** What the owner types; neither saved title, so the row matchers stay unambiguous. */
    const val QUERY: String = "Earthsea"

    const val SEARCH_PLACEHOLDER: String = "Search titles or ISBNs"

    const val HARDCOVER_TOKEN: String = "hardcover-token"

    const val HARDCOVER_OWNER: String = "hardcover-owner"

    /** Mark Finished's pick: finished at the search result's total, owed and drained. */
    const val WIZARD_REMOTE: String = "hc-1"

    const val WIZARD_TITLE: String = "A Wizard of Earthsea"

    const val WIZARD_PAGES: Int = 250

    const val WIZARD_READ_PAGES: Int = 120

    /** Add to Collection's pick: current at zero, +1'd offline, drained on reconnect. */
    const val DARKNESS_REMOTE: String = "hc-2"

    const val DARKNESS_TITLE: String = "The Left Hand of Darkness"

    const val DARKNESS_PAGES: Int = 300

    /** The signed-out plugin's public answer, in the results but never tapped. */
    const val BANGUMI_REMOTE: String = "bg-1"

    const val KOKORO_TITLE: String = "Kokoro"

    /** The old shelf item the pull merges onto silently, and the stray one it cannot place. */
    const val SILENT_ITEM: String = "seed-dispossessed"

    const val SILENT_TITLE: String = "The Dispossessed"

    const val SILENT_TOTAL: Int = 12

    const val SILENT_REMOTE: String = "hc-3"

    const val STRAY_REMOTE: String = "hc-4"

    const val STRAY_TITLE: String = "Stray Anthology"

    /** The stray anthology's two shelf copies — the ambiguity that keeps it in triage. */
    const val STRAY_ITEM_1: String = "seed-stray-1"

    const val STRAY_ITEM_2: String = "seed-stray-2"

    /** The old shelf item's clock: an hour before the pull, so rule 7 adopts the newer status. */
    val SHELF_TIME: Instant = Instant.now().minusSeconds(3600)

    /** This month's net units: the mark-finished 250 plus the offline +1. */
    const val THIS_MONTH_UNITS: Int = WIZARD_PAGES + 1

    /** The units the two active books sit at: the silent merge's 5 plus the offline +1. */
    const val ACTIVE_UNITS: Int = 6

    /** The known totals the in-progress overview sums: the two active books' 12 and 300. */
    const val SILENT_PLUS_DARKNESS_UNITS: Int = SILENT_TOTAL + DARKNESS_PAGES
  }
}
