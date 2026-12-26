package com.azusachino.hako

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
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
 * 3. Offline: the item page's first page puts the book on Home, where a set page logs at once and
 *    leaves the write owed; reconnecting drains it into the fake (rules 1 and 2, AC-62).
 * 4. A pull silently auto-links one collection entry onto the owner's old shelf item (rule 14, zero
 *    activity rows, no echo) and raises the triage banner for the stray entry the guards cannot
 *    place — the owner's auto-import founds an item for an unmatched entry, so what stays for
 *    review is the ambiguity: the anthology the owner keeps twice (AC-68, AC-69).
 * 5. Stats reads the journey back: Completed, Active, This month, and the three Local rows (AC-70,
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
    await(
      description = "Hardcover account name '$HARDCOVER_OWNER' after sign-in",
      detail = ::describeSignInScreen,
    ) {
      compose.onAllNodesWithText(HARDCOVER_OWNER).fetchSemanticsNodes().isNotEmpty()
    }
    tapTab("Settings")
    await("shell.topBar after returning to Settings root") {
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
    searchFor(QUERY)
    awaitSearchSettled(listOf(WIZARD_TITLE, DARKNESS_TITLE))
    check(harness.fakes.searchCount > 0) {
      "expected the initial search to ask the fake trackers, got 0 asks"
    }

    compose.onNodeWithText(WIZARD_TITLE).performClick()
    awaitText("Add to tracking")
    compose.onNodeWithText("Add to tracking").performClick()
    awaitText("Mark Finished")
    compose.onNodeWithText("Mark Finished").performClick()

    // The save made the page the item's: the status action reads the saved status. Back returns
    // to the search, one stack entry above where the tap started, keeping the query, the Book chip
    // and both answers without issuing a new search.
    awaitText("Completed")
    val searchesBeforeTopBarBack = harness.fakes.searchCount
    compose.onNodeWithContentDescription("Back").performClick()

    awaitRestoredSearch(
      query = QUERY,
      titles = listOf(WIZARD_TITLE, DARKNESS_TITLE),
      inCollection = listOf(WIZARD_TITLE),
      label = "after top-bar Back from first save",
    )
    compose.waitForIdle()
    check(harness.fakes.searchCount == searchesBeforeTopBarBack) {
      "top-bar Back triggered a new search: before=$searchesBeforeTopBarBack, after=${harness.fakes.searchCount}"
    }

    // The second save: DARKNESS is untracked, so its tap opens the work's page again.
    compose.onNodeWithText(DARKNESS_TITLE).performClick()
    awaitText("Add to tracking")
    compose.onNodeWithText("Add to tracking").performClick()
    awaitText("Add to Collection")
    compose.onNodeWithText("Add to Collection").performClick()
    awaitText("Current")

    // Return via the system Back dispatcher before switching to Home: the same search state must
    // still be intact with no new search and both saved answers marked In Collection.
    val searchesBeforeSystemBack = harness.fakes.searchCount
    compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    awaitRestoredSearch(
      query = QUERY,
      titles = listOf(WIZARD_TITLE, DARKNESS_TITLE),
      inCollection = listOf(WIZARD_TITLE, DARKNESS_TITLE),
      label = "after system Back from second save",
    )
    compose.waitForIdle()
    check(harness.fakes.searchCount == searchesBeforeSystemBack) {
      "system Back triggered a new search: before=$searchesBeforeSystemBack, after=${harness.fakes.searchCount}"
    }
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

  /** Waits for the search to settle with every expected title visible and no progress bar. */
  private fun awaitSearchSettled(titles: List<String>) {
    await("search results $titles to settle") {
      titles.all { title ->
        compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
      } && compose.onAllNodesWithTag("search.progress").fetchSemanticsNodes().isEmpty()
    }
  }

  /**
   * Waits for the retained search state to be back on screen after Back: the typed query in the
   * input field, the Book chip still selected, every expected answer present, each saved answer
   * carrying *In Collection*, and no search in flight.
   */
  private fun awaitRestoredSearch(
    query: String,
    titles: List<String>,
    inCollection: List<String>,
    label: String,
  ) {
    await(
      "restored search ($label: query='$query', Book selected, results=$titles, inCollection=$inCollection)",
    ) {
      compose
        .onAllNodes(hasSetTextAction() and hasText(query))
        .fetchSemanticsNodes()
        .isNotEmpty() &&
        compose.onAllNodes(hasText("Book") and isSelected()).fetchSemanticsNodes().isNotEmpty() &&
        titles.all { title ->
          compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
        } &&
        inCollection.all { title ->
          compose
            .onAllNodes(hasText(title) and hasText("In Collection", substring = true))
            .fetchSemanticsNodes()
            .isNotEmpty()
        } &&
        compose.onAllNodesWithTag("search.progress").fetchSemanticsNodes().isEmpty()
    }
  }

  /** Puts the soft keyboard away, so the answer rows sit in a full-height window. */
  private fun hideKeyboard() {
    compose.runOnIdle {
      val imm =
        compose.activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
      imm.hideSoftInputFromWindow(compose.activity.window.decorView.windowToken, 0)
    }
  }

  // 3. Rules 1 and 2: with the fake down like a network outage, a set page lands on the desk at
  // once and
  // leaves the write owed; reconnecting and running the drain WorkManager held delivers it.
  private fun logOneUnitOfflineAndDrainIt() {
    // Home lists only what is started, so the first page is logged on the item's own page.
    harness.fakes.offline = true
    tapTab("Collection")
    awaitText(DARKNESS_TITLE)
    compose.onNodeWithText(DARKNESS_TITLE).performClick()
    await("the item page's +1") {
      compose.onAllNodesWithTag("item.increment").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithTag("item.increment").performClick()
    tapTab("Home")
    awaitText("1 / $DARKNESS_PAGES")
    compose.onNodeWithTag("home.progress", useUnmergedTree = true).performClick()
    awaitText("Set Page")
    compose.onNodeWithText("2").performClick()
    compose.onNodeWithText("Set").performClick()
    awaitText("Logged Page 2")
    awaitText("2 / $DARKNESS_PAGES")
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
      harness.fakes.writesTo(TrackerId.HARDCOVER, DARKNESS_REMOTE).any { it.progress == 2 },
    ) {
      "Hardcover never received the drained units: ${harness.fakes.writes}"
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

  // 5. AC-93 and AC-71: the hero counts the journey — one book finished this year, this month and
  // all time (marked finished) — the month chart's legend gives the current year Book 1, the
  // silent merge made the old shelf item active at 5 beside Darkness, so In progress holds two
  // books and no unit total line, and the Recent log holds the three Local rows alone.
  private fun readTheStatsTheJourneyEarned() {
    awaitTagText("stats.finished.thisYear", "1")
    awaitTagText("stats.finished.thisMonth", "1")
    awaitTagText("stats.finished.allTime", "1")

    compose.onNode(hasScrollAction()).performScrollToNode(hasText("Finished by month"))
    awaitText("Finished by month")
    awaitText("Book 1")
    awaitText("Imported works count on the date their tracker last changed them.")

    compose.onNode(hasScrollAction()).performScrollToNode(hasText("By year"))
    awaitText("By year")
    val year = java.time.LocalDate.now().year
    check(compose.onAllNodesWithTag("stats.year.$year").fetchSemanticsNodes().isNotEmpty()) {
      "the By year rows lost the current year $year"
    }

    compose.onNode(hasScrollAction()).performScrollToNode(hasText("In progress"))
    awaitTagText("stats.inProgress.ANIME", "0")
    awaitTagText("stats.inProgress.MANGA", "0")
    awaitTagText("stats.inProgress.BOOK", "2")
    check(compose.onAllNodesWithText("units", substring = true).fetchSemanticsNodes().isEmpty()) {
      "the In progress card still sums units across kinds"
    }

    compose.onNode(hasScrollAction()).performScrollToNode(hasText("Recent log"))
    // The row renders its summary and timestamp as one line, so the summary matches as a substring.
    awaitTextSubstring("+$WIZARD_PAGES → $WIZARD_PAGES")
    awaitTextSubstring("+1 → 2")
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

  private fun await(
    description: String,
    detail: () -> String = { "" },
    condition: () -> Boolean,
  ) {
    try {
      compose.waitUntil(TIMEOUT_MILLIS, condition)
    } catch (e: ComposeTimeoutException) {
      val extra = detail().takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
      throw AssertionError("Timed out after ${TIMEOUT_MILLIS}ms waiting for $description$extra", e)
    }
  }

  /**
   * Diagnostic snapshot for #83 when Hardcover sign-in times out waiting for the account name:
   * reports whether the token sheet is still open, whether the Sign in button is enabled/disabled
   * or a progress indicator is showing, any error text on screen, and visible non-secret labels.
   */
  private fun describeSignInScreen(): String {
    val sheetOpen =
      compose.onAllNodesWithText("Personal access token").fetchSemanticsNodes().isNotEmpty()
    val buttonNodes =
      compose.onAllNodes(hasText("Sign in") and withRole(Role.Button)).fetchSemanticsNodes()
    val buttonState =
      when {
        buttonNodes.isEmpty() -> "absent"
        buttonNodes.any { SemanticsProperties.Disabled in it.config } -> "disabled"
        else -> "enabled"
      }
    val progressVisible =
      compose
        .onAllNodes(
          SemanticsMatcher("has progress bar") {
            SemanticsProperties.ProgressBarRangeInfo in it.config
          },
        )
        .fetchSemanticsNodes()
        .isNotEmpty()
    val texts =
      compose
        .onAllNodes(SemanticsMatcher("has text") { SemanticsProperties.Text in it.config })
        .fetchSemanticsNodes()
        .flatMap { node -> node.config[SemanticsProperties.Text].map { it.text } }
        .distinct()
    val semanticsErrors =
      compose
        .onAllNodes(SemanticsMatcher("has error") { SemanticsProperties.Error in it.config })
        .fetchSemanticsNodes()
        .map { it.config[SemanticsProperties.Error] }
    val errorText =
      (semanticsErrors +
          texts.filter {
            it.contains("rejected", ignoreCase = true) ||
              it.contains("could not", ignoreCase = true) ||
              it.contains("no browser", ignoreCase = true) ||
              it.contains("client id", ignoreCase = true) ||
              it.contains("failed", ignoreCase = true) ||
              it.contains("error", ignoreCase = true)
          })
        .distinct()
        .ifEmpty { listOf("none") }
        .joinToString("; ")
    return "sheetOpen=$sheetOpen, signInButton=$buttonState, busy=$progressVisible, " +
      "errorText=[$errorText], visibleTexts=${texts.joinToString(" | ")}"
  }

  private fun awaitTagText(tag: String, text: String) {
    await("tag '$tag' with text '$text'") {
      compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().any { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
      }
    }
  }

  private fun awaitText(text: String) {
    await("text '$text'") {
      compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }
  }

  private fun awaitTextSubstring(text: String) {
    await("text containing '$text'") {
      compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }
  }

  private fun awaitContentDescription(description: String) {
    await("contentDescription '$description'") {
      compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
    }
  }

  private fun awaitNoContentDescription(description: String) {
    await("contentDescription '$description' to disappear") {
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

    /** Add to Collection's pick: current at zero, two pages offline, drained on reconnect. */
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
  }
}
