package com.azusachino.hako.importer

import android.content.Context
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.model.Viewer
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.settings.FakeCollectionSource
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.io.File
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-50's AniList answer: the offer counted AniList's titles, so accepting it has to bring those in
 * — AniList's own anime and manga lists, one item per entry — and offer Bangumi counterparts the
 * owner confirms, exactly as a Bangumi run offers AniList's (AC-19 to AC-21).
 */
@RunWith(RobolectricTestRunner::class)
class AniListImportTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var tokens: TokenStore
  private lateinit var bangumi: FakeTracker

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    tokens = TokenStore(File(context.filesDir, "tokens-${UUID.randomUUID()}"))
    tokens.save(TrackerId.ANILIST, "anilist-token")
    tokens.save(TrackerId.BANGUMI, "bangumi-token")
    bangumi =
      FakeTracker(
        TrackerId.BANGUMI,
        entry = RemoteEntry("5001", Status.CURRENT, 3, NOW),
        searchResults = LIST_SEARCHES,
      )
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun repository(): HakoRepository =
    newRepository(database, FakeScheduler(), mapOf(TrackerId.BANGUMI to bangumi), tokens)

  private fun job(repository: HakoRepository): ImportJob =
    ImportJob(
      bangumi = FakeCollectionSource(),
      trackers = mapOf(TrackerId.ANILIST to AniListLists(LISTS), TrackerId.BANGUMI to bangumi),
      tokens = tokens,
      repository = repository,
      newId = ids(),
      clock = { NOW },
    )

  /**
   * AC-19 and AC-50: one item per AniList list entry, with that entry's status and progress and an
   * AniList link, and AC-20's Bangumi counterpart chosen by the same best-match rule.
   */
  @Test
  fun anAniListImportReadsAniListsCollectionAndSuggestsBangumi() = runTest {
    val repository = repository()

    val result = job(repository).run(TrackerId.ANILIST)

    assertEquals(listOf("Frieren", "Comic Title"), result.created.map { it.title })
    assertEquals(listOf(Kind.ANIME, Kind.MANGA), result.created.map { it.kind })
    val state = repository.state()
    assertEquals(2, state.items.size)
    val anime = result.created.first { it.kind == Kind.ANIME }
    val manga = result.created.first { it.kind == Kind.MANGA }
    for ((item, remoteId) in listOf(anime to "21", manga to "31")) {
      val stored = state.item(item.itemId)!!
      assertEquals(listOf(TrackerId.ANILIST), stored.links.map { it.tracker })
      assertEquals(remoteId, stored.links.single().remoteId)
      // Rule 9: the link is confirmed from what the list reported, so nothing is owed.
      assertEquals(remoteId, stored.links.single().confirmed?.remoteId)
    }
    assertEquals(Status.CURRENT, state.item(anime.itemId)!!.status)
    assertEquals(12, state.item(anime.itemId)!!.progress)
    assertEquals(4, state.item(manga.itemId)!!.progress)
    // AC-20: the suggestion is the Bangumi counterpart, not another AniList entry.
    assertEquals("5001", anime.suggestion?.remoteId)
    assertTrue(anime.matched)
    assertEquals("6001", manga.suggestion?.remoteId)
    assertTrue(manga.matched)
    // AC-20: the counterpart is searched by the entry's own name, on the other tracker of the pair.
    assertEquals(listOf("Frieren", "Comic Title"), bangumi.searches.map { it.second })
  }

  /** AC-20: confirming an AniList import's suggestion links the Bangumi entry, not another one. */
  @Test
  fun confirmingAnAniListImportsSuggestionLinksBangumi() = runTest {
    val repository = repository()
    val job = job(repository)
    val anime = job.run(TrackerId.ANILIST).created.first { it.kind == Kind.ANIME }

    val linked = job.confirm(listOf(anime.itemId to anime.suggestion!!), TrackerId.BANGUMI)

    assertEquals(1, linked)
    val links = repository.state().item(anime.itemId)!!.links.map { it.tracker }
    assertEquals(listOf(TrackerId.ANILIST, TrackerId.BANGUMI), links)
  }

  /** AC-21: a second AniList run adds nothing, because the list entry is already linked. */
  @Test
  fun anAniListImportTwiceAddsNothing() = runTest {
    val repository = repository()
    job(repository).run(TrackerId.ANILIST)

    val second = job(repository).run(TrackerId.ANILIST)

    assertEquals(emptyList<ImportedItem>(), second.created)
    assertEquals("Everything in AniList is already in hako.", second.message)
    assertEquals(2, repository.state().items.size)
  }

  /** AC-50: without AniList's token the run says so instead of reading a collection. */
  @Test
  fun anAniListImportWithoutItsTokenSaysSo() = runTest {
    tokens.delete(TrackerId.ANILIST)

    val result = job(repository()).run(TrackerId.ANILIST)

    assertEquals("Sign in to AniList before importing.", result.message)
    assertEquals(emptyList<ImportedItem>(), result.created)
  }

  /**
   * AC-50: the AniList screen is the same import over the other collection, and its confirm step
   * links Bangumi — never AniList, which the run already linked.
   */
  @Test
  fun theAniListScreenRunsTheAniListImportAndLinksBangumi() = runTest {
    val repository = repository()

    AniListImportPresenter(FakeNavigator(AniListImportScreen), job(repository)).test {
      val events = awaitItem().eventSink
      val reviewing = awaitState { !it.reading }

      assertEquals(TrackerId.ANILIST, reviewing.source)
      assertEquals(TrackerId.BANGUMI, reviewing.counterpart)
      assertEquals(2, reviewing.created)
      assertEquals(listOf(true, true), reviewing.suggestions.map { it.selected })

      events(ImportScreen.Event.Confirm)
      val confirmed = awaitState { state -> state.message?.startsWith("Linked") == true }

      assertEquals("Linked 2 titles to Bangumi.", confirmed.message)
      val bangumiLinks =
        repository.state().items.count { item ->
          item.links.any { it.tracker == TrackerId.BANGUMI }
        }
      assertEquals(2, bangumiLinks)
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** Reads emitted states until one matches, so a test never depends on emission count. */
  private suspend fun CircuitReceiveTurbine<ImportScreen.State>.awaitState(
    predicate: (ImportScreen.State) -> Boolean,
  ): ImportScreen.State {
    repeat(20) {
      val state = awaitItem()
      if (predicate(state)) return state
    }
    throw AssertionError("No emitted state matched after 20 items")
  }

  private fun ids(): () -> String {
    var next = 0
    return { "item-${next++}" }
  }

  private companion object {
    /** AniList's two lists, one entry each, named the way the tracker names its media. */
    val LISTS: Map<Kind, List<RemoteEntry>> =
      mapOf(
        Kind.ANIME to
          listOf(
            RemoteEntry(
              "21",
              Status.CURRENT,
              12,
              NOW,
              title = "Frieren",
              titles =
                Titles(
                  original = "葬送のフリーレン",
                  romaji = "Sousou no Frieren",
                  english = "Frieren",
                ),
            ),
          ),
        Kind.MANGA to
          listOf(
            RemoteEntry(
              "31",
              Status.PLANNING,
              4,
              NOW,
              title = "Comic Title",
              titles =
                Titles(original = "漫画の題", romaji = "Komikku no Dai", english = "Comic Title"),
            ),
          ),
      )

    /** Bangumi's answers to those names, matched by the names both trackers report. */
    val LIST_SEARCHES: Map<String, List<Candidate>> =
      mapOf(
        "Frieren" to
          listOf(
            Candidate(
              "5001",
              "葬送的芙莉莲",
              alternateTitle = "Sousou no Frieren",
              titles = Titles(original = "Sousou no Frieren", localized = "葬送的芙莉莲"),
            ),
          ),
        "Comic Title" to
          listOf(
            Candidate(
              "6001",
              "漫画标题",
              alternateTitle = "Comic Title",
              titles = Titles(original = "Comic Title", localized = "漫画标题"),
            ),
          ),
      )
  }
}

/**
 * AniList's collection, answered from memory per kind, so an AniList run needs no network. The
 * write and search paths answer nothing: the run reads the two lists and searches the other
 * tracker.
 */
private class AniListLists(private val lists: Map<Kind, List<RemoteEntry>>) : Tracker {
  override val id: TrackerId = TrackerId.ANILIST

  override suspend fun viewer(token: String): TrackerResult<Viewer> =
    TrackerResult.Ok(Viewer("test-owner"))

  override suspend fun search(
    token: String,
    kind: Kind,
    query: String,
  ): TrackerResult<List<Candidate>> = TrackerResult.Ok(emptyList())

  override suspend fun read(token: String, remoteId: String): TrackerResult<RemoteEntry?> =
    TrackerResult.Ok(lists.values.flatten().firstOrNull { it.remoteId == remoteId })

  override suspend fun write(
    token: String,
    remoteId: String,
    kind: Kind,
    status: Status?,
    progress: Int?,
  ): TrackerResult<Unit> = TrackerResult.Ok(Unit)

  override suspend fun collection(
    token: String,
    kind: Kind,
  ): TrackerResult<List<RemoteEntry>> = TrackerResult.Ok(lists[kind].orEmpty())
}
