package com.azusachino.hako.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.triage.TriageSheet
import com.azusachino.hako.ui.CoverImageTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-62 and AC-69 from the screen's side: a card's progress label opens the keypad sheet whose
 * `Set` sends the page and answers a snackbar whose `Undo` sends the undo; the triage banner shows
 * only while the open inbox count is above zero and its `Review` opens `TriageSheet` with the three
 * answers; and the empty desk offers Search and Collection with no import control (AC-51). The
 * screen is driven from a state the tests build, the way the presenter hands it one. Source:
 * <https://developer.android.com/develop/ui/compose/testing>.
 */
@RunWith(RobolectricTestRunner::class)
class HomeUiTest {
  @get:Rule val compose = createComposeRule()

  /** AC-62: the card's title, and its progress, with no log shortcut. */
  @Test
  fun aCardShowsItsTitleProgressAndControls() {
    show(state(cards = listOf(card("a1", "First Title", progress = 12, total = 24))))

    compose.onNodeWithText("First Title").assertIsDisplayed()
    compose.onNodeWithText("12 / 24").assertIsDisplayed()
    // The owner dropped both shortcuts on 2026-12-26: the number and the item page are enough.
    compose.onAllNodesWithText("+1").assertCountEquals(0)
    compose.onAllNodesWithText("Finish").assertCountEquals(0)
  }

  /** AC-62: the progress label opens the keypad sheet, and `Set` logs the exact page. */
  @Test
  fun theKeypadSetsAnExactPage() {
    val events = mutableListOf<HomeScreen.Event>()
    show(
      state(
        cards = listOf(card("a1", "First Title", progress = 12, total = 24)),
        onEvent = events::add,
      ),
    )

    compose.onNodeWithTag("home.progress").performClick()

    compose.onNodeWithText("Set Episode").assertIsDisplayed()

    compose.onNodeWithText("4").performClick()
    compose.onNodeWithText("2").performClick()

    compose.onNodeWithText("42").assertIsDisplayed()
    compose.onNodeWithText("Set").performClick()

    assertEquals(listOf(HomeScreen.Event.SetPage("a1", 42)), events)
    compose.onNodeWithText("Logged Episode 42").assertIsDisplayed()

    compose.onNodeWithText("Undo").performClick()

    assertEquals(
      listOf(HomeScreen.Event.SetPage("a1", 42), HomeScreen.Event.Undo("a1")),
      events,
    )
  }

  /**
   * AC-69: with zero open entries, the desk renders no banner node at all — and, checked at one
   * open count, the banner and the sheet it opens in `theBannerOpensTheTriageSheet` below.
   */
  @Test
  fun noOpenEntriesRendersNoBanner() {
    show(state(cards = listOf(card("a1", "First Title")), inboxCount = 0))

    compose.onNodeWithTag("home.triageBanner").assertDoesNotExist()
    compose.onNodeWithTag("home.duplicatesBanner").assertDoesNotExist()
    compose.onNodeWithText("Review").assertDoesNotExist()
  }

  /**
   * AC-69: at an open count above zero the banner shows, and its `Review` opens `TriageSheet` with
   * the entry's names and its three answers; `Ignore` answers through the sheet's events.
   */
  @Test
  fun theBannerOpensTheTriageSheet() {
    val triageEvents = mutableListOf<TriageSheet.Event>()
    show(
      state(
        cards = listOf(card("a1", "First Title")),
        inboxCount = 1,
        triage = triage(listOf("a1" to "Alpha"), onEvent = triageEvents::add),
      ),
    )

    compose.onNodeWithTag("home.triageBanner").assertIsDisplayed()
    compose.onNodeWithText("1 remote entry needs review").assertIsDisplayed()

    compose.onNodeWithText("Review").performClick()

    compose.onNodeWithText("Triage").assertIsDisplayed()
    compose.onNodeWithText("Stray Entry").assertIsDisplayed()
    compose.onNodeWithText("Link to…").assertIsDisplayed()
    compose.onNodeWithText("Add to Collection").assertIsDisplayed()
    compose.onNodeWithText("Ignore").assertIsDisplayed()

    compose.onNodeWithText("Ignore").performClick()

    assertEquals(
      listOf(TriageSheet.Event.Ignore(TrackerId.ANILIST, "2002")),
      triageEvents,
    )
  }

  /** AC-69: `Link to…` with one candidate binds that one, chosen by the sheet's own tap. */
  @Test
  fun linkingWithOneTargetBindsItDirectly() {
    val triageEvents = mutableListOf<TriageSheet.Event>()
    show(
      state(
        cards = listOf(card("a1", "First Title")),
        inboxCount = 1,
        triage = triage(listOf("a1" to "Alpha"), onEvent = triageEvents::add),
      ),
    )

    compose.onNodeWithText("Review").performClick()
    compose.onNodeWithText("Link to…").performClick()

    assertEquals(
      listOf(TriageSheet.Event.Link(TrackerId.ANILIST, "2002", "a1")),
      triageEvents,
    )
  }

  /** US-1 and AC-51: the empty desk offers both ways onward and carries no import control. */
  @Test
  fun theEmptyDeskOffersSearchAndCollectionAndNoImport() {
    show(state(cards = emptyList(), emptyLibrary = true))

    compose.onNodeWithText("Search to Add").assertIsDisplayed()
    compose.onNodeWithText("Browse Collection").assertIsDisplayed()
    assertTrue(compose.onAllNodesWithText("Import").fetchSemanticsNodes().isEmpty())
  }

  /**
   * The pullstall report of 2026-12-20: before the library's first emission the desk draws nothing
   * — never "Nothing in progress" over a load in flight, the way Collection's ghost gate holds its
   * own empty state back.
   */
  @Test
  fun theEmptyDeskIsNotDrawnBeforeItsFirstLoad() {
    show(state(cards = emptyList(), emptyLibrary = true, loaded = false))

    compose.onNodeWithText("Nothing in progress").assertDoesNotExist()
    compose.onNodeWithText("Titles you are reading or watching sit here").assertDoesNotExist()
    compose.onNodeWithText("Search to Add").assertDoesNotExist()
  }

  /** AC-85: a card airing today shows "Episode · Airs today" in its unit line as readable text. */
  @Test
  fun anAiringTodayCardShowsTheMarkInItsUnitLine() {
    show(
      state(
        cards =
          listOf(
            card("a1", "Airing Show", progress = 4, total = 12, airingToday = true),
            card("a2", "Other Show", progress = 2, total = 12, airingToday = false),
          ),
      ),
    )

    compose.onNodeWithText("Episode · Airs today").assertIsDisplayed()
    compose.onNodeWithText("Episode").assertIsDisplayed()
  }

  /**
   * AC-85: at 200% font scale, the airing-today unit line stays single-line and never pushes the
   * title or the progress number out of place compared to an unmarked card.
   */
  @Test
  fun theAiringTodayMarkDoesNotPushTitleOrProgressAt200PercentFontScale() {
    compose.setContent {
      val current = LocalDensity.current
      CompositionLocalProvider(
        LocalDensity provides Density(density = current.density, fontScale = 2f),
      ) {
        HomeUi()
          .Content(
            state(
              cards =
                listOf(
                  card("a1", "Airing Title", progress = 8, total = 12, airingToday = true),
                  card("a2", "Plain Title", progress = 8, total = 12, airingToday = false),
                ),
            ),
            Modifier,
          )
      }
    }

    val airingTitle =
      compose
        .onNodeWithText("Airing Title", useUnmergedTree = true)
        .assertIsDisplayed()
        .getUnclippedBoundsInRoot()
    val airingUnit =
      compose
        .onNodeWithText("Episode · Airs today", useUnmergedTree = true)
        .assertIsDisplayed()
        .getUnclippedBoundsInRoot()
    val plainUnit =
      compose
        .onNodeWithText("Episode", useUnmergedTree = true)
        .assertIsDisplayed()
        .getUnclippedBoundsInRoot()
    val airingProgress =
      compose
        .onAllNodesWithText("8 / 12", useUnmergedTree = true)[0]
        .assertIsDisplayed()
        .getUnclippedBoundsInRoot()

    // Single-line unit text: identical height to the unmarked card's unit line.
    assertEquals(plainUnit.bottom - plainUnit.top, airingUnit.bottom - airingUnit.top)
    assertTrue("title=$airingTitle unit=$airingUnit", airingTitle.bottom <= airingUnit.top)
    assertTrue("unit=$airingUnit progress=$airingProgress", airingUnit.bottom <= airingProgress.top)
  }

  /**
   * AC-94: a card with no cover drops the cover box and its gap, starts its text at the row's own
   * padding and is only as tall as that text; a covered card keeps its box.
   */
  @Test
  fun aCardWithNoCoverLeavesOutTheCoverBoxAndItsSpace() {
    val shown =
      state(
        cards =
          listOf(
            card(
              "a1",
              "Covered",
              progress = 12,
              total = 24,
              coverUrl = "file:///hako-fixture/cover.jpg",
            ),
            card("a2", "Uncovered", progress = 11, total = 24, coverUrl = null),
          ),
      )
    var density = Density(1f)
    compose.setContent {
      density = LocalDensity.current
      HomeUi().Content(shown, Modifier)
    }

    compose.onAllNodesWithTag(CoverImageTag, useUnmergedTree = true).assertCountEquals(1)
    compose.onNodeWithText("Uncovered").assertIsDisplayed()
    compose.onNodeWithText("11 / 24").assertIsDisplayed()

    val coveredTitle =
      compose.onNodeWithText("Covered", useUnmergedTree = true).getUnclippedBoundsInRoot()
    val uncoveredTitle =
      compose.onNodeWithText("Uncovered", useUnmergedTree = true).getUnclippedBoundsInRoot()
    assertEquals(80.dp + 12.dp, coveredTitle.left - uncoveredTitle.left)
    val uncoveredRow = compose.onNodeWithText("Uncovered").fetchSemanticsNode().boundsInRoot
    val title =
      compose.onNodeWithText("Uncovered", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    val progress =
      compose.onNodeWithText("11 / 24", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    val rowPadding = with(density) { 12.dp.toPx() }
    assertTrue(
      "text starts at the row padding: ${title.top - uncoveredRow.top} vs $rowPadding",
      kotlin.math.abs(title.top - uncoveredRow.top - rowPadding) < 1f,
    )
    assertTrue(
      "the row is only as tall as its text: ${uncoveredRow.height} vs ${progress.bottom - title.top + rowPadding * 2}",
      kotlin.math.abs(uncoveredRow.height - (progress.bottom - title.top + rowPadding * 2)) < 1f,
    )
  }

  /** AC-94: a no-cover card still holds at 412dp wide and 200% font scale with a 48dp target. */
  @Test
  @org.robolectric.annotation.Config(qualifiers = "w412dp-h1200dp")
  fun noCoverCardsHoldAt412dpAnd200PercentFontScale() {
    compose.setContent {
      val current = LocalDensity.current
      CompositionLocalProvider(
        LocalDensity provides Density(density = current.density, fontScale = 2f),
      ) {
        HomeUi()
          .Content(
            state(
              cards =
                listOf(
                  card(
                    "a1",
                    "A Long Covered Title That Wraps",
                    progress = 12,
                    total = 24,
                    coverUrl = "file:///hako-fixture/cover.jpg",
                  ),
                  card("a2", "A Long Uncovered Title That Wraps", progress = 12, total = 24),
                ),
            ),
            Modifier,
          )
      }
    }

    val rootWidth = compose.onNodeWithTag("home.list").getUnclippedBoundsInRoot().right
    for (label in
      listOf("A Long Covered Title That Wraps", "A Long Uncovered Title That Wraps", "12 / 24")) {
      val bounds =
        compose.onAllNodesWithText(label, useUnmergedTree = true)[0].getUnclippedBoundsInRoot()
      assertTrue("$label starts inside the screen: $bounds", bounds.left >= 0.dp)
      assertTrue("$label ends inside the screen: $bounds", bounds.right <= rootWidth)
    }
    val progress =
      compose
        .onAllNodesWithTag("home.progress", useUnmergedTree = true)[1]
        .getUnclippedBoundsInRoot()
    assertTrue(
      "progress target height ${progress.bottom - progress.top} >= 48dp",
      progress.bottom - progress.top >= 48.dp,
    )
  }

  /** AC-85: returning Home to the foreground after pause emits [HomeScreen.Event.Resumed]. */
  @Test
  fun returningToTheForegroundEmitsResumed() {
    val events = mutableListOf<HomeScreen.Event>()
    lateinit var registry: LifecycleRegistry
    val owner =
      object : LifecycleOwner {
        override val lifecycle: Lifecycle
          get() = registry
      }
    registry = LifecycleRegistry(owner)
    registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
    registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

    compose.setContent {
      CompositionLocalProvider(LocalLifecycleOwner provides owner) {
        HomeUi()
          .Content(
            state(cards = listOf(card("a1", "First Title")), onEvent = events::add),
            Modifier,
          )
      }
    }
    compose.waitForIdle()
    assertEquals(emptyList<HomeScreen.Event>(), events)

    compose.runOnIdle {
      registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
      registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }
    compose.waitForIdle()
    assertEquals(listOf(HomeScreen.Event.Resumed), events)
  }

  private fun show(state: HomeScreen.State) {
    compose.setContent { HomeUi().Content(state, Modifier) }
  }

  private fun card(
    id: String,
    title: String,
    progress: Int = 0,
    total: Int? = null,
    airingToday: Boolean = false,
    coverUrl: String? = null,
  ): HomeScreen.Card =
    HomeScreen.Card(
      id = id,
      title = title,
      coverUrl = coverUrl,
      kind = Kind.ANIME,
      progress = progress,
      total = total,
      progressLabel = if (total == null) "$progress" else "$progress / $total",
      needsAttention = false,
      airingToday = airingToday,
    )

  /** One open entry, the way the triage presenter reads it off the repository. */
  private fun triage(
    targets: List<Pair<String, String>>,
    onEvent: (TriageSheet.Event) -> Unit,
  ): TriageSheet.State =
    TriageSheet.State(
      entries =
        listOf(
          TriageSheet.Entry(
            tracker = TrackerId.ANILIST,
            remoteId = "2002",
            title = "Stray Entry",
            coverUrl = null,
            titles = Titles(),
            kind = Kind.ANIME,
            status = Status.PLANNING,
            progress = 0,
            targets =
              targets.mapIndexed { index, (itemId, title) ->
                TriageSheet.Target(itemId, title, suggested = index == 0)
              },
          ),
        ),
      eventSink = onEvent,
    )

  /** AC-87: the duplicates banner shows only above zero, and its `Review` opens the list. */
  @Test
  fun theDuplicatesBannerOpensTheList() {
    val events = mutableListOf<HomeScreen.Event>()
    show(state(cards = listOf(card("a1", "First Title")), duplicates = 2, onEvent = events::add))

    compose.onNodeWithTag("home.duplicatesBanner").assertIsDisplayed()
    compose.onNodeWithText("2 works are in hako twice").assertIsDisplayed()
    compose.onNodeWithTag("home.triageBanner").assertDoesNotExist()
    compose.onNodeWithText("Review").performClick()

    assertEquals(listOf<HomeScreen.Event>(HomeScreen.Event.OpenDuplicates), events)
  }

  /** AC-88: the finished banner shows only above zero, and its `Review` opens the list. */
  @Test
  fun theFinishedBannerOpensTheList() {
    val events = mutableListOf<HomeScreen.Event>()
    val shown =
      mutableStateOf(
        state(cards = listOf(card("a1", "First Title")), finished = 1, onEvent = events::add),
      )
    compose.setContent { HomeUi().Content(shown.value, Modifier) }

    compose.onNodeWithText("1 work looks finished").assertIsDisplayed()
    compose.onNodeWithText("Review").performClick()
    assertEquals(listOf<HomeScreen.Event>(HomeScreen.Event.OpenFinished), events)

    shown.value = shown.value.copy(finishedCount = 3)
    compose.onNodeWithText("3 works look finished").assertIsDisplayed()

    shown.value = shown.value.copy(finishedCount = 0)
    compose.onNodeWithTag("home.finishedBanner").assertDoesNotExist()
  }

  /** AC-88: with current works and none started, the empty desk says where they are. */
  @Test
  fun theEmptyDeskSaysWhereUnstartedWorksAre() {
    show(state(cards = emptyList()).copy(unstartedCount = 2))

    compose.onNodeWithText("Nothing started yet").assertIsDisplayed()
    compose
      .onNodeWithText("2 current titles are in your collection.", substring = true)
      .assertIsDisplayed()
    compose.onNodeWithText("Nothing in progress").assertDoesNotExist()
    compose.onNodeWithText("Browse Collection").assertIsDisplayed()
  }

  /** AC-62: a card that moves up to first is on screen when the desk was at its top. */
  @Test
  fun aCardThatMovesToTheTopIsSeenByADeskAtItsTop() {
    val cards = (1..20).map { card("a$it", "Title $it") }
    val shown = mutableStateOf(state(cards = cards))
    compose.setContent { HomeUi().Content(shown.value, Modifier) }
    val top = compose.onNodeWithText("Title 1").getUnclippedBoundsInRoot().top

    shown.value = state(cards = listOf(cards.last()) + cards.dropLast(1))

    assertEquals(top, compose.onNodeWithText("Title 20").getUnclippedBoundsInRoot().top)
  }

  private fun state(
    cards: List<HomeScreen.Card>,
    inboxCount: Int = 0,
    finished: Int = 0,
    duplicates: Int = 0,
    triage: TriageSheet.State? = null,
    emptyLibrary: Boolean = false,
    loaded: Boolean = true,
    onEvent: (HomeScreen.Event) -> Unit = {},
  ): HomeScreen.State =
    HomeScreen.State(
      cards = cards,
      inboxCount = inboxCount,
      triage = triage,
      refreshing = false,
      loaded = loaded,
      duplicateCount = duplicates,
      finishedCount = finished,
      eventSink = onEvent,
    )
}
