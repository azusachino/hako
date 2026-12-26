package com.azusachino.hako.duplicates

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.ItemEntity
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.ui.CoverImageTag
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** AC-87: what the list offers, what starts ticked, and that only ticked pairs are merged. */
@RunWith(RobolectricTestRunner::class)
class DuplicatesTest {
  @get:Rule val compose = createComposeRule()

  private lateinit var context: Context
  private lateinit var database: HakoDatabase

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
  }

  @After fun tearDown() = database.close()

  @Test
  fun completedWorksComeLastAndACautionStartsUnticked() = runTest {
    presenter(repository()).test {
      val rows = awaitRows { it.size == 3 }

      assertEquals(listOf("Clear", "Marked!", "Alpha done"), rows.map { it.work.title })
      assertEquals(listOf(true, false, true), rows.map { it.ticked })
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun mergeTakesOnlyTheTickedPairs() = runTest {
    val repository = repository()
    presenter(repository).test {
      val before = expectState { it.rows?.size == 3 }
      before.eventSink(DuplicatesScreen.Event.Toggle("clear-a"))
      val state = expectState { state ->
        state.rows?.none { it.work.found.dropId == "clear-a" && it.ticked } == true
      }

      state.eventSink(DuplicatesScreen.Event.Merge)

      val left = awaitRows { it.size == 2 }
      assertEquals(listOf("Clear", "Marked!"), left.map { it.work.title })
      cancelAndIgnoreRemainingEvents()
    }
    assertEquals(5, repository.state().items.size)
  }

  @Test
  fun differentTakesThePairOffTheListAndMergesNothing() = runTest {
    val repository = repository()
    presenter(repository).test {
      val state = expectState { it.rows?.size == 3 }
      state.eventSink(DuplicatesScreen.Event.Different(state.rows!!.first().work))

      assertEquals(
        listOf("Marked!", "Alpha done"),
        awaitRows { it.size == 2 }.map { it.work.title },
      )
      cancelAndIgnoreRemainingEvents()
    }
    assertEquals(6, repository.state().items.size)
  }

  @Test
  fun theListNamesBothTrackersAndTheButtonSaysHowManyItMerges() = runTest {
    val works = repository().duplicates().first().associateBy { it.title }
    val events = mutableListOf<DuplicatesScreen.Event>()
    val rows =
      listOf(
        DuplicatesScreen.Row(works.getValue("Clear"), ticked = true),
        DuplicatesScreen.Row(works.getValue("Marked!"), ticked = false),
      )
    compose.setContent {
      DuplicatesUi().Content(DuplicatesScreen.State(rows) { events += it }, Modifier)
    }

    compose.onNodeWithText("Bangumi: Clear", substring = true).assertExists()
    compose.onNodeWithText("AniList: Clear", substring = true).assertExists()
    compose
      .onNodeWithText("Only a mark like ! differs, which can mean a sequel", substring = true)
      .assertExists()
    compose.onNodeWithText("Merge 1").performClick()

    assertEquals(listOf<DuplicatesScreen.Event>(DuplicatesScreen.Event.Merge), events)
  }

  /**
   * AC-94: a duplicate row with no cover leaves out the cover box and its gap, so its names start
   * closer to the tick and the row is only as tall as its text.
   */
  @Test
  fun aRowWithoutACoverLeavesOutTheCoverBoxAndItsSpace() = runTest {
    val works = repository().duplicates().first().associateBy { it.title }
    val rows =
      listOf(
        DuplicatesScreen.Row(works.getValue("Clear"), ticked = true),
        DuplicatesScreen.Row(works.getValue("Alpha done"), ticked = false),
      )
    var density = Density(1f)
    compose.setContent {
      density = LocalDensity.current
      DuplicatesUi().Content(DuplicatesScreen.State(rows) {}, Modifier)
    }

    compose.onAllNodesWithTag(CoverImageTag, useUnmergedTree = true).assertCountEquals(1)
    compose.onNodeWithText("Bangumi: Alpha done", useUnmergedTree = true).assertIsDisplayed()

    val coveredName =
      compose.onNodeWithText("Bangumi: Clear", useUnmergedTree = true).getUnclippedBoundsInRoot()
    val uncoveredName =
      compose
        .onNodeWithText("Bangumi: Alpha done", useUnmergedTree = true)
        .getUnclippedBoundsInRoot()
    assertEquals(60.dp, coveredName.left - uncoveredName.left)
    val rowNodes =
      compose.onAllNodesWithTag("duplicates.row", useUnmergedTree = true).fetchSemanticsNodes()
    val uncoveredRow = rowNodes.last().boundsInRoot
    val first =
      compose
        .onNodeWithText("Bangumi: Alpha done", useUnmergedTree = true)
        .fetchSemanticsNode()
        .boundsInRoot
    val meta =
      compose
        .onNodeWithText("Anime · Completed", substring = true, useUnmergedTree = true)
        .fetchSemanticsNode()
        .boundsInRoot
    val padding = with(density) { 16.dp.toPx() }
    assertTrue(
      "the row is only as tall as its text: ${uncoveredRow.height} vs ${meta.bottom - first.top + padding}",
      kotlin.math.abs(uncoveredRow.height - (meta.bottom - first.top + padding)) < 1f,
    )
  }

  /** AC-94: a no-cover duplicate row holds at 412dp wide and 200% font scale. */
  @Test
  @org.robolectric.annotation.Config(qualifiers = "w412dp-h1200dp")
  fun noCoverDuplicateRowsHoldAt412dpAnd200PercentFontScale() = runTest {
    val works = repository().duplicates().first().associateBy { it.title }
    val rows =
      listOf(
        DuplicatesScreen.Row(works.getValue("Clear"), ticked = true),
        DuplicatesScreen.Row(works.getValue("Alpha done"), ticked = false),
      )
    var density = Density(1f)
    compose.setContent {
      density = LocalDensity.current
      val base = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2f)) {
        DuplicatesUi().Content(DuplicatesScreen.State(rows) {}, Modifier)
      }
    }

    val rowNodes =
      compose.onAllNodesWithTag("duplicates.row", useUnmergedTree = true).fetchSemanticsNodes()
    assertEquals(2, rowNodes.size)
    for (row in rowNodes) {
      val right = with(density) { row.boundsInRoot.right.toDp() }
      assertTrue("row ends inside 412dp: $right", right <= 412.dp)
    }
    compose.onNodeWithText("Bangumi: Alpha done", useUnmergedTree = true).assertIsDisplayed()
    compose.onAllNodesWithText("Different").assertCountEquals(2)
  }

  @Test
  fun nothingTickedMergesNothingAndAnEmptyListSaysSo() = runTest {
    val work = repository().duplicates().first().first()
    val state =
      mutableStateOf(
        DuplicatesScreen.State(listOf(DuplicatesScreen.Row(work, ticked = false))) {},
      )
    compose.setContent { DuplicatesUi().Content(state.value, Modifier) }
    compose.onNodeWithText("Merge 0").assertIsNotEnabled()

    state.value = DuplicatesScreen.State(emptyList()) {}

    compose.onNodeWithText("No duplicates.").assertIsDisplayed()
  }

  private suspend fun CircuitReceiveTurbine<DuplicatesScreen.State>.awaitRows(
    predicate: (List<DuplicatesScreen.Row>) -> Boolean,
  ): List<DuplicatesScreen.Row> = expectState { it.rows?.let(predicate) == true }.rows!!

  private suspend fun CircuitReceiveTurbine<DuplicatesScreen.State>.expectState(
    predicate: (DuplicatesScreen.State) -> Boolean,
  ): DuplicatesScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  private fun presenter(repository: HakoRepository) =
    DuplicatesPresenter(FakeNavigator(DuplicatesScreen), repository)

  /** Three pairs: a clear one, one whose names differ by a mark, and a completed one. */
  private suspend fun repository(): HakoRepository {
    val repository = newRepository(database, FakeScheduler())
    val items =
      pair("done", "Alpha done", "Alpha done", Status.COMPLETED) +
        pair(
          "clear",
          "Clear",
          "Clear",
          Status.CURRENT,
          coverUrl = "file:///hako-fixture/clear.jpg",
        ) +
        pair("marked", "Marked!", "Marked!!", Status.CURRENT)
    // The title is the app's own column, so the rows go in first and the links after.
    database
      .hakoDao()
      .insertItems(
        items.map {
          ItemEntity(
            id = it.id,
            title = it.links.single().confirmed!!.title!!,
            kind = it.kind,
            status = it.status,
            progress = it.progress,
            total = it.total,
            statusChangedAt = NOW,
            updatedAt = NOW,
          )
        },
      )
    repository.save(SyncState(items = items))
    assertTrue(repository.duplicates().first().size == 3)
    return repository
  }

  private fun pair(
    id: String,
    name: String,
    other: String,
    status: Status,
    coverUrl: String? = null,
  ) =
    listOf(
      item("$id-b", TrackerId.BANGUMI, name, status, coverUrl),
      item("$id-a", TrackerId.ANILIST, other, status, coverUrl),
    )

  private fun item(
    id: String,
    tracker: TrackerId,
    name: String,
    status: Status,
    coverUrl: String?,
  ) =
    Item(
      id = id,
      kind = Kind.ANIME,
      status = status,
      progress = 12,
      total = 12,
      statusChangedAt = NOW,
      updatedAt = NOW,
      links =
        listOf(
          Link(
            tracker,
            "r-$id",
            confirmed = RemoteEntry("r-$id", status, 12, NOW, name, coverUrl = coverUrl),
          ),
        ),
    )
}
