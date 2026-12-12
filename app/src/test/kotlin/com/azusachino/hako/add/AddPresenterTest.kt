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
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.io.File
import java.util.UUID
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
 * AC-5 to AC-8 from the screen's side: what each search is asked, what the other side is searched
 * by, what a confirm and a skip link, and what a link's removal, re-search and offset do.
 *
 * Every test takes the first emitted state's `eventSink` and sends events through it; the state
 * itself is read only through [awaitState], so a test never depends on how many emissions an event
 * happens to produce.
 */
@RunWith(RobolectricTestRunner::class)
class AddPresenterTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var tokens: TokenStore
  private lateinit var bangumi: FakeTracker
  private lateinit var aniList: FakeTracker
  private lateinit var hardcover: FakeTracker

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
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun repository(): HakoRepository =
    newRepository(
      database,
      FakeScheduler(),
      mapOf(
        TrackerId.BANGUMI to bangumi,
        TrackerId.ANILIST to aniList,
        TrackerId.HARDCOVER to hardcover,
      ),
      tokens,
    )

  private fun setup(repository: HakoRepository = repository()): ItemSetup =
    ItemSetup(
      trackers =
        mapOf(
          TrackerId.BANGUMI to bangumi,
          TrackerId.ANILIST to aniList,
          TrackerId.HARDCOVER to hardcover,
        ),
      tokenStore = tokens,
      repository = repository,
      newId = { ITEM_ID },
    )

  /** AC-5: adding an anime searches Bangumi and the row carries both names. */
  @Test
  fun searchingAnimeAsksBangumiAndShowsBothNames() = runTest {
    bangumi.searchResults = mapOf(QUERY to listOf(Candidate("1001", "中文标题一", "Original Title One")))
    presenter(setup()).test {
      val events = awaitItem().eventSink
      events(AddScreen.Event.ChangeQuery(QUERY))
      events(AddScreen.Event.Search)

      val found = awaitState { it.candidates.isNotEmpty() }

      assertEquals("中文标题一", found.candidates.single().title)
      assertEquals("Original Title One", found.candidates.single().alternateTitle)
      assertEquals(listOf(TrackerId.BANGUMI to QUERY), bangumi.searches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-6: the AniList query is the Bangumi subject's *original* name, not its Chinese one. */
  @Test
  fun aBangumiPickAsksAniListForTheOriginalName() = runTest {
    bangumi.searchResults = mapOf(QUERY to listOf(Candidate("1001", "中文标题一", "Original Title One")))
    aniList.searchResults =
      mapOf("Original Title One" to listOf(Candidate("21", "Title One", "原題一")))
    presenter(setup()).test {
      val events = awaitItem().eventSink
      events(AddScreen.Event.ChangeQuery(QUERY))
      events(AddScreen.Event.Search)
      awaitState { it.candidates.isNotEmpty() }
      events(AddScreen.Event.Pick("1001"))

      val suggested = awaitState { it.suggestions.isNotEmpty() }

      assertEquals(TrackerId.ANILIST, suggested.counterpart)
      assertEquals(listOf(TrackerId.ANILIST to "Original Title One"), aniList.searches)
      assertEquals("Title One", suggested.suggestions.single().title)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-6: confirming the AniList candidate links the item to both trackers, in one write. */
  @Test
  fun confirmingTheCounterpartLinksBothTrackers() = runTest {
    val repository = repository()
    bangumi.searchResults = mapOf(QUERY to listOf(Candidate("1001", "中文标题一", "Original Title One")))
    aniList.searchResults =
      mapOf("Original Title One" to listOf(Candidate("21", "Title One", "原題一")))
    val navigator = FakeNavigator(AddScreen())
    AddPresenter(navigator, AddScreen(), setup(repository)).test {
      val events = awaitItem().eventSink
      events(AddScreen.Event.ChangeQuery(QUERY))
      events(AddScreen.Event.Search)
      awaitState { it.candidates.isNotEmpty() }
      events(AddScreen.Event.Pick("1001"))
      awaitState { it.suggestions.isNotEmpty() }
      events(AddScreen.Event.Confirm("21"))

      navigator.awaitPop()

      val links = repository.state().items.single().links
      assertEquals(setOf(TrackerId.BANGUMI, TrackerId.ANILIST), links.map { it.tracker }.toSet())
      assertTrue(bangumi.writes.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-6: skipping AniList creates a Bangumi-only link. */
  @Test
  fun skippingTheCounterpartLinksOnlyBangumi() = runTest {
    val repository = repository()
    bangumi.searchResults = mapOf(QUERY to listOf(Candidate("1001", "中文标题一", "Original Title One")))
    aniList.searchResults =
      mapOf("Original Title One" to listOf(Candidate("21", "Title One", "原題一")))
    val navigator = FakeNavigator(AddScreen())
    AddPresenter(navigator, AddScreen(), setup(repository)).test {
      val events = awaitItem().eventSink
      events(AddScreen.Event.ChangeQuery(QUERY))
      events(AddScreen.Event.Search)
      awaitState { it.candidates.isNotEmpty() }
      events(AddScreen.Event.Pick("1001"))
      awaitState { it.suggestions.isNotEmpty() }
      events(AddScreen.Event.Skip)

      navigator.awaitPop()

      val links = repository.state().items.single().links
      assertEquals(listOf(TrackerId.BANGUMI), links.map { it.tracker })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-7: a Bangumi book whose infobox has an ISBN is searched on Hardcover by that ISBN. */
  @Test
  fun aBookFromBangumiAsksHardcoverByItsIsbn() = runTest {
    bangumi.searchResults = mapOf(QUERY to listOf(Candidate("3001", "轻小说", "A Light Novel")))
    bangumi.factsResults = mapOf("3001" to CandidateFacts(total = 320, isbn = "9784041000000"))
    presenter(setup()).test {
      val events = awaitItem().eventSink
      events(AddScreen.Event.ChooseKind(Kind.BOOK))
      events(AddScreen.Event.ChangeQuery(QUERY))
      events(AddScreen.Event.Search)
      awaitState { it.candidates.isNotEmpty() }
      events(AddScreen.Event.Pick("3001"))

      awaitState { it.counterpart == TrackerId.HARDCOVER }

      assertEquals(listOf(TrackerId.HARDCOVER to "9784041000000"), hardcover.searches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-7: without an ISBN the other side is searched by the pick's original title. */
  @Test
  fun aBookFromBangumiWithoutAnIsbnAsksHardcoverByTheTitle() = runTest {
    bangumi.searchResults = mapOf(QUERY to listOf(Candidate("3001", "轻小说", "A Light Novel")))
    bangumi.factsResults = mapOf("3001" to CandidateFacts(total = 244, isbn = null))
    presenter(setup()).test {
      val events = awaitItem().eventSink
      events(AddScreen.Event.ChooseKind(Kind.BOOK))
      events(AddScreen.Event.ChangeQuery(QUERY))
      events(AddScreen.Event.Search)
      awaitState { it.candidates.isNotEmpty() }
      events(AddScreen.Event.Pick("3001"))

      awaitState { it.counterpart == TrackerId.HARDCOVER }

      assertEquals(listOf(TrackerId.HARDCOVER to "A Light Novel"), hardcover.searches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-7 from the other side: a Hardcover pick searches Bangumi by the picked title. */
  @Test
  fun aBookFromHardcoverAsksBangumiByTheTitle() = runTest {
    hardcover.searchResults = mapOf("Dune" to listOf(Candidate("101", "Dune", "Frank Herbert")))
    hardcover.factsResults = mapOf("101" to CandidateFacts(total = 412, isbn = null))
    presenter(setup()).test {
      val events = awaitItem().eventSink
      events(AddScreen.Event.ChooseKind(Kind.BOOK))
      events(AddScreen.Event.ChooseSource(TrackerId.HARDCOVER))
      events(AddScreen.Event.ChangeQuery("Dune"))
      events(AddScreen.Event.Search)
      awaitState { it.candidates.isNotEmpty() }
      events(AddScreen.Event.Pick("101"))

      awaitState { it.counterpart == TrackerId.BANGUMI }

      assertEquals(listOf(TrackerId.BANGUMI to "Dune"), bangumi.searches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-7 from the other side, with an ISBN: Hardcover's editions name it, so Bangumi is asked by it
   * rather than by a title that may not translate.
   */
  @Test
  fun aBookFromHardcoverWithAnIsbnAsksBangumiByTheIsbn() = runTest {
    hardcover.searchResults = mapOf("dune" to listOf(Candidate("101", "Dune", "Frank Herbert")))
    hardcover.factsResults = mapOf("101" to CandidateFacts(total = 412, isbn = "9780441013593"))
    presenter(setup()).test {
      val events = awaitItem().eventSink
      events(AddScreen.Event.ChooseKind(Kind.BOOK))
      events(AddScreen.Event.ChooseSource(TrackerId.HARDCOVER))
      events(AddScreen.Event.ChangeQuery("dune"))
      events(AddScreen.Event.Search)
      awaitState { it.candidates.isNotEmpty() }
      events(AddScreen.Event.Pick("101"))

      awaitState { it.counterpart == TrackerId.BANGUMI }

      assertEquals(listOf(TrackerId.BANGUMI to "9780441013593"), bangumi.searches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** The brief's candidate data: a book's page count becomes the new item's total. */
  @Test
  fun aBooksPageCountBecomesTheItemsTotal() = runTest {
    val repository = repository()
    bangumi.searchResults = mapOf(QUERY to listOf(Candidate("3001", "轻小说", "A Light Novel")))
    bangumi.factsResults = mapOf("3001" to CandidateFacts(total = 320, isbn = null))
    val navigator = FakeNavigator(AddScreen())
    AddPresenter(navigator, AddScreen(), setup(repository)).test {
      val events = awaitItem().eventSink
      events(AddScreen.Event.ChooseKind(Kind.BOOK))
      events(AddScreen.Event.ChangeQuery(QUERY))
      events(AddScreen.Event.Search)
      awaitState { it.candidates.isNotEmpty() }
      events(AddScreen.Event.Pick("3001"))
      awaitState { it.counterpart == TrackerId.HARDCOVER }
      events(AddScreen.Event.Skip)

      navigator.awaitPop()

      assertEquals(320, repository.state().items.single().total)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-8: a book may carry only a Hardcover link, and the sources a book is offered are Bangumi and
   * Hardcover — AniList is not among them, so it cannot be chosen.
   */
  @Test
  fun aBookWithOnlyAHardcoverLinkOffersNoAniList() = runTest {
    val repository = repository()
    repository.addItem(
      itemId = ITEM_ID,
      title = "Test Title",
      kind = Kind.BOOK,
      status = Status.PLANNING,
      total = 412,
      links = listOf(Link(TrackerId.HARDCOVER, "101")),
      now = NOW,
    )
    presenter(setup(repository), ITEM_ID).test {
      awaitItem()

      val state = awaitState { it.links.isNotEmpty() }

      assertEquals(listOf(TrackerId.HARDCOVER), state.links.map { it.tracker })
      assertEquals(listOf(TrackerId.BANGUMI, TrackerId.HARDCOVER), state.sources)
      assertFalse(state.sources.contains(TrackerId.ANILIST))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** Rule 11: removing a link changes nothing on the tracker, so no write is ever sent. */
  @Test
  fun removingALinkWritesNothingToTheTracker() = runTest {
    val repository = repository()
    repository.addItem(
      itemId = ITEM_ID,
      title = "Test Title",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(TrackerId.BANGUMI, "1001")),
      now = NOW,
    )
    presenter(setup(repository), ITEM_ID).test {
      awaitItem()
      val events = (awaitState { it.links.isNotEmpty() }).eventSink
      events(AddScreen.Event.RemoveLink(TrackerId.BANGUMI))

      val after = awaitState { it.links.isEmpty() }

      assertTrue(after.message.orEmpty().contains("not changed"))
      assertTrue(bangumi.writes.isEmpty())
      assertTrue(repository.state().items.single().links.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-8: an anime link's episode offset is editable, and only the local link moves. */
  @Test
  fun anAnimeLinksEpisodeOffsetIsEditable() = runTest {
    val repository = repository()
    repository.addItem(
      itemId = ITEM_ID,
      title = "Test Title",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(TrackerId.BANGUMI, "1001")),
      now = NOW,
    )
    presenter(setup(repository), ITEM_ID).test {
      awaitItem()
      val events = awaitState { it.links.isNotEmpty() }
      assertTrue(events.links.single().editableOffset)
      events.eventSink(AddScreen.Event.SetOffset(TrackerId.BANGUMI, 3))

      val edited = awaitState { it.links.single().offset == 3 }

      assertEquals(3, edited.links.single().offset)
      assertEquals(3, repository.state().item(ITEM_ID)!!.link(TrackerId.BANGUMI)!!.offset)
      assertTrue(bangumi.writes.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-8: re-searching a link replaces it, and keeps one link per tracker. */
  @Test
  fun reSearchingALinkReplacesIt() = runTest {
    val repository = repository()
    repository.addItem(
      itemId = ITEM_ID,
      title = "Test Title",
      kind = Kind.ANIME,
      status = Status.PLANNING,
      total = 12,
      links = listOf(Link(TrackerId.BANGUMI, "1001")),
      now = NOW,
    )
    bangumi.searchResults = mapOf(QUERY to listOf(Candidate("1002", "换了一个", "Another One")))
    presenter(setup(repository), ITEM_ID).test {
      awaitItem()
      val events = (awaitState { it.links.isNotEmpty() }).eventSink
      events(AddScreen.Event.ReSearch(TrackerId.BANGUMI))
      events(AddScreen.Event.ChangeQuery(QUERY))
      events(AddScreen.Event.Search)
      awaitState { it.candidates.isNotEmpty() }
      events(AddScreen.Event.Pick("1002"))

      val replaced = awaitState { it.links.single().remoteId == "1002" }

      assertEquals(1, replaced.links.size)
      assertEquals("1002", repository.state().item(ITEM_ID)!!.link(TrackerId.BANGUMI)!!.remoteId)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** The item's status starts as the picked tracker's own, and its links are the confirmed ones. */
  @Test
  fun theItemStartsWithThePickedTrackersRemoteStatus() = runTest {
    val repository = repository()
    bangumi.entry = RemoteEntry("1001", Status.CURRENT, progress = 4, updatedAt = NOW)
    bangumi.searchResults = mapOf(QUERY to listOf(Candidate("1001", "中文标题一", "Original Title One")))
    val navigator = FakeNavigator(AddScreen())
    AddPresenter(navigator, AddScreen(), setup(repository)).test {
      val events = awaitItem().eventSink
      events(AddScreen.Event.ChangeQuery(QUERY))
      events(AddScreen.Event.Search)
      awaitState { it.candidates.isNotEmpty() }
      events(AddScreen.Event.Pick("1001"))
      awaitState { it.counterpart == TrackerId.ANILIST }
      events(AddScreen.Event.Skip)

      navigator.awaitPop()

      val item = repository.state().items.single()
      assertEquals("中文标题一", repository.library().first().title(item.id))
      assertEquals(Status.CURRENT, item.status)
      assertEquals(Status.CURRENT, item.link(TrackerId.BANGUMI)!!.confirmed?.status)
      assertNull(item.link(TrackerId.ANILIST))
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-36: the AniList answer that shares a name with the Bangumi pick is listed first and
   * pre-selected with its cover, the others are not, and nothing is linked until Confirm.
   */
  @Test
  fun theBestSuggestionIsPreSelectedFirstAndNothingIsLinkedBeforeConfirm() = runTest {
    val repository = repository()
    bangumi.searchResults =
      mapOf(
        QUERY to
          listOf(
            Candidate(
              "1001",
              "葬送的芙莉莲",
              "Sousou no Frieren",
              coverUrl = "https://bangumi.test/1001.jpg",
              titles = Titles(original = "Sousou no Frieren", localized = "葬送的芙莉莲"),
            ),
          ),
      )
    aniList.searchResults =
      mapOf(
        "Sousou no Frieren" to
          listOf(
            Candidate("22", "Some Other Show", coverUrl = "https://anilist.test/22.jpg"),
            Candidate(
              "21",
              "Frieren",
              coverUrl = "https://anilist.test/21.jpg",
              titles = Titles(romaji = "ＳＯＵＳＯＵ　ＮＯ　ＦＲＩＥＲＥＮ"),
            ),
          ),
      )
    val navigator = FakeNavigator(AddScreen())
    AddPresenter(navigator, AddScreen(), setup(repository)).test {
      val events = awaitItem().eventSink
      events(AddScreen.Event.ChangeQuery(QUERY))
      events(AddScreen.Event.Search)
      awaitState { it.candidates.isNotEmpty() }
      events(AddScreen.Event.Pick("1001"))

      val suggested = awaitState { it.suggestions.isNotEmpty() }

      assertEquals(listOf("21", "22"), suggested.suggestions.map { it.remoteId })
      assertTrue(suggested.suggestions.first().selected)
      assertFalse(suggested.suggestions[1].selected)
      assertEquals("https://anilist.test/21.jpg", suggested.suggestions.first().coverUrl)
      assertEquals("Frieren", suggested.suggestions.first().title)
      assertEquals(
        listOf("ＳＯＵＳＯＵ　ＮＯ　ＦＲＩＥＲＥＮ"),
        suggested.suggestions.first().titles,
      )
      assertTrue(repository.state().items.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-36: with no name in common nothing is pre-selected, and Confirm still links the tapped row.
   */
  @Test
  fun withoutAMatchNothingIsPreSelected() = runTest {
    bangumi.searchResults =
      mapOf(
        QUERY to
          listOf(
            Candidate(
              "1001",
              "葬送的芙莉莲",
              "Sousou no Frieren",
              titles = Titles(original = "Sousou no Frieren", localized = "葬送的芙莉莲"),
            ),
          ),
      )
    aniList.searchResults =
      mapOf(
        "Sousou no Frieren" to
          listOf(Candidate("22", "Some Other Show"), Candidate("23", "Another One")),
      )
    presenter(setup()).test {
      val events = awaitItem().eventSink
      events(AddScreen.Event.ChangeQuery(QUERY))
      events(AddScreen.Event.Search)
      awaitState { it.candidates.isNotEmpty() }
      events(AddScreen.Event.Pick("1001"))

      val suggested = awaitState { it.suggestions.isNotEmpty() }

      assertEquals(listOf("22", "23"), suggested.suggestions.map { it.remoteId })
      assertTrue(suggested.suggestions.none { it.selected })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-34 and AC-36: a prefilled pick goes through the same pre-selection. The Search tab hands
   * over a title and no per-language titles, and that title still finds its counterpart, so the one
   * row that shares it is pre-selected with its cover and nothing is linked before Confirm.
   */
  @Test
  fun aPrefillPreSelectsTheSuggestionThatSharesItsTitle() = runTest {
    val repository = repository()
    aniList.searchResults =
      mapOf(
        "Title One" to
          listOf(
            Candidate(
              "21",
              "Title One",
              "原題一",
              coverUrl = "https://anilist.test/21.jpg",
              titles = Titles(romaji = "Title One", original = "原題一"),
            ),
            Candidate("22", "Some Other Show", coverUrl = "https://anilist.test/22.jpg"),
          ),
      )
    val screen =
      AddScreen(prefill = AddScreen.Prefill(TrackerId.BANGUMI, "1001", Kind.ANIME, "Title One"))
    AddPresenter(FakeNavigator(screen), screen, setup(repository)).test {
      val state = awaitState { it.counterpart != null && it.suggestions.isNotEmpty() }

      assertEquals(Kind.ANIME, state.kind)
      assertEquals(TrackerId.BANGUMI, state.source)
      assertEquals("1001", state.picked?.remoteId)
      assertEquals("Title One", state.picked?.title)
      assertTrue(state.candidates.isEmpty())
      assertEquals(TrackerId.ANILIST, state.counterpart)
      assertEquals(listOf("21", "22"), state.suggestions.map { it.remoteId })
      assertTrue(state.suggestions.first().selected)
      assertFalse(state.suggestions[1].selected)
      assertEquals("https://anilist.test/21.jpg", state.suggestions.first().coverUrl)
      assertTrue(bangumi.searches.isEmpty())
      assertEquals(listOf(TrackerId.ANILIST to "Title One"), aniList.searches)
      assertTrue(repository.state().items.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-36: a prefilled pick's title that two candidates share equally pre-selects neither, so the
   * owner chooses; both rows are still offered in the tracker's own order.
   */
  @Test
  fun aPrefillWithTwoEqualCandidatesPreSelectsNothing() = runTest {
    val repository = repository()
    aniList.searchResults =
      mapOf(
        "Title One" to
          listOf(
            Candidate("21", "Title One"),
            Candidate("22", "ＴＩＴＬＥ　ＯＮＥ", titles = Titles(romaji = "Title One")),
          ),
      )
    val screen =
      AddScreen(prefill = AddScreen.Prefill(TrackerId.BANGUMI, "1001", Kind.ANIME, "Title One"))
    AddPresenter(FakeNavigator(screen), screen, setup(repository)).test {
      val state = awaitState { it.counterpart != null && it.suggestions.isNotEmpty() }

      assertEquals(listOf("21", "22"), state.suggestions.map { it.remoteId })
      assertTrue(state.suggestions.none { it.selected })
      assertTrue(repository.state().items.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  private fun presenter(setup: ItemSetup, itemId: String? = null): AddPresenter {
    val screen = AddScreen(itemId)
    return AddPresenter(FakeNavigator(screen), screen, setup)
  }

  private suspend fun CircuitReceiveTurbine<AddScreen.State>.awaitState(
    predicate: (AddScreen.State) -> Boolean,
  ): AddScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  private companion object {
    const val QUERY = "test-query"
    const val ITEM_ID = "item-1"
  }
}
