package com.azusachino.hako.add

import android.content.Context
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.CandidateFacts
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerPlugin
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-60 and AC-61 from the sheet's side: the counterpart suggestions come from every *other*
 * enabled, signed-in plugin that supports the kind — zero, one or N of them — each searched
 * concurrently and pre-selected by `bestMatch` (match, no-match and ambiguous all settle on nothing
 * when no single candidate is *the* one). `Confirm`, `Change` and `Skip` shape the links; `Add to
 * Collection` and `Mark Finished` write the item once, with the arguments the sheet chose (status,
 * total, links), and an already-tracked work updates in place (AC-61's owed writes, drain and one
 * LOCAL row are `HakoRepository.addItem`'s own, tested in the data slice).
 */
@RunWith(RobolectricTestRunner::class)
class AddTrackPresenterTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var tokens: TokenStore
  private lateinit var bangumi: FakeTracker
  private lateinit var aniList: FakeTracker
  private lateinit var hardcover: FakeTracker
  private lateinit var repository: HakoRepository
  private lateinit var registry: TrackerPluginRegistry

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    tokens = TokenStore(File(context.filesDir, "tokens-${UUID.randomUUID()}"))
    tokens.save(TrackerId.BANGUMI, "bangumi-token")
    tokens.save(TrackerId.ANILIST, "anilist-token")
    tokens.save(TrackerId.HARDCOVER, "hardcover-token")
    bangumi = FakeTracker(TrackerId.BANGUMI)
    aniList = FakeTracker(TrackerId.ANILIST)
    hardcover = FakeTracker(TrackerId.HARDCOVER)
    repository = newRepository(database, FakeScheduler(), trackers(), tokens)
    registry = TrackerPluginRegistry(FakeStore())
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun trackers() =
    mapOf(
      TrackerId.BANGUMI to bangumi,
      TrackerId.ANILIST to aniList,
      TrackerId.HARDCOVER to hardcover,
    )

  private fun setup() = ItemSetup(trackers(), tokens, repository)

  private fun presenter(
    screen: AddScreen,
    registry: TrackerPluginRegistry = this.registry,
    navigator: FakeNavigator = FakeNavigator(screen),
  ) = AddTrackPresenter(navigator, screen, AddSheetPresenter(setup(), registry, tokens))

  /** AC-60, 0 plugins: no signed-in counterpart, the sheet still adds the pick alone. */
  @Test
  fun zeroSignedInCounterpartPluginsLeavesNoRowsAndStillAddsThePick() = runTest {
    tokens.delete(TrackerId.ANILIST)
    tokens.delete(TrackerId.HARDCOVER)
    val screen = AddScreen(prefill = PREFILL)
    val navigator = FakeNavigator(screen)
    presenter(screen, navigator = navigator).test {
      val state = awaitState { !it.loading }

      assertTrue(state.counterparts.isEmpty())
      assertEquals("中文标题一", state.picked?.title)
      assertTrue(aniList.searches.isEmpty())

      state.eventSink(AddScreen.Event.AddToCollection)

      navigator.awaitPop()
      val item = repository.state().items.single()
      assertEquals(listOf(TrackerId.BANGUMI), item.links.map { it.tracker })
      assertEquals(Status.CURRENT, item.status)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** The owner's title preference: the sheet's pick names the native title first (AC-60). */
  @Test
  fun theSheetsPickNamesTheNativeTitleFirstWithTheSearchTitleFallingBack() = runTest {
    val withNames =
      PREFILL.copy(names = AddScreen.Prefill.Names(original = "葬送のフリーレン", localized = TITLE))
    presenter(AddScreen(prefill = withNames)).test {
      val state = awaitState { !it.loading }
      assertEquals("葬送のフリーレン", state.picked?.title)
      cancelAndIgnoreRemainingEvents()
    }
    // A pick that carries no names keeps the search's own title.
    presenter(AddScreen(prefill = PREFILL)).test {
      val state = awaitState { !it.loading }
      assertEquals("中文标题一", state.picked?.title)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-60, 1 plugin: the other side is searched by the pick's original name and `bestMatch`'s
   * answer is pre-selected first, with nothing linked before the confirm.
   */
  @Test
  fun oneCounterpartPluginIsSearchedByTheOriginalNameAndItsBestMatchPreSelected() = runTest {
    aniList.searchResults =
      mapOf(
        ORIGINAL to
          listOf(
            Candidate("22", "Some Other Show"),
            Candidate(
              "21",
              "Frieren",
              coverUrl = "https://anilist.test/21.jpg",
              titles = Titles(romaji = "ＳＯＵＳＯＵ　ＮＯ　ＦＲＩＥＲＥＮ"),
            ),
          ),
      )
    val screen = AddScreen(prefill = PREFILL)
    presenter(screen).test {
      val state = awaitState { !it.loading }

      assertEquals(listOf(TrackerId.ANILIST), state.counterparts.map { it.plugin })
      assertEquals(listOf(TrackerId.ANILIST to ORIGINAL), aniList.searches)
      assertTrue(bangumi.searches.isEmpty())
      val row = state.counterparts.single()
      assertEquals(listOf("21", "22"), row.candidates.map { it.remoteId })
      assertEquals("21", row.selected)
      assertTrue(row.candidates.first().selected)
      assertFalse(row.candidates[1].selected)
      // The row names the native title first — the romaji one, this media's native name.
      assertEquals("ＳＯＵＳＯＵ　ＮＯ　ＦＲＩＥＲＥＮ", row.candidates.first().title)
      assertEquals("https://anilist.test/21.jpg", row.candidates.first().coverUrl)
      assertEquals(listOf("ＳＯＵＳＯＵ　ＮＯ　ＦＲＩＥＲＥＮ"), row.candidates.first().titles)
      assertTrue(repository.state().items.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-60, no match: nothing is pre-selected, the candidates are still offered. */
  @Test
  fun aNoMatchAnswerPreSelectsNothing() = runTest {
    aniList.searchResults =
      mapOf(
        ORIGINAL to listOf(Candidate("22", "Some Other Show"), Candidate("23", "Another One")),
      )
    val screen = AddScreen(prefill = PREFILL)
    presenter(screen).test {
      val state = awaitState { !it.loading }

      val row = state.counterparts.single()
      assertEquals(listOf("22", "23"), row.candidates.map { it.remoteId })
      assertNull(row.selected)
      assertTrue(row.candidates.none { it.selected })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-60, ambiguous: two candidates share the pick's name, so neither is *the* one. */
  @Test
  fun twoEqualCandidatesPreSelectNothing() = runTest {
    aniList.searchResults =
      mapOf(
        ORIGINAL to
          listOf(
            Candidate("21", ORIGINAL),
            Candidate("22", "ＯＲＩＧＩＮＡＬ", titles = Titles(romaji = ORIGINAL)),
          ),
      )
    val screen = AddScreen(prefill = PREFILL)
    presenter(screen).test {
      val state = awaitState { !it.loading }

      val row = state.counterparts.single()
      assertEquals(listOf("21", "22"), row.candidates.map { it.remoteId })
      assertNull(row.selected)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-60, N plugins: every enabled, signed-in plugin that supports the kind is asked — here two,
   * through a registry where AniList also carries books — each by the pick's ISBN, each with its
   * own best match pre-selected, and one plugin's failure costs only its row.
   */
  @Test
  fun twoCounterpartPluginsAreBothSearchedAndBestMatched() = runTest {
    val anilistBooks =
      TrackerPlugin(
        id = TrackerId.ANILIST,
        displayName = "AniList",
        kinds = setOf(Kind.ANIME, Kind.MANGA, Kind.BOOK),
      )
    val both = TrackerPluginRegistry(FakeStore(), all = listOf(anilistBooks, hardcoverPlugin()))
    bangumi.factsResults = mapOf(REMOTE_ID to CandidateFacts(total = 320, isbn = ISBN))
    aniList.searchResults = mapOf(ISBN to listOf(Candidate("21", "AniList Book", isbn = ISBN)))
    hardcover.searchResults =
      mapOf(ISBN to listOf(Candidate("101", "Hardcover Book", isbn = "978-4-04-100000-0")))
    val screen =
      AddScreen(prefill = PREFILL.copy(kind = Kind.BOOK, title = "原作本", original = ORIGINAL))
    presenter(screen, both).test {
      val state = awaitState { !it.loading }

      assertEquals(
        listOf(TrackerId.ANILIST, TrackerId.HARDCOVER),
        state.counterparts.map { it.plugin },
      )
      assertEquals(320, state.total)
      assertEquals(listOf(TrackerId.ANILIST to ISBN), aniList.searches)
      assertEquals(listOf(TrackerId.HARDCOVER to ISBN), hardcover.searches)
      assertEquals("21", state.counterparts[0].selected)
      assertEquals("101", state.counterparts[1].selected)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-60: confirming the pre-selected counterpart is the one tap that links it. */
  @Test
  fun confirmingThePreSelectedCounterpartLinksBothTrackers() = runTest {
    aniList.searchResults =
      mapOf(ORIGINAL to listOf(Candidate("21", ORIGINAL), Candidate("22", "Some Other Show")))
    val screen = AddScreen(prefill = PREFILL)
    val navigator = FakeNavigator(screen)
    presenter(screen, navigator = navigator).test {
      val state = awaitState { !it.loading }

      assertEquals("21", state.counterparts.single().selected)
      state.eventSink(AddScreen.Event.Confirm(TrackerId.ANILIST, "21"))
      state.eventSink(AddScreen.Event.AddToCollection)

      navigator.awaitPop()
      val item = repository.state().items.single()
      assertEquals(
        setOf(TrackerId.BANGUMI, TrackerId.ANILIST),
        item.links.map { it.tracker }.toSet(),
      )
      assertEquals("中文标题一", repository.library().first().title(item.id))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-60: skipping the counterpart links only the pick's tracker. */
  @Test
  fun skippingTheCounterpartLinksOnlyThePick() = runTest {
    aniList.searchResults = mapOf(ORIGINAL to listOf(Candidate("21", "Frieren")))
    val screen = AddScreen(prefill = PREFILL)
    val navigator = FakeNavigator(screen)
    presenter(screen, navigator = navigator).test {
      val state = awaitState { !it.loading }

      state.eventSink(AddScreen.Event.Skip(TrackerId.ANILIST))
      val skipped = awaitState { state -> state.counterparts.isEmpty() }
      skipped.eventSink(AddScreen.Event.AddToCollection)

      navigator.awaitPop()
      val item = repository.state().items.single()
      assertEquals(listOf(TrackerId.BANGUMI), item.links.map { it.tracker })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-60's Change: that plugin alone is searched again; the pick's names still decide. */
  @Test
  fun changeReSearchesThatPluginAloneAndThePickStillWins() = runTest {
    aniList.searchResults =
      mapOf(
        ORIGINAL to listOf(Candidate("22", "Some Other Show")),
        "Different Title" to listOf(Candidate("30", "Different Title"), Candidate("21", ORIGINAL)),
      )
    val screen = AddScreen(prefill = PREFILL)
    presenter(screen).test {
      val state = awaitState { !it.loading }
      assertNull(state.counterparts.single().selected)

      state.eventSink(AddScreen.Event.ChangeQuery(TrackerId.ANILIST, "Different Title"))
      state.eventSink(AddScreen.Event.SearchCounterpart(TrackerId.ANILIST))

      val changed = awaitState { it.counterparts.single().selected == "21" }

      assertEquals(
        listOf(TrackerId.ANILIST to ORIGINAL, TrackerId.ANILIST to "Different Title"),
        aniList.searches,
      )
      assertEquals(listOf("21", "30"), changed.counterparts.single().candidates.map { it.remoteId })
      assertEquals("21", changed.counterparts.single().selected)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-61: `Add to Collection` saves one item in one step, with the arguments the sheet chose —
   * `CURRENT`, the hydrated total, and exactly the confirmed links.
   */
  @Test
  fun addToCollectionSavesOneItemWithTheConfirmedLinksAndTheHydratedTotal() = runTest {
    aniList.searchResults = mapOf(ORIGINAL to listOf(Candidate("21", ORIGINAL)))
    bangumi.factsResults = mapOf(REMOTE_ID to CandidateFacts(total = 28, isbn = null))
    val screen = AddScreen(prefill = PREFILL)
    val navigator = FakeNavigator(screen)
    presenter(screen, navigator = navigator).test {
      val state = awaitState { !it.loading }

      assertEquals(28, state.total)
      state.eventSink(AddScreen.Event.AddToCollection)

      navigator.awaitPop()
      val items = repository.state().items
      assertEquals(1, items.size)
      val item = items.single()
      assertEquals(Status.CURRENT, item.status)
      assertEquals(28, item.total)
      assertEquals(0, item.progress)
      assertEquals(
        setOf(TrackerId.BANGUMI, TrackerId.ANILIST),
        item.links.map { it.tracker }.toSet(),
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-61: `Mark Finished` saves completed in the same one step — at the known total (US-2's
   * `progress = total`), with exactly the confirmed links and the one LOCAL activity row.
   */
  @Test
  fun markFinishedSavesCompleted() = runTest {
    aniList.searchResults = mapOf(ORIGINAL to listOf(Candidate("21", "Frieren")))
    bangumi.factsResults = mapOf(REMOTE_ID to CandidateFacts(total = 28, isbn = null))
    val screen = AddScreen(prefill = PREFILL)
    val navigator = FakeNavigator(screen)
    presenter(screen, navigator = navigator).test {
      val state = awaitState { !it.loading }

      assertEquals(28, state.total)
      state.eventSink(AddScreen.Event.Confirm(TrackerId.ANILIST, "21"))
      state.eventSink(AddScreen.Event.MarkFinished)

      navigator.awaitPop()
      val item = repository.state().items.single()
      assertEquals(Status.COMPLETED, item.status)
      assertEquals(28, item.progress)
      assertEquals(28, item.total)
      assertEquals(
        listOf(TrackerId.BANGUMI to REMOTE_ID, TrackerId.ANILIST to "21"),
        item.links.map { it.tracker to it.remoteId },
      )
      assertEquals(1, repository.activityLog().first().size)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-61, US-2: the search result carried the total and the facts do not (anime and manga get no
   * total from facts) — `Mark Finished` still saves `progress == total`, not 0 at a null total.
   */
  @Test
  fun markFinishedSavesTheSearchResultTotalWhenTheFactsCarryNone() = runTest {
    aniList.searchResults = mapOf(ORIGINAL to listOf(Candidate("21", "Frieren")))
    val screen = AddScreen(prefill = PREFILL.copy(total = 12))
    val navigator = FakeNavigator(screen)
    presenter(screen, navigator = navigator).test {
      val state = awaitState { !it.loading }

      assertEquals(12, state.total)
      state.eventSink(AddScreen.Event.MarkFinished)

      navigator.awaitPop()
      val item = repository.state().items.single()
      assertEquals(Status.COMPLETED, item.status)
      assertEquals(12, item.progress)
      assertEquals(12, item.total)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-60: confirming a different candidate moves the selection — the row flags the UI renders its
   * checkmark and Confirm button from follow the confirmed remote id, so the old highlight goes and
   * only the confirmed candidate can re-emit its id.
   */
  @Test
  fun confirmingADifferentCandidateMovesTheSelection() = runTest {
    aniList.searchResults =
      mapOf(ORIGINAL to listOf(Candidate("21", ORIGINAL), Candidate("22", "Some Other Show")))
    val screen = AddScreen(prefill = PREFILL)
    presenter(screen).test {
      val state = awaitState { !it.loading }

      val preSelected = state.counterparts.single()
      assertEquals("21", preSelected.selected)
      assertTrue(preSelected.candidates.first().selected)

      state.eventSink(AddScreen.Event.Confirm(TrackerId.ANILIST, "22"))

      val confirmed = awaitState {
        it.counterparts.single().candidates.first { c -> c.remoteId == "22" }.selected
      }
      val row = confirmed.counterparts.single()
      assertEquals("22", row.selected)
      assertFalse(row.candidates.first { it.remoteId == "21" }.selected)
      assertTrue(row.candidates.first { it.remoteId == "22" }.selected)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-58 and AC-61: the sheet stores what the pick carried — its cover and names per language —
   * plus the facts' ISBN, whichever of *Add to Collection* or *Mark Finished* the owner taps, so a
   * search-added item owns its display data and Rule 14's guard 4 can match a book a later pull
   * brings (AC-68). Both buttons share the sheet's one save, so the proof runs for each event.
   */
  @Test
  fun addToCollectionStoresThePickCoverTitlesAndFactsIsbn() =
    addOrFinishStoresThePickCoverTitlesAndFactsIsbn(AddScreen.Event.AddToCollection)

  /** AC-58 and AC-61: *Mark Finished* stores the pick's display data and ISBN like *Add* does. */
  @Test
  fun markFinishedStoresThePickCoverTitlesAndFactsIsbn() =
    addOrFinishStoresThePickCoverTitlesAndFactsIsbn(AddScreen.Event.MarkFinished)

  private fun addOrFinishStoresThePickCoverTitlesAndFactsIsbn(event: AddScreen.Event) = runTest {
    bangumi.factsResults = mapOf(REMOTE_ID to CandidateFacts(total = 320, isbn = ISBN))
    val screen =
      AddScreen(
        prefill =
          PREFILL.copy(
            coverUrl = "https://bangumi.test/1001.jpg",
            names =
              AddScreen.Prefill.Names(
                original = "葬送のフリーレン",
                localized = TITLE,
                romaji = ORIGINAL,
              ),
          ),
      )
    val navigator = FakeNavigator(screen)
    presenter(screen, navigator = navigator).test {
      val state = awaitState { !it.loading }

      state.eventSink(event)

      navigator.awaitPop()
      val item = repository.state().items.single()
      assertEquals("https://bangumi.test/1001.jpg", item.coverUrl)
      assertEquals(
        Titles(original = "葬送のフリーレン", localized = TITLE, romaji = ORIGINAL),
        item.titles,
      )
      assertEquals(ISBN, item.isbn)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-61: an already-tracked work updates in place — no second item, the same id, and the finished
   * choice applied to it.
   */
  @Test
  fun addingAnAlreadyTrackedItemUpdatesItInPlace() = runTest {
    aniList.searchResults = mapOf(ORIGINAL to listOf(Candidate("21", ORIGINAL)))
    repository.addItem(
      itemId = "item-1",
      title = "中文标题一",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 28,
      links = listOf(Link(TrackerId.BANGUMI, REMOTE_ID)),
      now = NOW,
    )
    bangumi.entry = RemoteEntry(REMOTE_ID, Status.CURRENT, progress = 4, updatedAt = NOW)
    val screen = AddScreen(prefill = PREFILL.copy(original = ORIGINAL))
    val navigator = FakeNavigator(screen)
    presenter(screen, navigator = navigator).test {
      val state = awaitState { !it.loading }

      state.eventSink(AddScreen.Event.MarkFinished)

      navigator.awaitPop()
      val items = repository.state().items
      assertEquals(1, items.size)
      val item = items.single()
      assertEquals("item-1", item.id)
      assertEquals(Status.COMPLETED, item.status)
      assertEquals(TrackerId.ANILIST, item.link(TrackerId.ANILIST)?.tracker)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-61's idempotence: *Add to Collection* on an already-progressed item carries no initial
   * progress, so the repeat updates in place and keeps the progress it already had.
   */
  @Test
  fun anAddToCollectionRepeatKeepsTheProgressOfAnAlreadyProgressedItem() = runTest {
    aniList.searchResults = mapOf(ORIGINAL to listOf(Candidate("21", ORIGINAL)))
    repository.addItem(
      itemId = "item-1",
      title = TITLE,
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 28,
      links = listOf(Link(TrackerId.BANGUMI, REMOTE_ID)),
      now = NOW,
    )
    repository.log("item-1", progress = 4)
    bangumi.entry = RemoteEntry(REMOTE_ID, Status.CURRENT, progress = 4, updatedAt = NOW)
    val screen = AddScreen(prefill = PREFILL)
    val navigator = FakeNavigator(screen)
    presenter(screen, navigator = navigator).test {
      val state = awaitState { !it.loading }

      state.eventSink(AddScreen.Event.AddToCollection)

      navigator.awaitPop()
      val item = repository.state().items.single()
      assertEquals("item-1", item.id)
      assertEquals("the repeat add does not wipe the progress", 4, item.progress)
      assertEquals(Status.CURRENT, item.status)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** Without a prefill there is nothing to save; the sheet says where adding starts. */
  @Test
  fun withoutAPrefillTheSheetOffersNothingToSave() = runTest {
    val screen = AddScreen()
    val navigator = FakeNavigator(screen)
    presenter(screen, navigator = navigator).test {
      val state = awaitItem()

      assertNull(state.picked)
      assertFalse(state.loading)
      state.eventSink(AddScreen.Event.AddToCollection)

      val answered = awaitState { it.message != null || it.saving }
      assertTrue(repository.state().items.isEmpty())
      state.eventSink(AddScreen.Event.Close)
      navigator.awaitPop()
      cancelAndIgnoreRemainingEvents()
    }
  }

  private fun hardcoverPlugin() =
    TrackerPlugin(
      id = TrackerId.HARDCOVER,
      displayName = "Hardcover",
      kinds = setOf(Kind.BOOK),
      searchRequiresAuth = true,
    )

  private suspend fun CircuitReceiveTurbine<AddScreen.State>.awaitState(
    predicate: (AddScreen.State) -> Boolean,
  ): AddScreen.State {
    repeat(40) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 40 items")
  }

  private class FakeStore(initial: Settings = Settings()) : SettingsStore {
    private val flow = MutableStateFlow(initial)

    override val settings: Flow<Settings> = flow

    override suspend fun update(transform: (Settings) -> Settings) {
      flow.value = transform(flow.value)
    }
  }

  private companion object {
    const val REMOTE_ID = "1001"
    const val TITLE = "中文标题一"
    const val ORIGINAL = "Sousou no Frieren"
    const val ISBN = "9784041000000"
    val PREFILL =
      AddScreen.Prefill(
        tracker = TrackerId.BANGUMI,
        remoteId = REMOTE_ID,
        kind = Kind.ANIME,
        title = TITLE,
        original = ORIGINAL,
      )
  }
}
