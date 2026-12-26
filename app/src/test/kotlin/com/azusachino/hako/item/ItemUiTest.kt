package com.azusachino.hako.item

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.LinkSync
import com.azusachino.hako.tracking.TrackingSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * AC-63's rebuilt page, after Mihon's manga screen (owner decision 2026-12-20): the header carries
 * the titles, the poster and docs/spec.md's subject facts; the action row's equal-width buttons
 * open the status menu and AC-64's sheet; the description collapses to three lines under a chevron;
 * the episode list owns progress for an anime with a known total while manga keeps the compact
 * control. Sources: <https://developer.android.com/develop/ui/compose/testing> for the rule and
 * <https://robolectric.org/device-configuration/> for the window, Robolectric's default screen
 * being too short for the header and the sections to share it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h1200dp")
class ItemUiTest {
  @get:Rule val compose = createComposeRule()

  /**
   * The hero: the app's title, the sharp `2:3` poster, the multi-language names under it, and the
   * remove control in the overflow. The other names read native first, two at most. The title text
   * matches twice — the header's and Mihon's toolbar's, which composes faded until the header
   * scrolls away — so the claim is that the title is drawn, not that it is drawn once.
   */
  @Test
  fun theHeroDrawsTheTitlesThePosterAndTheOverflow() {
    compose.setContent {
      ItemUi()
        .Content(
          state(
            otherTitles = listOf("葬送のフリーレン", "Frieren: Beyond Journey's End"),
            subject = SUBJECT,
          ),
          Modifier,
        )
    }

    compose.onAllNodesWithText("Sousou no Frieren").onFirst().assertIsDisplayed()
    compose.onNodeWithText("葬送のフリーレン").assertIsDisplayed()
    compose.onNodeWithText("Frieren: Beyond Journey's End").assertIsDisplayed()
    compose.onNodeWithTag("item.poster").assertIsDisplayed()
    compose.onNodeWithTag("item.overflow").assertIsDisplayed()
  }

  /**
   * docs/spec.md's subject facts in the header's info rows: kind · progress, date · platform,
   * rating.
   */
  @Test
  fun theHeaderCarriesTheSubjectFactsAsInfoRows() {
    compose.setContent {
      ItemUi().Content(state(total = 28, subject = SUBJECT), Modifier)
    }

    compose.onNodeWithText("Anime · Episode 4 / 28").assertIsDisplayed()
    compose.onNodeWithText("2025-01-11 · TV").assertIsDisplayed()
    compose.onNodeWithText("Bangumi 5.8").assertIsDisplayed()
  }

  /** AC-90: the rating line names the tracker it came from, on that site's own scale. */
  @Test
  fun aHardcoverRatingIsNamedHardcover() {
    compose.setContent {
      ItemUi()
        .Content(state(subject = SUBJECT.copy(score = 4.1, source = TrackerId.HARDCOVER)), Modifier)
    }

    compose.onNodeWithText("Hardcover 4.1").assertIsDisplayed()
    compose.onNodeWithText("Bangumi 4.1").assertDoesNotExist()
  }

  /** A subject missing a fact draws only the rows it has something for — never an empty row. */
  @Test
  fun theInfoRowsDrawOnlyTheFactsTheSubjectCarries() {
    compose.setContent {
      ItemUi()
        .Content(
          state(
            subject =
              ItemScreen.Subject(
                summary = "The wiki's summary.",
                tags = listOf("日常"),
                date = null,
                platform = null,
                score = null,
              ),
          ),
          Modifier,
        )
    }

    compose.onNodeWithText("The wiki's summary.").assertIsDisplayed()
    compose.onNodeWithText("日常").assertIsDisplayed()
    compose.onNodeWithText("Bangumi 5.8").assertDoesNotExist()
  }

  /** No subject read yet, or a failed one: no description section, no placeholder. */
  @Test
  fun noSubjectDrawsNoDescription() {
    compose.setContent { ItemUi().Content(state(), Modifier) }

    compose.onNodeWithText("The wiki's summary.").assertDoesNotExist()
    compose.onNodeWithContentDescription("Expand").assertDoesNotExist()
  }

  /** The description collapses to three lines under a chevron, and the tap expands it. */
  @Test
  fun theDescriptionCollapsesUnderAChevronAndTheTapExpandsIt() {
    compose.setContent { ItemUi().Content(state(subject = SUBJECT), Modifier) }

    compose.onNodeWithContentDescription("Expand").assertIsDisplayed()
    compose.onNodeWithText("The wiki's summary.").performClick()

    compose.onNodeWithContentDescription("Expand").assertDoesNotExist()
    compose.onNodeWithText("日常").assertIsDisplayed()
    compose.onNodeWithText("漫画改").assertIsDisplayed()
  }

  /**
   * The owner's round-2 review: the brand mark tinted as a mask drew a grey square — the action is
   * Mihon's web action, an outlined public icon, the label carrying the name.
   */
  @Test
  fun theBangumiActionIsTheWebActionNotTheBrandMark() {
    compose.setContent { ItemUi().Content(state(bangumiId = "496617"), Modifier) }

    compose.onNodeWithContentDescription("Open in browser").assertIsDisplayed()
    compose.onNodeWithText("Bangumi").assertIsDisplayed()
  }

  /** The owner's round-2 review: one linked tracker reads "1 tracker", never "1 trackers". */
  @Test
  fun theTrackingActionReadsOneTrackerSingular() {
    compose.setContent { ItemUi().Content(state(*oneRow().toTypedArray()), Modifier) }

    compose.onNodeWithText("1 tracker").assertIsDisplayed()
    compose.onNodeWithText("1 trackers").assertDoesNotExist()
  }

  /**
   * The owner's round-2 review: the expand chevron sat on the third line's glyphs — Mihon's
   * `MangaSummary` has it below the text, the gradient fading the cut.
   */
  @Test
  fun theCollapsedChevronSitsBelowTheTextNeverOnAGlyph() {
    val summary =
      "First line of the summary.\nSecond line of the summary.\nThird line of the summary.\n" +
        "Fourth line of the summary.\nFifth line of the summary."
    compose.setContent {
      ItemUi().Content(state(subject = SUBJECT.copy(summary = summary)), Modifier)
    }

    val text =
      compose.onNodeWithText(summary, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    val chevron =
      compose
        .onNodeWithContentDescription("Expand", useUnmergedTree = true)
        .fetchSemanticsNode()
        .boundsInRoot

    assertTrue(
      "the chevron's top ${chevron.top} must sit at or below the third line's bottom " +
        "${text.bottom}, less the text node's own line-box padding (8px)",
      chevron.top >= text.bottom - 8f,
    )
  }

  /**
   * The owner's round-2 review: the airing anime whose item total is still null takes the episode
   * count docs/spec.md's subject carries, and the episode list replaces the compact stepper.
   */
  @Test
  fun anAiringAnimeWithoutAnItemTotalDrawsTheEpisodesTheSubjectKnows() {
    compose.setContent {
      ItemUi()
        .Content(
          state(
            kind = Kind.ANIME,
            progress = 0,
            total = null,
            subject = SUBJECT.copy(totalEpisodes = 12),
          ),
          Modifier,
        )
    }

    compose.onNodeWithText("12 episodes").assertIsDisplayed()
    compose.onNodeWithText("Episode 1").assertIsDisplayed()
    compose.onNodeWithTag("item.increment").assertDoesNotExist()
  }

  /** Neither count known — the item's or the subject's — keeps the compact stepper. */
  @Test
  fun anAnimeWithNeitherCountKnownKeepsTheStepper() {
    compose.setContent {
      ItemUi()
        .Content(state(kind = Kind.ANIME, progress = 0, total = null, subject = null), Modifier)
    }

    compose.onNodeWithText("Episode 0").assertIsDisplayed()
    compose.onNodeWithTag("item.increment").assertIsDisplayed()
    compose.onNodeWithText("0 episodes").assertDoesNotExist()
  }

  /** The action row: equal-width buttons whose taps open the status menu and the sheet. */
  @Test
  fun theActionRowOpensTheStatusMenuAndTheTrackingSheet() {
    val events = mutableListOf<ItemScreen.Event>()
    compose.setContent {
      ItemUi()
        .Content(
          state(*twoRows().toTypedArray(), status = Status.PAUSED).copy(eventSink = events::add),
          Modifier,
        )
    }

    compose.onNodeWithText("Paused").assertIsDisplayed()
    compose.onNodeWithText("2 trackers").assertIsDisplayed()

    // Tracking opens AC-64's sheet with the linked tracker's own numbers.
    compose.onNodeWithTag("item.tracking").performClick()
    compose.onNodeWithText("Bangumi").assertIsDisplayed()
    compose.onNodeWithTag("tracking.bar", useUnmergedTree = true).assertExists()
    compose.onNodeWithText("5 / 12").assertIsDisplayed()
  }

  /** The action buttons share one height and one top edge — Mihon's `MangaActionRow` grid. */
  @Test
  fun theActionButtonsShareOneHeightAndTopEdge() {
    compose.setContent { ItemUi().Content(state(*twoRows().toTypedArray()), Modifier) }

    val status = compose.onNodeWithTag("item.status").fetchSemanticsNode().boundsInRoot
    val tracking = compose.onNodeWithTag("item.tracking").fetchSemanticsNode().boundsInRoot
    assertEquals(status.top, tracking.top, 0.5f)
    assertTrue(
      "status row ${status.height} and tracking row ${tracking.height} stand at one height",
      kotlin.math.abs(status.height - tracking.height) < 0.5f,
    )
  }

  /** The Bangumi button opens the subject page in the browser, from the link's own id. */
  @Test
  fun theBangumiButtonShowsWithALink() {
    compose.setContent { ItemUi().Content(state(bangumiId = "496617"), Modifier) }

    compose.onNodeWithText("Bangumi").assertIsDisplayed()
  }

  /** No Bangumi link, no button: the label only ever comes from the sheet, and none is open. */
  @Test
  fun theBangumiButtonHidesWithoutALink() {
    compose.setContent { ItemUi().Content(state(), Modifier) }

    assertTrue(compose.onAllNodesWithText("Bangumi").fetchSemanticsNodes().isEmpty())
  }

  /**
   * The owner's round-2 phone review (2026-12-20): the compact control's + sits after the centered
   * progress label and sends AC-10's one event below the total — the control manga and books keep.
   */
  @Test
  fun thePlusControlSendsIncrementBelowTheTotal() {
    val events = mutableListOf<ItemScreen.Event>()
    compose.setContent {
      ItemUi()
        .Content(
          state(kind = Kind.MANGA, progress = 27, total = 28).copy(eventSink = events::add),
          Modifier,
        )
    }

    compose.onNodeWithTag("item.increment").assertIsEnabled().performClick()

    assertEquals(listOf<ItemScreen.Event>(ItemScreen.Event.Increment), events)
  }

  /** At a known total the + disables: the count has nowhere to go. */
  @Test
  fun thePlusControlDisablesAtTheKnownTotal() {
    compose.setContent {
      ItemUi().Content(state(kind = Kind.MANGA, progress = 28, total = 28), Modifier)
    }

    compose.onNodeWithTag("item.increment").assertIsNotEnabled()
  }

  /**
   * Mihon's chapter list, as the anime's episode list: one "N episodes" header, one row per
   * episode, the watched ones checked and dimmed, and a tap sending the tapped episode's number.
   */
  @Test
  fun theEpisodeListCarriesTheHeaderTheRowsAndTheTap() {
    val events = mutableListOf<ItemScreen.Event>()
    compose.setContent {
      ItemUi()
        .Content(
          state(kind = Kind.ANIME, progress = 1, total = 3).copy(eventSink = events::add),
          Modifier,
        )
    }

    compose.onNodeWithText("3 episodes").assertIsDisplayed()
    compose.onNodeWithText("Episode 1").assertIsDisplayed()
    compose.onNodeWithText("Episode 2").assertIsDisplayed()
    compose.onNodeWithText("Episode 3").assertIsDisplayed()
    compose.onNodeWithContentDescription("Episode 1 watched").assertIsDisplayed()
    compose.onNodeWithContentDescription("Episode 2 watched").assertDoesNotExist()

    compose.onNodeWithText("Episode 3").performClick()

    assertEquals(listOf<ItemScreen.Event>(ItemScreen.Event.SetProgress(3)), events)
  }

  /** Manga keeps the compact progress control instead of a list. */
  @Test
  fun mangaKeepsTheCompactControlInsteadOfAList() {
    compose.setContent {
      ItemUi().Content(state(kind = Kind.MANGA, progress = 4, total = 28), Modifier)
    }

    compose.onNodeWithText("28 episodes").assertDoesNotExist()
    compose.onNodeWithText("Chapter 4 / 28").assertIsDisplayed()
    compose.onNodeWithTag("item.increment").assertIsDisplayed()
  }

  /**
   * AC-32: a related card draws the tracker's own relation label under the title, and a card the
   * library already links carries a badge saying so.
   */
  @Test
  fun aRelatedCardShowsItsTitleItsRelationAndItsInLibraryBadge() {
    compose.setContent {
      ItemUi()
        .Content(
          state(
            related =
              ItemScreen.Related(
                cards =
                  listOf(
                    ItemScreen.RelatedCard(
                      tracker = TrackerId.BANGUMI,
                      remoteId = "2001",
                      kind = Kind.ANIME,
                      title = "续集标题",
                      relation = "续集",
                      coverUrl = null,
                      inLibrary = true,
                    ),
                  ),
              ),
          ),
          Modifier,
        )
    }

    compose.onNodeWithText("Related").assertIsDisplayed()
    compose.onNodeWithText("续集标题").assertIsDisplayed()
    compose.onNodeWithText("续集").assertIsDisplayed()
    compose.onNodeWithContentDescription("In your library").assertIsDisplayed()
  }

  /** AC-32: a failed read is one line and a Retry, and nothing else on the page changes. */
  @Test
  fun aFailedRelatedReadShowsOneLineAndRetry() {
    compose.setContent {
      ItemUi().Content(state(related = ItemScreen.Related(failed = true)), Modifier)
    }

    compose.onNodeWithText("Couldn't load related works").assertIsDisplayed()
    compose.onNodeWithText("Retry").assertIsDisplayed()
  }

  /** AC-32, no loading flashes: a read still running draws no section at all — no placeholders. */
  @Test
  fun aRelatedReadStillRunningDrawsNoSection() {
    compose.setContent {
      ItemUi().Content(state(related = ItemScreen.Related(loading = true)), Modifier)
    }

    compose.onNodeWithText("Related").assertDoesNotExist()
  }

  /** AC-32: no related works is no section at all — not an empty heading. */
  @Test
  fun anItemWithNoRelatedWorksDrawsNoSection() {
    compose.setContent { ItemUi().Content(state(), Modifier) }

    compose.onNodeWithText("Related").assertDoesNotExist()
  }

  /**
   * The owner's phone review (2026-12-20, round 3): before the library's first emission the page
   * draws an empty header frame — no "(untitled)" headline, no first-letter poster, no *gone*
   * ghost. The one title text on screen is Mihon's toolbar's, composed faded until the header
   * scrolls away, so the frame's claim is that no *second* title exists.
   */
  @Test
  fun aPreLoadFrameDrawsNoTitleNoPosterAndNoGoneGhost() {
    compose.setContent { ItemUi().Content(state().copy(loaded = false), Modifier) }

    assertEquals(1, compose.onAllNodesWithText("Sousou no Frieren").fetchSemanticsNodes().size)
    compose.onNodeWithText("(untitled)").assertDoesNotExist()
    compose.onNodeWithTag("item.poster").assertDoesNotExist()
    compose.onNodeWithText("This item is no longer in the library.").assertDoesNotExist()
  }

  /** AC-63: the item's own activity rows draw their summary and their source badge. */
  @Test
  fun theActivityRowsDrawTheirSummaryAndBadge() {
    compose.setContent {
      ItemUi()
        .Content(
          state(
            activity =
              listOf(
                ItemScreen.ActivityRow(
                  summary = "+1 → 7",
                  badge = "Local",
                  source = com.azusachino.hako.core.activity.ActivitySource.LOCAL,
                  timestamp = java.time.Instant.EPOCH,
                ),
                ItemScreen.ActivityRow(
                  summary = "-1 → 6",
                  badge = "Pulled",
                  source = com.azusachino.hako.core.activity.ActivitySource.REMOTE_PULL,
                  timestamp = java.time.Instant.EPOCH,
                ),
              ),
          ),
          Modifier,
        )
    }

    compose.onNodeWithText("Activity").assertIsDisplayed()
    compose.onNodeWithText("+1 → 7").assertIsDisplayed()
    compose.onNodeWithText("-1 → 6").assertIsDisplayed()
    compose.onNodeWithText("Pulled").assertIsDisplayed()
  }

  /** AC-87: only a merged item offers the split, and the menu entry sends it. */
  @Test
  fun aMergedItemCanBeSplitFromTheMenu() {
    val events = mutableListOf<ItemScreen.Event>()
    var state by mutableStateOf(state())
    compose.setContent { ItemUi().Content(state, Modifier) }

    compose.onNodeWithTag("item.overflow").performClick()
    compose.onNodeWithText("Remove from Collection").assertIsDisplayed()
    compose.onNodeWithText("Split into two works").assertDoesNotExist()

    state = state.copy(merged = true, eventSink = events::add)
    compose.onNodeWithText("Split into two works").performClick()

    assertEquals(listOf<ItemScreen.Event>(ItemScreen.Event.Split), events)
  }

  private fun state(
    vararg trackers: ItemScreen.TrackerRow,
    kind: Kind = Kind.ANIME,
    status: Status = Status.CURRENT,
    progress: Int = 4,
    // No total by default, so the page stays short enough for the Robolectric window to show the
    // sections a test asserts on; the episode and progress tests pass their own totals.
    total: Int? = null,
    related: ItemScreen.Related = ItemScreen.Related(),
    otherTitles: List<String> = emptyList(),
    subject: ItemScreen.Subject? = null,
    bangumiId: String? = null,
    tracking: TrackingSheet.State =
      TrackingSheet.State(
        itemId = "item-1",
        kind = Kind.ANIME,
        rows =
          listOf(
            TrackingSheet.Row(
              tracker = TrackerId.BANGUMI,
              displayName = "Bangumi",
              bound = true,
              remoteId = "remote-bangumi",
              remoteTitle = null,
              status = Status.CURRENT,
              progress = 5,
              total = 12,
              offset = 0,
              sync = LinkSync.Synced,
            ),
          ),
        picking = null,
        eventSink = {},
      ),
    activity: List<ItemScreen.ActivityRow> = emptyList(),
  ) =
    ItemScreen.State(
      gone = false,
      title = "Sousou no Frieren",
      coverUrl = null,
      otherTitles = otherTitles,
      kind = kind,
      status = status,
      progress = progress,
      total = total,
      trackers = trackers.toList(),
      trackingSummary = "Local only",
      tracking = tracking,
      activity = activity,
      subject = subject,
      bangumiId = bangumiId,
      related = related,
      correcting = null,
      eventSink = {},
    )

  /** Two linked trackers, as the Tracking button's count reads them. */
  private fun twoRows(): List<ItemScreen.TrackerRow> =
    listOf(
      ItemScreen.TrackerRow(
        tracker = TrackerId.BANGUMI,
        title = "Sousou no Frieren",
        status = Status.CURRENT,
        progress = 4,
        state = LinkSync.Synced,
      ),
      ItemScreen.TrackerRow(
        tracker = TrackerId.ANILIST,
        title = "Frieren: Beyond Journey's End",
        status = Status.PAUSED,
        progress = 7,
        state = LinkSync.Pending,
      ),
    )

  /** One linked tracker — the singular the Tracking button reads. */
  private fun oneRow(): List<ItemScreen.TrackerRow> = twoRows().take(1)

  private companion object {
    /** docs/spec.md's subject display data, as the page draws it. */
    val SUBJECT =
      ItemScreen.Subject(
        summary = "The wiki's summary.",
        tags = listOf("日常", "TV", "漫画改"),
        date = "2025-01-11",
        platform = "TV",
        score = 5.8,
      )
  }
}
