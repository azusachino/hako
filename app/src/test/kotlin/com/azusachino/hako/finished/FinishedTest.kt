package com.azusachino.hako.finished

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.azusachino.hako.core.activity.ActivitySource
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.ItemEntity
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** AC-88: what the list offers, and that only the button completes, only what is ticked. */
@RunWith(RobolectricTestRunner::class)
class FinishedTest {
  @get:Rule val compose = createComposeRule()

  private lateinit var database: HakoDatabase
  private val scheduler = FakeScheduler()

  @Before
  fun setUp() {
    database = newDatabase(RuntimeEnvironment.getApplication())
  }

  @After fun tearDown() = database.close()

  @Test
  fun theListHoldsCurrentWorksAtTheirTotalAllTicked() = runTest {
    presenter(repository()).test {
      val rows = awaitRows { it.isNotEmpty() }

      assertEquals(listOf("Alpha", "Beta"), rows.map { it.title })
      assertEquals(listOf("12 / 12", "13 / 12"), rows.map { it.progressLabel })
      assertTrue(rows.all { it.ticked })
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun completeLogsOnlyTheTickedWorksAndOwesTheirTrackers() = runTest {
    val repository = repository()
    presenter(repository).test {
      expectState { it.rows?.size == 2 }.eventSink(FinishedScreen.Event.Toggle("b"))
      val state = expectState { state -> state.rows?.any { !it.ticked } == true }
      // Opening the list and unticking a row changed nothing.
      assertEquals(Status.CURRENT, repository.state().item("a")!!.status)
      assertTrue(scheduler.drains.isEmpty())

      state.eventSink(FinishedScreen.Event.Complete)

      assertEquals(listOf("Beta"), awaitRows { it.size == 1 }.map { it.title })
      cancelAndIgnoreRemainingEvents()
    }
    val after = repository.state()
    val done = after.item("a")!!
    assertEquals(Status.COMPLETED, done.status)
    assertEquals(12, done.progress)
    assertEquals(Status.COMPLETED, done.link(TrackerId.BANGUMI)!!.owed!!.status)
    assertEquals(Status.CURRENT, after.item("b")!!.status)
    assertNull(after.item("b")!!.link(TrackerId.BANGUMI)!!.owed)
    val row = repository.activityLog().first().single()
    assertEquals("a", row.itemId)
    assertEquals(ActivitySource.LOCAL, row.source)
  }

  @Test
  fun aWorkThatNoLongerLooksFinishedIsLeftAlone() = runTest {
    val repository = repository()

    repository.completeFinished(setOf("midway", "paused"))

    assertEquals(Status.CURRENT, repository.state().item("midway")!!.status)
    assertEquals(Status.PAUSED, repository.state().item("paused")!!.status)
    assertTrue(repository.activityLog().first().isEmpty())
  }

  @Test
  fun theScreenNamesTheTrackersAndTheButtonSaysHowManyItMarks() {
    val events = mutableListOf<FinishedScreen.Event>()
    val rows =
      listOf(
        FinishedScreen.Row("a", "Alpha", null, "12 / 12"),
        FinishedScreen.Row("b", "Beta", null, "13 / 12", ticked = false),
      )
    val state = mutableStateOf(FinishedScreen.State(rows) { events += it })
    compose.setContent { FinishedUi().Content(state.value, Modifier) }

    compose.onNodeWithText("also updates your trackers", substring = true).assertIsDisplayed()
    compose.onNodeWithText("Beta").performClick()
    compose.onNodeWithText("Mark 1 completed").performClick()
    assertEquals(listOf(FinishedScreen.Event.Toggle("b"), FinishedScreen.Event.Complete), events)

    state.value = state.value.copy(rows = rows.map { it.copy(ticked = false) })
    compose.onNodeWithText("Mark 0 completed").assertIsNotEnabled()

    state.value = state.value.copy(rows = emptyList())
    compose.onNodeWithText("Nothing left to review.").assertIsDisplayed()
  }

  private suspend fun CircuitReceiveTurbine<FinishedScreen.State>.awaitRows(
    predicate: (List<FinishedScreen.Row>) -> Boolean,
  ): List<FinishedScreen.Row> = expectState { it.rows?.let(predicate) == true }.rows!!

  private suspend fun CircuitReceiveTurbine<FinishedScreen.State>.expectState(
    predicate: (FinishedScreen.State) -> Boolean,
  ): FinishedScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  private fun presenter(repository: HakoRepository) =
    FinishedPresenter(FakeNavigator(FinishedScreen), repository)

  /**
   * Two works at their total and three that are not finished-looking, each linked and confirmed.
   */
  private suspend fun repository(): HakoRepository {
    val repository = newRepository(database, scheduler)
    val seeds =
      listOf(
        row("b", "Beta", Status.CURRENT, 13),
        row("a", "Alpha", Status.CURRENT, 12),
        row("midway", "Midway", Status.CURRENT, 11),
        row("paused", "Paused", Status.PAUSED, 12),
        row("done", "Done", Status.COMPLETED, 12),
      )
    database.hakoDao().insertItems(seeds)
    repository.update { state ->
      state.copy(
        items =
          state.items.map {
            val entry = RemoteEntry("r-${it.id}", it.status, it.progress, NOW)
            it.copy(links = listOf(Link(TrackerId.BANGUMI, entry.remoteId, confirmed = entry)))
          },
      )
    }
    return repository
  }

  private fun row(id: String, title: String, status: Status, progress: Int) =
    ItemEntity(
      id = id,
      title = title,
      kind = Kind.ANIME,
      status = status,
      progress = progress,
      total = 12,
      statusChangedAt = NOW,
      updatedAt = NOW,
    )
}
