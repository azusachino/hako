package com.azusachino.hako.importer

import android.content.Context
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.NOW
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import com.azusachino.hako.trackers.Collected
import com.slack.circuit.test.CircuitReceiveTurbine
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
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
 * AC-19 to AC-21 from the import's side: what one run creates and with which kind, what a second
 * run does to a collection the owner has since advanced locally, that nothing links to AniList
 * before the owner confirms, that only the confirmed picks link, and that a 429 on a search is
 * waited out rather than ending the import.
 */
@RunWith(RobolectricTestRunner::class)
class ImportPresenterTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var tokens: TokenStore
  private lateinit var aniList: FakeTracker
  private val source = FakeImportSource()

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    tokens = TokenStore(File(context.filesDir, "tokens-${UUID.randomUUID()}"))
    tokens.save(TrackerId.BANGUMI, "bangumi-token")
    tokens.save(TrackerId.ANILIST, "anilist-token")
    aniList = FakeTracker(TrackerId.ANILIST, searchResults = FakeImportSource.SEARCHES)
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun repository(): HakoRepository =
    newRepository(database, FakeScheduler(), mapOf(TrackerId.ANILIST to aniList), tokens)

  private fun job(
    repository: HakoRepository,
    waits: MutableList<Duration> = mutableListOf(),
  ): ImportJob =
    ImportJob(
      bangumi = source,
      trackers = mapOf(TrackerId.ANILIST to aniList),
      tokens = tokens,
      repository = repository,
      sleep = { waits += it },
      newId = ids(),
      clock = { NOW },
    )

  /** AC-19: one item per entry, with its status, its progress and its kind from the platform. */
  @Test
  fun anImportCreatesOneItemPerEntryWithItsKindStatusAndProgress() = runTest {
    val repository = repository()

    val result = job(repository).run()

    assertEquals(4, result.created.size)
    assertNull(result.message)
    val state = repository.state()
    assertEquals(4, state.items.size)
    assertEquals(setOf(Kind.ANIME, Kind.MANGA, Kind.BOOK), state.items.map { it.kind }.toSet())
    val anime = state.items.first { it.kind == Kind.ANIME && it.progress == 12 }
    assertEquals(Status.CURRENT, anime.status)
    assertEquals(12, anime.progress)
    assertEquals(listOf(TrackerId.BANGUMI), anime.links.map { it.tracker })
    assertEquals("5001", anime.links.single().remoteId)
    // AC-19's rule, from the platform: 漫画 became a manga, 小说 a book.
    assertEquals(3, state.items.single { it.kind == Kind.MANGA }.progress)
    assertEquals(Status.COMPLETED, state.items.single { it.kind == Kind.BOOK }.status)
    // A Bangumi book's progress is a chapter count, so a hako book starts at zero.
    assertEquals(0, state.items.single { it.kind == Kind.BOOK }.progress)
    assertEquals(
      mapOf(
        "item-0" to "葬送的芙莉莲",
        "item-1" to "星际牛仔",
        "item-2" to "漫画标题",
        "item-3" to "小说标题",
      ),
      repository.library().first().let { library ->
        library.items.associate { it.id to library.title(it.id) }
      },
    )
  }

  /** AC-21: a second run adds nothing, and a local +1 survives it. */
  @Test
  fun importingTwiceKeepsTheCountAndTheLocalAdvance() = runTest {
    val repository = repository()
    job(repository).run()
    val first = repository.state()
    assertEquals(4, first.items.size)

    val anime = first.items.first { it.kind == Kind.ANIME && it.progress == 12 }
    assertEquals(13, repository.increment(anime.id).item(anime.id)!!.progress)

    val second = job(repository).run()

    assertEquals(emptyList<ImportedItem>(), second.created)
    assertEquals("Everything in Bangumi is already in hako.", second.message)
    val after = repository.state()
    assertEquals(4, after.items.size)
    assertEquals(13, after.item(anime.id)!!.progress)
    assertEquals(2, source.collectedReads)
  }

  /**
   * AC-20 and AC-36: the presenter offers one candidate per imported anime or manga, ticks the ones
   * the import matched and leaves an unmatched row unticked, and links none of them yet.
   */
  @Test
  fun noAniListLinkExistsBeforeTheOwnerConfirms() = runTest {
    val repository = repository()

    ImportPresenter(FakeNavigator(ImportScreen), job(repository)).test {
      awaitItem().eventSink
      val reviewing = awaitState { !it.reading }

      assertEquals(4, reviewing.created)
      assertEquals(3, reviewing.suggestions.size)
      // Frieren and Cowboy Bebop matched by name; the manga's answer shares no name with it.
      assertEquals(listOf(true, true, false), reviewing.suggestions.map { it.selected })
      assertEquals(
        listOf(
          "https://anilist.test/21.jpg",
          "https://anilist.test/23.jpg",
          "https://anilist.test/22.jpg",
        ),
        reviewing.suggestions.map { it.coverUrl },
      )
      assertTrue(
        repository.state().items.none { item ->
          item.links.any { it.tracker == TrackerId.ANILIST }
        },
      )
      cancelAndIgnoreRemainingEvents()
    }
  }

  /**
   * AC-36: the import's suggestion is the best match among AniList's answers, not whatever came
   * first, and an entry nothing matches keeps its first answer unselected.
   */
  @Test
  fun anImportsSuggestionIsTheBestMatchAmongTheAnswers() = runTest {
    aniList.searchResults =
      mapOf(
        "Cowboy Bebop" to
          listOf(
            Candidate("90", "Unrelated Show"),
            Candidate(
              "23",
              "COWBOY　BEBOP",
              coverUrl = "https://anilist.test/23.jpg",
              titles = Titles(romaji = "COWBOY BEBOP"),
            ),
          ),
        "Comic Title" to listOf(Candidate("22", "Something Else")),
      )

    val result = job(repository()).run()

    val bebop = result.created.single { it.title == "星际牛仔" }
    assertEquals("23", bebop.suggestion?.remoteId)
    assertTrue(bebop.matched)
    val comic = result.created.single { it.title == "漫画标题" }
    assertEquals("22", comic.suggestion?.remoteId)
    assertFalse(comic.matched)
    // A book gets no suggestion at all (AC-20).
    assertNull(result.created.single { it.kind == Kind.BOOK }.suggestion)
  }

  /** AC-20: confirming two of the three suggestions creates exactly two AniList links. */
  @Test
  fun confirmingTwoOfThreeLinksExactlyTwo() = runTest {
    val repository = repository()

    ImportPresenter(FakeNavigator(ImportScreen), job(repository)).test {
      val events = awaitItem().eventSink
      val rows = awaitState { !it.reading }.suggestions
      assertEquals(3, rows.size)

      events(ImportScreen.Event.SelectNone)
      events(ImportScreen.Event.Toggle(rows[0].itemId))
      events(ImportScreen.Event.Toggle(rows[2].itemId))
      awaitState { state -> state.suggestions.none { it.selected } }
      events(ImportScreen.Event.Confirm)

      val confirmed = awaitState { state -> state.message?.startsWith("Linked") == true }

      assertEquals("Linked 2 titles to AniList.", confirmed.message)
      assertEquals(2, repository.aniListLinks())
      cancelAndIgnoreRemainingEvents()
    }
  }

  /** A 429 on one search is waited out, and the import carries on with the rest (rule 10). */
  @Test
  fun aRateLimitedSuggestionIsWaitedOutAndTheImportContinues() = runTest {
    val repository = repository()
    aniList.searchFailures.addLast(TrackerFailure.RateLimited(60.seconds))
    val waits = mutableListOf<Duration>()

    val result = job(repository, waits).run()

    assertEquals(listOf<Duration>(60.seconds), waits)
    assertEquals(4, result.created.size)
    assertEquals(3, result.created.count { it.suggestion != null })
    // The rate-limited query is asked twice: once refused, once after the wait.
    assertEquals(4, aniList.searches.size)
  }

  /** AC-19: with no Bangumi token the run says so instead of reading a collection. */
  @Test
  fun anImportWithoutABangumiTokenSaysSo() = runTest {
    tokens.delete(TrackerId.BANGUMI)

    val result = job(repository()).run()

    assertEquals("Sign in to Bangumi before importing.", result.message)
    assertEquals(emptyList<ImportedItem>(), result.created)
    assertEquals(0, source.collectedReads)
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
}

private suspend fun HakoRepository.aniListLinks(): Int =
  state().items.count { item -> item.links.any { it.tracker == TrackerId.ANILIST } }

/**
 * AC-19's read, answered from memory: Bangumi's collection with each entry's names and wiki type,
 * and the platform the manga-or-book rule reads.
 */
private class FakeImportSource : ImportSource {
  var collectedReads = 0
    private set

  override suspend fun collected(token: String): TrackerResult<List<Collected>> {
    collectedReads++
    return TrackerResult.Ok(COLLECTION)
  }

  override suspend fun platform(token: String, remoteId: String): TrackerResult<String> =
    PLATFORMS[remoteId]?.let { TrackerResult.Ok(it) }
      ?: TrackerResult.Failed(TrackerFailure.Transient)

  companion object {
    val COLLECTION: List<Collected> =
      listOf(
        Collected(
          entry = RemoteEntry("5001", Status.CURRENT, 12, Instant.parse("2026-01-03T00:00:00Z")),
          name = "Sousou no Frieren",
          nameCn = "葬送的芙莉莲",
          subjectType = 2,
        ),
        Collected(
          entry = RemoteEntry("5003", Status.PLANNING, 0, Instant.parse("2026-01-07T00:00:00Z")),
          name = "Cowboy Bebop",
          nameCn = "星际牛仔",
          subjectType = 2,
        ),
        Collected(
          entry = RemoteEntry("6001", Status.PLANNING, 3, Instant.parse("2026-01-04T00:00:00Z")),
          name = "Comic Title",
          nameCn = "漫画标题",
          subjectType = 1,
        ),
        Collected(
          entry = RemoteEntry("6002", Status.COMPLETED, 30, Instant.parse("2026-01-05T00:00:00Z")),
          name = "Novel Title",
          nameCn = "小说标题",
          subjectType = 1,
        ),
      )

    val PLATFORMS: Map<String, String> = mapOf("6001" to "漫画", "6002" to "小说")

    /**
     * AC-20 and AC-26: AniList's answers, one per Bangumi entry's original name, matched by the
     * names both sides report.
     */
    val SEARCHES: Map<String, List<Candidate>> =
      mapOf(
        "Sousou no Frieren" to
          listOf(
            Candidate(
              "21",
              "Frieren",
              coverUrl = "https://anilist.test/21.jpg",
              titles = Titles(romaji = "Sousou no Frieren"),
            ),
          ),
        "Cowboy Bebop" to
          listOf(
            Candidate(
              "23",
              "Cowboy Bebop",
              coverUrl = "https://anilist.test/23.jpg",
              titles = Titles(original = "Cowboy Bebop"),
            ),
          ),
        "Comic Title" to
          listOf(
            Candidate(
              "22",
              "A Different Comic",
              coverUrl = "https://anilist.test/22.jpg",
              titles = Titles(romaji = "Kotonaru Komikku"),
            ),
          ),
      )
  }
}
