package com.azusachino.hako.search

import android.content.Context
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.add.ItemSetup
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.model.Viewer
import com.azusachino.hako.core.sync.SyncDriver
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.item.ItemScreen
import com.azusachino.hako.item.WorkScreen
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.SettingsStore
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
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
 * AC-59 from the screen's side: one query asks every enabled, pinned plugin for the chosen kind
 * *concurrently* — a slow or failing plugin costs only its own answer — and signed-out Bangumi and
 * AniList are asked all the same, with the blank token the public endpoint expects (no
 * short-circuit), while an auth-gated signed-out plugin is not asked and says so. Recent queries
 * are kept, results already in the collection are badged and open the item, and *Create local item*
 * writes a 0-link item.
 *
 * The plugin set is the registry's (`pinnedFor(kind)`), the tokens the store's, and the tracker
 * calls [ScriptedTracker]'s — a fake that answers from memory, records the token each search was
 * handed, and can hold one answer behind a gate so a test can watch the others finish first.
 */
@RunWith(RobolectricTestRunner::class)
class SearchPresenterTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var tokens: TokenStore
  private lateinit var bangumi: ScriptedTracker
  private lateinit var aniList: ScriptedTracker
  private lateinit var hardcover: ScriptedTracker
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
    bangumi = ScriptedTracker(TrackerId.BANGUMI)
    aniList = ScriptedTracker(TrackerId.ANILIST)
    hardcover = ScriptedTracker(TrackerId.HARDCOVER)
    val trackers = mapOf(bangumi.id to bangumi, aniList.id to aniList, hardcover.id to hardcover)
    registry = TrackerPluginRegistry(FakeStore())
    repository =
      HakoRepository(
        database = database,
        driver = SyncDriver(trackers),
        tokenStore = tokens,
        scheduler = FakeScheduler(),
        plugins = registry,
        trackers = trackers,
        clock = { NOW },
      )
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun setup(): ItemSetup = ItemSetup(trackers(), tokens, repository)

  private fun trackers(): Map<TrackerId, Tracker> =
    mapOf(bangumi.id to bangumi, aniList.id to aniList, hardcover.id to hardcover)

  private fun presenter(navigator: FakeNavigator = FakeNavigator(SearchScreen)): SearchPresenter =
    SearchPresenter(navigator, setup(), tokens, registry, repository)

  /**
   * AC-59: every pinned plugin is asked, and a slow one holds back nothing — AniList's answer is on
   * screen while Bangumi's is still out, and both searches were launched.
   */
  @Test
  fun aSlowPluginDoesNotBlockTheOthersAnswers() = runTest {
    bangumi.gate = CompletableDeferred()
    bangumi.answers = mapOf(QUERY to listOf(Candidate("1001", "番剧一", "Bangumi One")))
    aniList.answers = mapOf(QUERY to listOf(Candidate("21", "AniList One")))
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)

      val partial = awaitState { it.results.isNotEmpty() }

      assertEquals(listOf(TrackerId.ANILIST), partial.results.map { it.tracker })
      assertTrue(partial.searching)

      bangumi.gate?.complete(Unit)

      val done = awaitState { it.searched }
      assertEquals(
        setOf(TrackerId.BANGUMI, TrackerId.ANILIST),
        done.results.map { it.tracker }.toSet(),
      )
      assertEquals(listOf(QUERY), bangumi.searches)
      assertEquals(listOf(QUERY), aniList.searches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-59: one failing plugin costs its own answer only; the others' rows still land. */
  @Test
  fun aFailingPluginDoesNotBlockTheOthers() = runTest {
    bangumi.failures += TrackerFailure.Transient
    aniList.answers =
      mapOf(
        QUERY to
          listOf(
            Candidate(
              "21",
              "Frieren",
              alternateTitle = "葬送のフリーレン",
              coverUrl = COVER,
              titles = Titles(romaji = "Frieren", original = "葬送のフリーレン"),
            ),
          ),
      )
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)

      val answered = awaitState { it.searched }

      assertEquals(listOf(TrackerId.ANILIST), answered.results.map { it.tracker })
      assertEquals("葬送のフリーレン", answered.results.single().title)
      // Titles.display: the native name headlines; the localized-first line's first answer is the
      // original itself here — no localized title exists — so the row keeps one name.
      assertNull(answered.results.single().originalTitle)
      assertEquals(COVER, answered.results.single().coverUrl)
      assertTrue(answered.failures.containsKey(TrackerId.BANGUMI))
      assertTrue(answered.searched)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-59: signed out, Bangumi and AniList are still asked — with the blank token their public
   * endpoints expect, not skipped — and their answers land as rows.
   */
  @Test
  fun signedOutPublicPluginsAreAskedWithTheBlankToken() = runTest {
    tokens.delete(TrackerId.BANGUMI)
    tokens.delete(TrackerId.ANILIST)
    bangumi.answers = mapOf(QUERY to listOf(Candidate("1001", "番剧一")))
    aniList.answers = mapOf(QUERY to listOf(Candidate("21", "AniList One")))
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)

      val answered = awaitState { it.searched }

      assertEquals(
        setOf(TrackerId.BANGUMI, TrackerId.ANILIST),
        answered.results.map { it.tracker }.toSet(),
      )
      assertEquals(listOf(""), bangumi.tokensSeen)
      assertEquals(listOf(""), aniList.tokensSeen)
      assertTrue(answered.signedOut.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-59: an auth-gated plugin signed out is not asked, and the screen names it. */
  @Test
  fun aSignedOutAuthGatedPluginIsNotAskedAndSaysSo() = runTest {
    tokens.delete(TrackerId.BANGUMI)
    tokens.delete(TrackerId.ANILIST)
    tokens.delete(TrackerId.HARDCOVER)
    bangumi.answers = mapOf(QUERY to listOf(Candidate("3001", "书一")))
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChooseKind(Kind.BOOK))
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)

      val answered = awaitState { it.searched }

      assertEquals(listOf(TrackerId.HARDCOVER), answered.signedOut)
      assertEquals(listOf(TrackerId.BANGUMI), answered.results.map { it.tracker })
      assertTrue(hardcover.searches.isEmpty())
      assertEquals(listOf(""), bangumi.tokensSeen)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** AC-59: queries join the recents most-recent first, once each, and can be removed. */
  @Test
  fun queriesJoinTheRecentsMostRecentFirstOnceEach() = runTest {
    bangumi.answers =
      mapOf("alpha" to listOf(Candidate("1001", "一")), "beta" to listOf(Candidate("1002", "二")))
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery("alpha"))
      events(SearchScreen.Event.Search)
      awaitState { it.searched }

      events(SearchScreen.Event.ChangeQuery("beta"))
      events(SearchScreen.Event.Search)
      awaitState { it.searched && it.recents == listOf("beta", "alpha") }

      events(SearchScreen.Event.ChangeQuery("alpha"))
      events(SearchScreen.Event.Search)
      val again = awaitState { it.searched && it.recents == listOf("alpha", "beta") }

      again.eventSink(SearchScreen.Event.RemoveRecent("beta"))
      val removed = awaitState { it.recents == listOf("alpha") }
      removed.eventSink(SearchScreen.Event.ClearRecents)

      val cleared = awaitState { it.recents.isEmpty() }
      assertTrue(cleared.recents.isEmpty())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-59: a result the collection already links is badged `In Collection` with its item, and opens
   * the item; an untracked one goes to the Add & Track sheet with the pick.
   */
  @Test
  fun aTrackedResultIsBadgedAndOpensTheItemWhileAnUntrackedOneOpensTheSheet() = runTest {
    repository.addItem(
      itemId = "item-1",
      title = "Tracked One",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(TrackerId.BANGUMI, "1001")),
      now = NOW,
    )
    bangumi.answers =
      mapOf(
        QUERY to
          listOf(
            Candidate("1001", "番剧一", "Bangumi One"),
            Candidate("1002", "番剧二", "Bangumi Two"),
          ),
      )
    val navigator = FakeNavigator(SearchScreen)
    presenter(navigator).test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)

      val answered = awaitState { state ->
        state.searched && state.results.firstOrNull { it.remoteId == "1001" }?.inCollection == true
      }

      val badge = answered.results.first { it.remoteId == "1001" }
      assertTrue(badge.inCollection)
      assertEquals("item-1", badge.itemId)
      val fresh = answered.results.first { it.remoteId == "1002" }
      assertFalse(fresh.inCollection)
      // This state's sink closed over the ownedBy that has the badge; the first state's did not.
      answered.eventSink(SearchScreen.Event.Open(TrackerId.BANGUMI, "1001"))

      assertEquals(ItemScreen("item-1"), navigator.awaitNextScreen())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-59: two plugins can answer the same remote id — the badge is keyed by (tracker, remote id),
   * and a tap must open *its own row's* plugin: the tracked AniList hit opens the item, the
   * untracked Bangumi hit with the same id opens the Add & Track sheet with Bangumi's pick.
   */
  @Test
  fun aCollidingRemoteIdOpensItsOwnPluginsRow() = runTest {
    repository.addItem(
      itemId = "item-1",
      title = "AniList Tracked",
      kind = Kind.ANIME,
      status = Status.CURRENT,
      total = 12,
      links = listOf(Link(TrackerId.ANILIST, "1001")),
      now = NOW,
    )
    bangumi.answers = mapOf(QUERY to listOf(Candidate("1001", "番剧一", "Bangumi One")))
    aniList.answers = mapOf(QUERY to listOf(Candidate("1001", "AniList One")))
    val navigator = FakeNavigator(SearchScreen)
    presenter(navigator).test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)

      val answered = awaitState { state ->
        state.searched &&
          state.results.firstOrNull { it.tracker == TrackerId.ANILIST }?.inCollection == true
      }

      val tracked = answered.results.first { it.tracker == TrackerId.ANILIST }
      val fresh = answered.results.first { it.tracker == TrackerId.BANGUMI }
      assertTrue("the tracked AniList hit is badged", tracked.inCollection)
      assertFalse("the same-id Bangumi hit is not", fresh.inCollection)

      answered.eventSink(SearchScreen.Event.Open(tracked.tracker, tracked.remoteId))
      assertEquals(ItemScreen("item-1"), navigator.awaitNextScreen())

      answered.eventSink(SearchScreen.Event.Open(fresh.tracker, fresh.remoteId))
      assertEquals(
        WorkScreen(
          tracker = TrackerId.BANGUMI,
          remoteId = "1001",
          title = "番剧一",
          pick =
            AddScreen.Prefill(
              tracker = TrackerId.BANGUMI,
              remoteId = "1001",
              kind = Kind.ANIME,
              title = "番剧一",
              original = "Bangumi One",
            ),
        ),
        navigator.awaitNextScreen(),
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-59 through the work's own page (owner request 2026-12-20): an untracked result opens the
   * work's detail page carrying the pick, whose *Add to tracking* opens the pre-filled sheet.
   */
  @Test
  fun anUntrackedResultOpensTheWorksOwnPageWithThatPick() = runTest {
    bangumi.answers = mapOf(QUERY to listOf(Candidate("1002", "番剧二", "Bangumi Two")))
    val navigator = FakeNavigator(SearchScreen)
    presenter(navigator).test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)
      awaitState { it.searched }

      events(SearchScreen.Event.Open(TrackerId.BANGUMI, "1002"))

      assertEquals(
        WorkScreen(
          tracker = TrackerId.BANGUMI,
          remoteId = "1002",
          title = "番剧二",
          pick =
            AddScreen.Prefill(
              tracker = TrackerId.BANGUMI,
              remoteId = "1002",
              kind = Kind.ANIME,
              title = "番剧二",
              original = "Bangumi Two",
            ),
        ),
        navigator.awaitNextScreen(),
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-59 and AC-58: a candidate's names per language show on the row and ride into the work page's
   * pick when it opens, so the item an add from Global Search saves stores them — removing the
   * names forwarding from this path fails here.
   */
  @Test
  fun anOpenedCandidatesTitlesReachThePrefillNames() = runTest {
    bangumi.answers =
      mapOf(
        QUERY to
          listOf(
            Candidate(
              "1003",
              "葬送のフリーレン",
              titles = Titles(original = "葬送のフリーレン", localized = "葬送的芙莉莲"),
            ),
          ),
      )
    val navigator = FakeNavigator(SearchScreen)
    presenter(navigator).test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)
      val answered = awaitState { it.searched }

      // The row headlines the native name — the owner's title preference — with the localized one
      // beneath it, while the pick keeps the tracker's own name (AC-9).
      assertEquals("葬送のフリーレン", answered.results.single().title)
      assertEquals("葬送的芙莉莲", answered.results.single().originalTitle)
      assertEquals("葬送のフリーレン", answered.results.single().pickTitle)

      // The row carries the names per language it will hand on.
      assertEquals(
        Titles(original = "葬送のフリーレン", localized = "葬送的芙莉莲"),
        answered.results.single().titles,
      )

      events(SearchScreen.Event.Open(TrackerId.BANGUMI, "1003"))

      assertEquals(
        WorkScreen(
          tracker = TrackerId.BANGUMI,
          remoteId = "1003",
          title = "葬送のフリーレン",
          pick =
            AddScreen.Prefill(
              tracker = TrackerId.BANGUMI,
              remoteId = "1003",
              kind = Kind.ANIME,
              title = "葬送のフリーレン",
              original = "葬送のフリーレン",
              names = AddScreen.Prefill.Names(original = "葬送のフリーレン", localized = "葬送的芙莉莲"),
            ),
        ),
        navigator.awaitNextScreen(),
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-59: *Create local item* writes one 0-link item and leaves the search where it is — the
   * Explore tab's root (AC-57), where a pop would be the system back rather than a way back to a
   * screen.
   */
  @Test
  fun createLocalItemWritesAZeroLinkItemAndStaysOnTheSearch() = runTest {
    val navigator = FakeNavigator(SearchScreen)
    presenter(navigator).test {
      val events = awaitItem().eventSink
      events(
        SearchScreen.Event.CreateLocalItem(
          title = "Local Only",
          total = 7,
          status = Status.PLANNING,
        ),
      )

      // The write is awaited by the shelf: the search stays, so the item appearing is the only
      // signal the screen gives.
      repository.library().first { it.items.isNotEmpty() }
      val item = repository.state().items.single()
      assertEquals("Local Only", repository.library().first().title(item.id))
      assertEquals(Kind.ANIME, item.kind)
      assertEquals(Status.PLANNING, item.status)
      assertEquals(7, item.total)
      // AC-58: the typed title is also the item's localized — display — title, the one name its
      // owner chose for a work no tracker names.
      assertEquals(Titles(localized = "Local Only"), item.titles)
      assertTrue(item.links.isEmpty())
      navigator.assertPopIsEmpty()
      navigator.assertGoToIsEmpty()
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-59: a second query cancels the first's still-outstanding asks — a slow plugin from the first
   * search appends neither its rows nor its failures to the second, and its outstanding count never
   * settles `searching`/`searched` for the second query's answer.
   */
  @Test
  fun aSlowFirstQueryDoesNotCorruptTheSecondQuery() = runTest {
    bangumi.gate = CompletableDeferred()
    bangumi.answers = mapOf(QUERY to listOf(Candidate("1001", "番剧一", "Bangumi One")))
    aniList.answers =
      mapOf(
        QUERY to listOf(Candidate("21", "AniList One")),
        SECOND to listOf(Candidate("22", "AniList Two")),
      )
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)

      val partial = awaitState { it.results.isNotEmpty() }
      assertTrue(partial.searching)

      events(SearchScreen.Event.ChangeQuery(SECOND))
      events(SearchScreen.Event.Search)
      bangumi.gate?.complete(Unit)

      val done = awaitState { it.searched }
      assertEquals(
        "only the second query's rows stand",
        listOf("22"),
        done.results.map { it.remoteId },
      )
      assertFalse(done.searching)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Search as you type (design.md §5.4): a stream of keystrokes asks the trackers exactly once —
   * 400 ms after the last edit, not per keystroke. The ask is on screen as a normal answer.
   */
  @Test
  fun typingQuicklyMakesExactlyOneRequestAfterTheDebounce() = runTest {
    bangumi.answers = mapOf("frieren" to listOf(Candidate("1001", "Frieren")))
    aniList.answers = mapOf("frieren" to listOf(Candidate("21", "AniList Frieren")))
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery("f"))
      events(SearchScreen.Event.ChangeQuery("fr"))
      events(SearchScreen.Event.ChangeQuery("fri"))
      events(SearchScreen.Event.ChangeQuery("frie"))
      events(SearchScreen.Event.ChangeQuery("frier"))
      events(SearchScreen.Event.ChangeQuery("frieren"))

      // Not one keystroke's worth of requests: one virtual millisecond short of the debounce,
      // nothing has been asked.
      advanceTimeBy(DEBOUNCE_MS - 1)
      assertTrue(bangumi.searches.isEmpty())

      advanceTimeBy(DEBOUNCE_MS)
      runCurrent()
      val done = awaitState { it.searched }
      assertEquals(listOf("frieren"), bangumi.searches)
      assertEquals(listOf("frieren"), aniList.searches)
      assertEquals(listOf(TrackerId.BANGUMI, TrackerId.ANILIST), done.results.map { it.tracker })
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The minimum-query rule (design.md §5.4): blank or below-minimum clears the results and asks
   * nothing — no *No results* either — while a single CJK character carries the minimum and asks.
   */
  @Test
  fun belowMinimumMakesNoRequestAndClearsWhileASingleCjkCharacterSearches() = runTest {
    bangumi.answers =
      mapOf(
        QUERY to listOf(Candidate("1001", "Frieren")),
        "葬" to listOf(Candidate("1002", "葬送のフリーレン")),
      )
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)
      val answered = awaitState { it.searched && it.results.isNotEmpty() }

      // Blank or whitespace clears the results at once and asks nothing.
      answered.eventSink(SearchScreen.Event.ChangeQuery(" "))
      val cleared = awaitState { !it.searched && it.results.isEmpty() }

      // One ASCII character stays below the minimum: still cleared, still no ask.
      cleared.eventSink(SearchScreen.Event.ChangeQuery("f"))
      val below = awaitState { it.query == "f" && !it.searched && it.results.isEmpty() }
      advanceTimeBy(2 * DEBOUNCE_MS)
      runCurrent()
      assertEquals(listOf(QUERY), bangumi.searches)

      // One CJK character carries the minimum: it asks.
      below.eventSink(SearchScreen.Event.ChangeQuery("葬"))
      awaitState {
        it.searched && it.results.map { row -> row.remoteId } == listOf("1002")
      }
      assertEquals(listOf(QUERY, "葬"), bangumi.searches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The IME submit asks with no debounce — the trackers were asked at the same virtual instant —
   * and the same query again, already in flight or done, is not asked a second time.
   */
  @Test
  fun submitSearchesAtOnceAndDoesNotRepeatADoneQuery() = runTest {
    bangumi.answers = mapOf(QUERY to listOf(Candidate("1001", "Frieren")))
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)

      runCurrent()
      assertEquals(listOf(QUERY), bangumi.searches)
      val done = awaitState { it.searched }

      done.eventSink(SearchScreen.Event.Search)
      advanceTimeBy(2 * DEBOUNCE_MS)
      runCurrent()
      assertEquals("the same query asked once", listOf(QUERY), bangumi.searches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Recents are the submit's and the open's alone: a debounced search is typing, and typing fills
   * no recents; opening a result records the query the way a submit does.
   */
  @Test
  fun recentsAreRecordedOnlyOnSubmitOrOpen() = runTest {
    bangumi.answers =
      mapOf(
        "frieren" to listOf(Candidate("1001", "Frieren")),
        QUERY to listOf(Candidate("1002", "AniList One")),
      )
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery("frieren"))
      advanceTimeBy(DEBOUNCE_MS)
      runCurrent()
      val done = awaitState { it.searched }
      assertTrue("the debounced search filled no recents", done.recents.isEmpty())

      done.eventSink(SearchScreen.Event.Open(TrackerId.BANGUMI, "1001"))
      val opened = awaitState { it.recents == listOf("frieren") }

      opened.eventSink(SearchScreen.Event.ChangeQuery(QUERY))
      opened.eventSink(SearchScreen.Event.Search)
      awaitState { it.searched && it.recents == listOf(QUERY, "frieren") }
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * A kind change cancels and re-runs the search for the new kind: the old kind's outstanding ask —
   * held behind a gate — writes nothing into the new kind's answer, and both plugins are asked
   * again for the kind that was chosen.
   */
  @Test
  fun aKindChangeCancelsAndRerunsTheSearch() = runTest {
    bangumi.gate = CompletableDeferred()
    bangumi.answers = mapOf(QUERY to listOf(Candidate("1001", "Bangumi Anime")))
    aniList.answers = mapOf(QUERY to listOf(Candidate("21", "AniList One")))
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)
      val partial = awaitState { it.searching && it.results.isNotEmpty() }
      assertEquals(listOf(TrackerId.ANILIST), partial.results.map { it.tracker })

      events(SearchScreen.Event.ChooseKind(Kind.MANGA))
      bangumi.gate?.complete(Unit)
      advanceTimeBy(DEBOUNCE_MS)
      runCurrent()
      val rerun = awaitState {
        it.searched && it.results.isNotEmpty() && it.results.all { row -> row.kind == Kind.MANGA }
      }
      assertEquals(listOf(Kind.MANGA, Kind.MANGA), rerun.results.map { it.kind })
      assertEquals(listOf(QUERY, QUERY), bangumi.searches)
      assertEquals(listOf(QUERY, QUERY), aniList.searches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * A newer query cancels the standing search *before* its 400 ms wait, not after it: the old
   * query's answer, released while the newer query is still in its quiet window, writes nothing —
   * the wait ends and only the newer query's own answer stands. (A kind change rides the same
   * snapshot flow and cancels the same way.)
   */
  @Test
  fun aNewerQueryCancelsTheStandingSearchBeforeItsDebounceWait() = runTest {
    bangumi.gate = CompletableDeferred()
    bangumi.answers = mapOf(QUERY to listOf(Candidate("1001", "番剧一")))
    aniList.answers =
      mapOf(
        QUERY to listOf(Candidate("21", "AniList One")),
        SECOND to listOf(Candidate("22", "AniList Two")),
      )
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      events(SearchScreen.Event.Search)
      val partial = awaitState { it.searching && it.results.isNotEmpty() }
      assertEquals(listOf(TrackerId.ANILIST), partial.results.map { it.tracker })

      events(SearchScreen.Event.ChangeQuery(SECOND))
      // The stale answer is released while SECOND is still waiting out its debounce.
      bangumi.gate?.complete(Unit)
      runCurrent()
      advanceTimeBy(DEBOUNCE_MS)
      runCurrent()

      val done = awaitState { it.query == SECOND && it.searched }
      assertEquals(
        "the stale answer wrote nothing during the wait",
        listOf("22"),
        done.results.map { it.remoteId },
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * *No results* waits for the query's own search: a completed empty search for one query leaves
   * the screen without *No results* the moment a newer query is typed — through its whole debounce
   * wait — and the state says searched only again when the newer query's own search has completed.
   */
  @Test
  fun noResultsWaitsForTheQuerysOwnSearch() = runTest {
    bangumi.answers = mapOf("abc" to listOf(Candidate("1001", "Frieren")))
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery("ab"))
      advanceTimeBy(DEBOUNCE_MS)
      runCurrent()
      val empty = awaitState { it.query == "ab" && it.searched }
      assertTrue("ab completed empty, so No results is its own answer", empty.results.isEmpty())

      events(SearchScreen.Event.ChangeQuery("abc"))
      advanceTimeBy(DEBOUNCE_MS - 1)
      runCurrent()
      val waiting = awaitState { it.query == "abc" }
      assertFalse("abc has not run yet, so it cannot be searched", waiting.searched)

      advanceTimeBy(1)
      runCurrent()
      val done = awaitState { it.query == "abc" && it.searched }
      assertEquals(listOf("1001"), done.results.map { it.remoteId })
      assertEquals(listOf("ab", "abc"), bangumi.searches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * Old results survive a restarted search whose predecessor is still in flight: QUERY answered,
   * SECOND's search started and never settled, and retyping QUERY restarts the search — the held
   * rows are the ones on screen when it starts, so they stay on screen through the restart, until
   * the restarted search's first answer replaces them. (A predecessor that settled empty leaves
   * nothing held: aSettledEmptySearchLeavesTheNextSearchNothingToHold.)
   */
  @Test
  fun oldResultsStayThroughARestartedSearchUntilItsFirstAnswer() = runTest {
    bangumi.answers = mapOf(QUERY to listOf(Candidate("1001", "番剧一")))
    aniList.answers = mapOf(QUERY to listOf(Candidate("21", "AniList One")))
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      advanceTimeBy(DEBOUNCE_MS)
      runCurrent()
      val answered = awaitState { it.searched && it.results.isNotEmpty() }
      assertEquals(setOf("1001", "21"), answered.results.map { it.remoteId }.toSet())

      // SECOND's search starts and is held behind gates — still in flight, never settled, so its
      // hold is alive and QUERY's rows are the ones on screen.
      bangumi.gate = CompletableDeferred()
      aniList.gate = CompletableDeferred()
      events(SearchScreen.Event.ChangeQuery(SECOND))
      advanceTimeBy(DEBOUNCE_MS)
      runCurrent()
      awaitState { it.query == SECOND && it.searching }

      // Back to QUERY while SECOND is still out: its restarted search is held behind gates too, so
      // its answers stay out and the screen must still show the held results — not a flash of
      // empty.
      events(SearchScreen.Event.ChangeQuery(QUERY))
      advanceTimeBy(DEBOUNCE_MS)
      runCurrent()
      val restarted = awaitState { it.query == QUERY && it.searching }
      assertTrue(
        "the old results stay visible while the restarted search runs",
        restarted.results.isNotEmpty(),
      )
      assertEquals(setOf("1001", "21"), restarted.results.map { it.remoteId }.toSet())

      bangumi.gate?.complete(Unit)
      aniList.gate?.complete(Unit)
      val again = awaitState { it.query == QUERY && it.searched }
      assertEquals(setOf("1001", "21"), again.results.map { it.remoteId }.toSet())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * The hold ends where the screen's results end: QUERY answered, SECOND completed empty — *No
   * results* replaced the old rows on the screen — and the next search's start holds nothing: no
   * stale answer from two queries back walks on while it runs. THIRD's own answer replaces it whole
   * once it lands.
   */
  @Test
  fun aSettledEmptySearchLeavesTheNextSearchNothingToHold() = runTest {
    bangumi.answers =
      mapOf(
        QUERY to listOf(Candidate("1001", "番剧一")),
        THIRD to listOf(Candidate("3001", "三")),
      )
    aniList.answers = mapOf(QUERY to listOf(Candidate("21", "AniList One")))
    presenter().test {
      val events = awaitItem().eventSink
      events(SearchScreen.Event.ChangeQuery(QUERY))
      advanceTimeBy(DEBOUNCE_MS)
      runCurrent()
      val answered = awaitState { it.searched && it.results.isNotEmpty() }
      assertEquals(setOf("1001", "21"), answered.results.map { it.remoteId }.toSet())

      // SECOND settles and completes with nothing of its own: *No results* is the screen, and the
      // old rows are gone from it.
      events(SearchScreen.Event.ChangeQuery(SECOND))
      advanceTimeBy(DEBOUNCE_MS)
      runCurrent()
      val empty = awaitState { it.query == SECOND && it.searched }
      assertTrue(empty.results.isEmpty())

      // THIRD's search starts held behind gates: while it runs, the screen shows no rows — QUERY's
      // answer from two searches back does not walk back on.
      bangumi.gate = CompletableDeferred()
      aniList.gate = CompletableDeferred()
      events(SearchScreen.Event.ChangeQuery(THIRD))
      advanceTimeBy(DEBOUNCE_MS)
      runCurrent()
      val searching = awaitState { it.query == THIRD && it.searching }
      assertTrue(
        "no stale rows from an older query while THIRD searches",
        searching.results.isEmpty(),
      )
      assertFalse("THIRD has not answered, so it cannot be searched", searching.searched)

      bangumi.gate?.complete(Unit)
      aniList.gate?.complete(Unit)
      val done = awaitState { it.query == THIRD && it.searched }
      assertEquals(listOf("3001"), done.results.map { it.remoteId })
      assertEquals(listOf(QUERY, SECOND, THIRD), bangumi.searches)
      cancelAndIgnoreRemainingEvents()
    }
  }

  private suspend fun CircuitReceiveTurbine<SearchScreen.State>.awaitState(
    predicate: (SearchScreen.State) -> Boolean,
  ): SearchScreen.State {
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

  /**
   * A tracker that answers from memory, records the token every search was handed (the AC-59 proof
   * that a signed-out public search hands the blank token instead of being skipped), and can park
   * one search behind a [gate] until the test opens it.
   */
  private class ScriptedTracker(override val id: TrackerId) : Tracker {
    val tokensSeen = mutableListOf<String>()
    val searches = mutableListOf<String>()
    var answers: Map<String, List<Candidate>> = emptyMap()
    val failures = ArrayDeque<TrackerFailure>()
    var gate: CompletableDeferred<Unit>? = null
    var entry: RemoteEntry? = null

    override suspend fun viewer(token: String): TrackerResult<Viewer> =
      TrackerResult.Ok(Viewer("fake"))

    override suspend fun search(
      token: String,
      kind: Kind,
      query: String,
    ): TrackerResult<List<Candidate>> {
      tokensSeen += token
      searches += query
      gate?.await()
      failures.removeFirstOrNull()?.let {
        return TrackerResult.Failed(it)
      }
      return TrackerResult.Ok(answers[query].orEmpty())
    }

    override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> =
      TrackerResult.Ok(entry)

    override suspend fun write(
      token: String,
      remoteId: String,
      kind: Kind,
      status: Status?,
      progress: Int?,
    ): TrackerResult<Unit> = TrackerResult.Ok(Unit)

    override suspend fun collection(token: String, kind: Kind): TrackerResult<List<RemoteEntry>> =
      TrackerResult.Ok(listOfNotNull(entry))
  }

  private companion object {
    const val QUERY = "test-query"
    const val SECOND = "second-query"
    const val THIRD = "third-query"
    const val COVER = "https://example.invalid/cover.jpg"

    /**
     * The debounce the screen promises (design.md §5.4), restated here so the revert proof reads.
     */
    private const val DEBOUNCE_MS = 400L
  }
}
