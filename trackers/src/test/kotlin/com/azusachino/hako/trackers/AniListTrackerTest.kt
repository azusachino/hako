package com.azusachino.hako.trackers

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.CandidateFacts
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Relation
import com.azusachino.hako.core.model.ReleaseDate
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.model.Viewer
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every operation against AniList's GraphQL API, on a `MockEngine`: the request it sends and the
 * result it maps back. The expected queries are written from the schema and the official docs
 * (`https://docs.anilist.co`), not recorded from a real account.
 */
class AniListTrackerTest {
  @Test
  fun viewerAsksForTheAccountBehindTheToken() {
    val fake = FakeAniList(Reply.Http(HttpStatusCode.OK, fixtureAniList("viewer.json")))
    val result = runBlocking { fake.tracker.viewer(TOKEN) }

    assertEquals(TrackerResult.Ok(Viewer("TestViewer")), result)
    assertRequest(fake.requests.single(), VIEWER_QUERY, "{}")
  }

  @Test
  fun viewerMapsEveryFailure() {
    anilistFailures.forEach { (reply, expected) ->
      val fake = FakeAniList(reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.viewer(TOKEN) },
      )
      assertRequest(fake.requests.single(), VIEWER_QUERY, "{}")
    }
  }

  @Test
  fun searchAsksForMediaOfTheKindAndCarriesTheCoverAndEveryTitle() {
    val fake = FakeAniList(Reply.Http(HttpStatusCode.OK, fixtureAniList("search-anime.json")))
    val result = runBlocking { fake.tracker.search(TOKEN, Kind.ANIME, "frieren") }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          Candidate(
            "21",
            "Frieren: Beyond Journey's End",
            "葬送のフリーレン",
            // `coverImage`: `extraLarge` is the size the app shows (AC-26).
            coverUrl = FRIEREN_COVER_XL,
            titles =
              Titles(
                original = "葬送のフリーレン",
                romaji = "Sousou no Frieren",
                english = "Frieren: Beyond Journey's End",
              ),
            format = "TV",
          ),
          Candidate(
            "22",
            "Mushishi",
            "蟲師",
            // No `extraLarge` sent, so the documented `large` fallback answers (MediaCoverImage).
            coverUrl = MUSHISHI_COVER_LARGE,
            titles = Titles(original = "蟲師", romaji = "Mushishi"),
            format = "TV",
          ),
        ),
      ),
      result,
    )
    assertRequest(
      fake.requests.single(),
      SEARCH_QUERY,
      """{"search": "frieren", "type": "ANIME"}""",
    )
  }

  /** The brief's candidate data: an anime's `episodes` is the item's `total`. */
  @Test
  fun searchCarriesAnAnimesEpisodeCount() {
    val fake =
      FakeAniList(Reply.Http(HttpStatusCode.OK, fixtureAniList("search-anime-episodes.json")))
    val result = runBlocking { fake.tracker.search(TOKEN, Kind.ANIME, "frieren") }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          Candidate(
            "21",
            "Frieren: Beyond Journey's End",
            "葬送のフリーレン",
            total = 28,
            coverUrl = null,
            titles =
              Titles(
                original = "葬送のフリーレン",
                romaji = "Sousou no Frieren",
                english = "Frieren: Beyond Journey's End",
              ),
            format = "TV",
            year = 2023,
          ),
        ),
      ),
      result,
    )
  }

  /** A manga query covers light novels too: AniList's `NOVEL` format is still `type: MANGA`. */
  @Test
  fun searchOfMangaCarriesLightNovels() {
    val fake = FakeAniList(Reply.Http(HttpStatusCode.OK, fixtureAniList("search-manga.json")))
    val result = runBlocking { fake.tracker.search(TOKEN, Kind.MANGA, "kino") }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          Candidate(
            "31",
            "Kino's Journey",
            "キノの旅",
            titles = Titles(original = "キノの旅", romaji = "Kino no Tabi", english = "Kino's Journey"),
            // `NOVEL` reads as what it is: the type alone would call it a manga.
            format = "Light novel",
            year = 2000,
          ),
          Candidate(
            "32",
            "Yotsuba to!",
            "よつばと!",
            titles = Titles(original = "よつばと!", romaji = "Yotsuba to!"),
          ),
        ),
      ),
      result,
    )
    assertRequest(fake.requests.single(), SEARCH_QUERY, """{"search": "kino", "type": "MANGA"}""")
  }

  /** AniList has no books (its `MediaType` is `ANIME` and `MANGA`), so a book search is empty. */
  @Test
  fun searchOfABookAsksNothing() {
    val fake = FakeAniList()

    assertEquals(
      TrackerResult.Ok(emptyList<Candidate>()),
      runBlocking { fake.tracker.search(TOKEN, Kind.BOOK, "dune") },
    )
    assertTrue(fake.requests.isEmpty())
  }

  /**
   * AC-59: signed out, the public search still runs — with no `Authorization` header on the wire at
   * all (the docs answer public anime and manga data without authentication,
   * <https://docs.anilist.co/guide/auth/>) — and its results parse as they do signed in.
   */
  @Test
  fun searchSignedOutSendsNoAuthorizationHeaderAndStillParses() {
    val fake = FakeAniList(Reply.Http(HttpStatusCode.OK, fixtureAniList("search-anime.json")))
    val result = runBlocking { fake.tracker.search(BLANK_TOKEN, Kind.ANIME, "frieren") }

    assertEquals(2, ok(result).size)
    assertEquals("Frieren: Beyond Journey's End", ok(result).first().title)
    val request = fake.requests.single()
    assertEquals(null, request.authorization)
    assertEquals("hako-android/0.1.0", request.userAgent)
  }

  /**
   * AC-59: AniList has no `facts` or `related` endpoint of its own — [Tracker.facts] and
   * [Tracker.related] answer their defaults — so signed out they simply ask for nothing.
   */
  @Test
  fun factsAndRelatedSignedOutAnswerWithoutARequest() {
    val fake = FakeAniList()

    assertEquals(
      TrackerResult.Ok(CandidateFacts()),
      runBlocking { fake.tracker.facts(BLANK_TOKEN, "21") },
    )
    assertEquals(
      TrackerResult.Ok(emptyList<Relation>()),
      runBlocking { fake.tracker.related(BLANK_TOKEN, "21") },
    )
    assertTrue(fake.requests.isEmpty())
  }

  @Test
  fun searchMapsEveryFailure() {
    anilistFailures.forEach { (reply, expected) ->
      val fake = FakeAniList(reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.search(TOKEN, Kind.ANIME, "frieren") },
      )
      assertRequest(
        fake.requests.single(),
        SEARCH_QUERY,
        """{"search": "frieren", "type": "ANIME"}""",
      )
    }
  }

  /**
   * design.md §5.3, §14 slice 4: trending asks `Page(page:, perPage:)` for anime in AniList's own
   * `TRENDING_DESC` order with adult media excluded, unauthenticated — no `Authorization` header on
   * the wire at all (the docs answer public anime data without authentication,
   * <https://docs.anilist.co/guide/auth/>) — and maps each media exactly as a search result is
   * mapped: the widest cover, every name, the episode count where AniList keeps one.
   */
  @Test
  fun trendingAsksAnisListTrendingUnauthenticatedAndMapsLikeSearch() {
    val fake = FakeAniList(Reply.Http(HttpStatusCode.OK, fixtureAniList("trending-anime.json")))
    val result = runBlocking { fake.tracker.trending(page = 1, perPage = 24) }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          Candidate(
            "21",
            "Frieren: Beyond Journey's End",
            "葬送のフリーレン",
            total = 28,
            coverUrl = FRIEREN_COVER_XL,
            titles =
              Titles(
                original = "葬送のフリーレン",
                romaji = "Sousou no Frieren",
                english = "Frieren: Beyond Journey's End",
              ),
          ),
          Candidate(
            "22",
            "Mushishi",
            alternateTitle = null,
            coverUrl = MUSHISHI_COVER_LARGE,
            // No `extraLarge` sent, so the documented `large` fallback answers; a blank native
            // name is absent, and the romaji one is what the row headlines.
            titles = Titles(romaji = "Mushishi"),
          ),
        ),
      ),
      result,
    )
    val request = fake.requests.single()
    assertEquals(null, request.authorization)
    assertEquals("hako-android/0.1.0", request.userAgent)
    assertTrendingRequest(request, """{"page": 1, "perPage": 24}""")
  }

  /**
   * AC-91: a seasonal browse sends AniList's `MediaSeason` and year as `season:`/`seasonYear:`
   * arguments on `media(type: ANIME, ...)`.
   */
  @Test
  fun trendingWithASeasonAsksSeasonAndYear() {
    val fake = FakeAniList(Reply.Http(HttpStatusCode.OK, fixtureAniList("trending-anime.json")))
    val result = runBlocking {
      fake.tracker.trending(page = 1, perPage = 24, season = "FALL", seasonYear = 2026)
    }

    assertTrue(result is TrackerResult.Ok)
    val request = fake.requests.single()
    assertEquals(
      TRENDING_SEASON_QUERY.normalized(),
      Json.parseToJsonElement(request.body)
        .jsonObject
        .getValue("query")
        .jsonPrimitive
        .content
        .normalized(),
    )
    assertEquals(
      json("""{"page": 1, "perPage": 24, "season": "FALL", "seasonYear": 2026}"""),
      Json.parseToJsonElement(request.body).jsonObject.getValue("variables"),
    )
  }

  /** AC-91: a whole year sends `seasonYear` alone, with no `season` argument or variable. */
  @Test
  fun trendingWithAWholeYearAsksSeasonYearAlone() {
    val fake =
      FakeAniList(Reply.Http(HttpStatusCode.OK, fixtureAniList("trending-anime-empty.json")))
    val result = runBlocking { fake.tracker.trending(page = 1, perPage = 24, seasonYear = 2026) }

    assertEquals(TrackerResult.Ok(emptyList<Candidate>()), result)
    val request = fake.requests.single()
    assertEquals(
      TRENDING_YEAR_QUERY.normalized(),
      Json.parseToJsonElement(request.body)
        .jsonObject
        .getValue("query")
        .jsonPrimitive
        .content
        .normalized(),
    )
    assertEquals(
      json("""{"page": 1, "perPage": 24, "seasonYear": 2026}"""),
      Json.parseToJsonElement(request.body).jsonObject.getValue("variables"),
    )
  }

  /** AC-91: an undated work still maps — `startDate: null` reads as no year, not a failure. */
  @Test
  fun trendingKeepsAWorkWithNoStartDate() {
    val body =
      """{"data": {"Page": {"media": [{"id": 3001, "title": {"romaji": "Undated", "english": null, "native": ""}, "coverImage": {"extraLarge": null, "large": null}, "episodes": null, "startDate": null}]}}}"""
    val fake = FakeAniList(Reply.Http(HttpStatusCode.OK, body))

    assertEquals(
      TrackerResult.Ok(
        listOf(
          Candidate(
            "3001",
            "Undated",
            alternateTitle = null,
            titles = Titles(romaji = "Undated"),
            year = null,
          ),
        ),
      ),
      runBlocking {
        fake.tracker.trending(page = 1, perPage = 24, season = "WINTER", seasonYear = 2026)
      },
    )
  }

  /** An empty trending page is an empty answer, the grid's end-of-pages sign — not a failure. */
  @Test
  fun trendingOfAnEmptyPageIsEmpty() {
    val fake =
      FakeAniList(Reply.Http(HttpStatusCode.OK, fixtureAniList("trending-anime-empty.json")))

    assertEquals(
      TrackerResult.Ok(emptyList<Candidate>()),
      runBlocking { fake.tracker.trending(page = 2, perPage = 24) },
    )
    assertTrendingRequest(fake.requests.single(), """{"page": 2, "perPage": 24}""")
  }

  @Test
  fun trendingMapsEveryFailure() {
    anilistFailures.forEach { (reply, expected) ->
      val fake = FakeAniList(reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.trending(page = 1, perPage = 24) },
      )
      assertTrendingRequest(fake.requests.single(), """{"page": 1, "perPage": 24}""")
    }
  }

  /**
   * The owner's rate limit (phone review 2026-12-20): a trending ask AniList answers 429 with
   * `Retry-After: 32` surfaces the asked wait as [TrackerFailure.RateLimited]'s seconds, so the
   * Explore screen can count them down and retry when they elapse
   * (<https://docs.anilist.co/guide/rate-limiting>).
   */
  @Test
  fun trendingSurfacesARateLimitRetryAfterSeconds() {
    val fake =
      FakeAniList(
        Reply.Http(
          HttpStatusCode.TooManyRequests,
          headers = headersOf(HttpHeaders.RetryAfter, "32"),
        ),
      )

    assertEquals(
      TrackerResult.Failed(TrackerFailure.RateLimited(32.seconds)),
      runBlocking { fake.tracker.trending(page = 1, perPage = 24) },
    )
    assertTrendingRequest(fake.requests.single(), """{"page": 1, "perPage": 24}""")
  }

  @Test
  fun readAsksTheViewersOwnEntryByMediaId() {
    val fake =
      FakeAniList(
        Reply.Http(HttpStatusCode.OK, fixtureAniList("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureAniList("entry.json")),
      )
    val result = runBlocking { fake.tracker.read(TOKEN, "21") }

    assertEquals(
      TrackerResult.Ok(
        RemoteEntry(
          remoteId = "21",
          status = Status.CURRENT,
          progress = 5,
          updatedAt = Instant.ofEpochSecond(1767225600),
          // `Media.title`: English first, which is what the row shows; AC-26's names beside it.
          title = "Frieren: Beyond Journey's End",
          coverUrl = FRIEREN_COVER_XL,
          titles =
            Titles(
              original = "葬送のフリーレン",
              romaji = "Sousou no Frieren",
              english = "Frieren: Beyond Journey's End",
            ),
          // Rule 14's guard 4: the entry carries the media's own episode count (AC-68).
          total = 28,
        ),
      ),
      result,
    )
    assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
    assertRequest(fake.requests[1], ENTRY_QUERY, """{"userId": 1234, "mediaId": 21}""")
  }

  @Test
  fun readAsksTheViewerOncePerToken() {
    val fake =
      FakeAniList(
        Reply.Http(HttpStatusCode.OK, fixtureAniList("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureAniList("entry.json")),
        Reply.Http(HttpStatusCode.OK, fixtureAniList("entry.json")),
      )
    runBlocking {
      fake.tracker.read(TOKEN, "21")
      fake.tracker.read(TOKEN, "21")
    }

    assertEquals(3, fake.requests.size)
    assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
    assertEquals(1, fake.requests.count { it.body.contains("Viewer") })
    assertRequest(fake.requests[1], ENTRY_QUERY, """{"userId": 1234, "mediaId": 21}""")
    assertRequest(fake.requests[2], ENTRY_QUERY, """{"userId": 1234, "mediaId": 21}""")
  }

  /** Rule 11: an entry the viewer does not have is `Ok(null)`, not a failure. */
  @Test
  fun readOfAnUnlistedMediaIsMissing() {
    val fake =
      FakeAniList(
        Reply.Http(HttpStatusCode.OK, fixtureAniList("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureAniList("entry-missing.json")),
      )

    assertEquals(TrackerResult.Ok(null), runBlocking { fake.tracker.read(TOKEN, "21") })
    assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
    assertRequest(fake.requests[1], ENTRY_QUERY, """{"userId": 1234, "mediaId": 21}""")
  }

  /**
   * Measured against the live endpoint: a media the account has no entry for answers `404` with
   * `{"message":"Not Found."}` and `data.MediaList: null`, not a `200` with a null entry.
   */
  @Test
  fun readOfAMediaWithNoEntryIsMissingEvenWhenAniListSays404() {
    val fake =
      FakeAniList(
        Reply.Http(HttpStatusCode.OK, fixtureAniList("viewer.json")),
        Reply.Http(HttpStatusCode.NotFound, fixtureAniList("error-not-found.json")),
      )

    assertEquals(TrackerResult.Ok(null), runBlocking { fake.tracker.read(TOKEN, "21") })
    assertRequest(fake.requests[1], ENTRY_QUERY, """{"userId": 1234, "mediaId": 21}""")
  }

  /**
   * AniList answers only the fields a query names, and [AniListMedia] cannot be read without its
   * `id`. The fixtures carry one either way, so the queries are what this checks.
   */
  @Test
  fun everyEntryQueryAsksForTheMediaIdItsAnswerIsReadWith() {
    val fake =
      FakeAniList(
        Reply.Http(HttpStatusCode.OK, fixtureAniList("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureAniList("entry-repeating.json")),
        Reply.Http(HttpStatusCode.OK, """{"data":{"MediaListCollection":{"lists":[]}}}"""),
      )
    runBlocking {
      fake.tracker.read(TOKEN, "22")
      fake.tracker.collection(TOKEN, Kind.ANIME)
    }

    val queries = fake.requests.drop(1).map { it.body.replace("\\n", " ").normalized() }
    assertEquals(2, queries.size)
    queries.forEach { assertTrue(it, it.contains("media { id ")) }
  }

  /** `docs/spec.md`: AniList's `REPEATING` reads as `current`, through the core mapping. */
  @Test
  fun readReadsRepeatingAsCurrent() {
    val fake =
      FakeAniList(
        Reply.Http(HttpStatusCode.OK, fixtureAniList("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureAniList("entry-repeating.json")),
      )
    val result = runBlocking { fake.tracker.read(TOKEN, "22") }

    assertEquals(
      TrackerResult.Ok(
        RemoteEntry(
          "22",
          Status.CURRENT,
          9,
          Instant.ofEpochSecond(1767225600),
          title = "Kimetsu no Yaiba",
          titles = Titles(original = "鬼滅の刃", romaji = "Kimetsu no Yaiba"),
        ),
      ),
      result,
    )
    assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
    assertRequest(fake.requests[1], ENTRY_QUERY, """{"userId": 1234, "mediaId": 22}""")
  }

  @Test
  fun readMapsEveryFailure() {
    anilistFailures.forEach { (reply, expected) ->
      val fake = FakeAniList(Reply.Http(HttpStatusCode.OK, fixtureAniList("viewer.json")), reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.read(TOKEN, "21") },
      )
      assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
      assertRequest(fake.requests[1], ENTRY_QUERY, """{"userId": 1234, "mediaId": 21}""")
    }
  }

  /** AniList ids are integers; anything else is a rejected request, never a crash. */
  @Test
  fun readRefusesAnIdThatIsNotANumberWithoutARequest() {
    val fake = FakeAniList()

    val result = runBlocking { fake.tracker.read(TOKEN, "not-a-number") }

    assertEquals(TrackerFailure.Rejected::class.java, result.failureOrNull()?.javaClass)
    assertTrue(fake.requests.isEmpty())
  }

  @Test
  fun writeSendsTheStatusAndAnAnimesEpisodeProgress() {
    val fake = FakeAniList(Reply.Http(HttpStatusCode.OK, fixtureAniList("save.json")))
    val result = runBlocking { fake.tracker.write(TOKEN, "21", Kind.ANIME, Status.CURRENT, 3) }

    assertEquals(TrackerResult.Ok(Unit), result)
    assertRequest(
      fake.requests.single(),
      SAVE_MUTATION,
      """{"mediaId": 21, "status": "CURRENT", "progress": 3}""",
    )
  }

  /**
   * A manga's chapters travel in the same `progress` field; a status it was not given is not sent.
   */
  @Test
  fun writeSendsAMangasChaptersWithoutAStatus() {
    val fake = FakeAniList(Reply.Http(HttpStatusCode.OK, fixtureAniList("save.json")))
    val result = runBlocking { fake.tracker.write(TOKEN, "31", Kind.MANGA, null, 7) }

    assertEquals(TrackerResult.Ok(Unit), result)
    assertRequest(fake.requests.single(), SAVE_MUTATION, """{"mediaId": 31, "progress": 7}""")
  }

  @Test
  fun writeSendsOnlyTheStatusWhenNoProgressIsOwed() {
    val fake = FakeAniList(Reply.Http(HttpStatusCode.OK, fixtureAniList("save.json")))
    val result = runBlocking { fake.tracker.write(TOKEN, "21", Kind.ANIME, Status.PAUSED, null) }

    assertEquals(TrackerResult.Ok(Unit), result)
    assertRequest(fake.requests.single(), SAVE_MUTATION, """{"mediaId": 21, "status": "PAUSED"}""")
  }

  @Test
  fun writeOfNothingIsNotARequest() {
    val fake = FakeAniList()

    val result = runBlocking { fake.tracker.write(TOKEN, "21", Kind.ANIME, null, null) }

    assertEquals(TrackerResult.Ok(Unit), result)
    assertTrue(fake.requests.isEmpty())
  }

  /** `docs/intent.md`'s tracker table: AniList has anime and manga only, so a book is refused. */
  @Test
  fun writeRefusesABookWithoutARequest() {
    val fake = FakeAniList()

    val thrown =
      assertThrows(IllegalArgumentException::class.java) {
        runBlocking { fake.tracker.write(TOKEN, "31", Kind.BOOK, Status.CURRENT, 40) }
      }

    assertTrue(thrown.message.orEmpty().contains("no books"))
    assertTrue(fake.requests.isEmpty())
  }

  @Test
  fun writeMapsEveryFailure() {
    anilistFailures.forEach { (reply, expected) ->
      val fake = FakeAniList(reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.write(TOKEN, "21", Kind.ANIME, Status.CURRENT, 3) },
      )
      assertRequest(
        fake.requests.single(),
        SAVE_MUTATION,
        """{"mediaId": 21, "status": "CURRENT", "progress": 3}""",
      )
    }
  }

  /** A write AniList did not confirm is a failure, never a silent success. */
  @Test
  fun writeWithoutASavedEntryIsRetried() {
    val fake = FakeAniList(Reply.Http(HttpStatusCode.OK, fixtureAniList("save-missing.json")))

    assertEquals(
      TrackerResult.Failed(TrackerFailure.BadAnswer(200)),
      runBlocking { fake.tracker.write(TOKEN, "21", Kind.ANIME, Status.CURRENT, 3) },
    )
    assertRequest(
      fake.requests.single(),
      SAVE_MUTATION,
      """{"mediaId": 21, "status": "CURRENT", "progress": 3}""",
    )
  }

  @Test
  fun collectionFlattensEveryListAndKeepsOneEntryPerMedia() {
    val fake =
      FakeAniList(
        Reply.Http(HttpStatusCode.OK, fixtureAniList("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureAniList("collection.json")),
      )
    val result = runBlocking { fake.tracker.collection(TOKEN, Kind.MANGA) }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          RemoteEntry(
            "31",
            Status.CURRENT,
            4,
            Instant.ofEpochSecond(1767225600),
            title = "Boku no Hero Academia",
            coverUrl = MHA_COVER_XL,
            titles =
              Titles(
                original = "僕のヒーローアカデミア",
                romaji = "Boku no Hero Academia",
              ),
            // Rule 14's guard 4: a manga's chapter count travels with the entry (AC-68).
            total = 24,
          ),
          RemoteEntry(
            "32",
            Status.COMPLETED,
            102,
            Instant.ofEpochSecond(1767140000),
            title = "Yotsuba&!",
            coverUrl = YOTSUBA_COVER_XL,
            titles = Titles(original = "よつばと!", romaji = "Yotsuba&!"),
            // No chapter count kept, so the volumes are what the entry carries.
            total = 16,
          ),
        ),
      ),
      result,
    )
    assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
    assertRequest(fake.requests[1], COLLECTION_QUERY, """{"userId": 1234, "type": "MANGA"}""")
  }

  /**
   * AC-26 is display data: an entry AniList sends with no `media`, hence no cover and no title,
   * still parses and is still returned — with a null cover and every title absent.
   */
  @Test
  fun collectionEntryWithoutAMediaStillReturnsTheEntry() {
    val fake =
      FakeAniList(
        Reply.Http(HttpStatusCode.OK, fixtureAniList("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureAniList("collection-no-media.json")),
      )
    val result = runBlocking { fake.tracker.collection(TOKEN, Kind.ANIME) }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          RemoteEntry(
            "41",
            Status.CURRENT,
            2,
            Instant.ofEpochSecond(1767225600),
            title = null,
            coverUrl = null,
            titles = Titles(),
          ),
        ),
      ),
      result,
    )
    assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
    assertRequest(fake.requests[1], COLLECTION_QUERY, """{"userId": 1234, "type": "ANIME"}""")
  }

  @Test
  fun collectionMapsEveryFailure() {
    anilistFailures.forEach { (reply, expected) ->
      val fake = FakeAniList(Reply.Http(HttpStatusCode.OK, fixtureAniList("viewer.json")), reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.collection(TOKEN, Kind.ANIME) },
      )
      assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
      assertRequest(
        fake.requests[1],
        COLLECTION_QUERY,
        """{"userId": 1234, "type": "ANIME"}""",
      )
    }
  }

  @Test
  fun collectionOfABookIsRefusedWithoutARequest() {
    val fake = FakeAniList()

    val thrown =
      assertThrows(IllegalArgumentException::class.java) {
        runBlocking { fake.tracker.collection(TOKEN, Kind.BOOK) }
      }

    assertTrue(thrown.message.orEmpty().contains("no books"))
    assertTrue(fake.requests.isEmpty())
  }

  /**
   * AC-95: `Media.startDate` is carried part by part; a partial date is never padded, and a missing
   * or unreadable one is absent while the rest of the list survives.
   */
  @Test
  fun collectionCarriesEachWorksReleaseDateAsPartialAsItComes() {
    val body =
      """
      {"data": {"MediaListCollection": {"lists": [{"entries": [
        {"mediaId": 1, "status": "CURRENT", "progress": 1, "updatedAt": 1767225600,
         "media": {"id": 1, "title": {"romaji": "A", "native": "A"},
           "startDate": {"year": 2020, "month": 4, "day": 2}}},
        {"mediaId": 2, "status": "CURRENT", "progress": 1, "updatedAt": 1767225600,
         "media": {"id": 2, "title": {"romaji": "B", "native": "B"},
           "startDate": {"year": 2021, "month": 7, "day": null}}},
        {"mediaId": 3, "status": "CURRENT", "progress": 1, "updatedAt": 1767225600,
         "media": {"id": 3, "title": {"romaji": "C", "native": "C"},
           "startDate": {"year": 2019, "month": null, "day": null}}},
        {"mediaId": 4, "status": "CURRENT", "progress": 1, "updatedAt": 1767225600,
         "media": {"id": 4, "title": {"romaji": "D", "native": "D"},
           "startDate": {"year": null, "month": 4, "day": 2}}},
        {"mediaId": 5, "status": "CURRENT", "progress": 1, "updatedAt": 1767225600,
         "media": {"id": 5, "title": {"romaji": "E", "native": "E"},
           "startDate": {"year": 2020, "month": 13, "day": 40}}}
      ]}]}}}
      """
        .trimIndent()
    val fake =
      FakeAniList(
        Reply.Http(HttpStatusCode.OK, fixtureAniList("viewer.json")),
        Reply.Http(HttpStatusCode.OK, body),
      )

    val entries = ok(runBlocking { fake.tracker.collection(TOKEN, Kind.ANIME) })

    assertEquals(listOf("1", "2", "3", "4", "5"), entries.map { it.remoteId })
    assertEquals(ReleaseDate(2020, 4, 2), entries[0].releaseDate)
    assertEquals(ReleaseDate(2021, 7), entries[1].releaseDate)
    assertEquals(ReleaseDate(2019), entries[2].releaseDate)
    assertEquals(null, entries[3].releaseDate)
    assertEquals(ReleaseDate(2020), entries[4].releaseDate)
  }

  /**
   * AC-95: a `startDate` or any of its parts sent as another JSON type reads as absent — never a
   * failed collection list — and the valid entries beside it survive.
   */
  @Test
  fun collectionReadsWrongJsonStartDateTypesLeniently() {
    val body =
      """
      {"data": {"MediaListCollection": {"lists": [{"entries": [
        {"mediaId": 1, "status": "CURRENT", "progress": 1, "updatedAt": 1767225600,
         "media": {"id": 1, "title": {"romaji": "A", "native": "A"},
           "startDate": {"year": 2020, "month": 4, "day": 2}}},
        {"mediaId": 2, "status": "CURRENT", "progress": 1, "updatedAt": 1767225600,
         "media": {"id": 2, "title": {"romaji": "B", "native": "B"},
           "startDate": 20200402}},
        {"mediaId": 3, "status": "CURRENT", "progress": 1, "updatedAt": 1767225600,
         "media": {"id": 3, "title": {"romaji": "C", "native": "C"},
           "startDate": "2020-04-02"}},
        {"mediaId": 4, "status": "CURRENT", "progress": 1, "updatedAt": 1767225600,
         "media": {"id": 4, "title": {"romaji": "D", "native": "D"},
           "startDate": [2020]}},
        {"mediaId": 5, "status": "CURRENT", "progress": 1, "updatedAt": 1767225600,
         "media": {"id": 5, "title": {"romaji": "E", "native": "E"},
           "startDate": true}},
        {"mediaId": 6, "status": "CURRENT", "progress": 1, "updatedAt": 1767225600,
         "media": {"id": 6, "title": {"romaji": "F", "native": "F"},
           "startDate": {"year": true, "month": "4", "day": {"value": 2}}}},
        {"mediaId": 7, "status": "CURRENT", "progress": 1, "updatedAt": 1767225600,
         "media": {"id": 7, "title": {"romaji": "G", "native": "G"},
           "startDate": {"year": 2021, "month": false, "day": [2]}}},
        {"mediaId": 8, "status": "CURRENT", "progress": 1, "updatedAt": 1767225600,
         "media": {"id": 8, "title": {"romaji": "H", "native": "H"},
           "startDate": {"year": 2022, "month": 9, "day": "3"}}}
      ]}]}}}
      """
        .trimIndent()
    val fake =
      FakeAniList(
        Reply.Http(HttpStatusCode.OK, fixtureAniList("viewer.json")),
        Reply.Http(HttpStatusCode.OK, body),
      )

    val entries = ok(runBlocking { fake.tracker.collection(TOKEN, Kind.ANIME) })

    assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8"), entries.map { it.remoteId })
    assertEquals(ReleaseDate(2020, 4, 2), entries[0].releaseDate)
    assertEquals(null, entries[1].releaseDate)
    assertEquals(null, entries[2].releaseDate)
    assertEquals(null, entries[3].releaseDate)
    assertEquals(null, entries[4].releaseDate)
    assertEquals(null, entries[5].releaseDate)
    assertEquals(ReleaseDate(2021), entries[6].releaseDate)
    assertEquals(ReleaseDate(2022, 9), entries[7].releaseDate)
  }

  /**
   * The questions every request answers: a `POST` to the GraphQL endpoint, the token, JSON, a
   * User-Agent without personal data, and the query text and variables the operation documents.
   */
  private fun assertRequest(request: Recorded, query: String, variables: String) {
    assertEquals("POST", request.method)
    assertEquals("https://graphql.anilist.co", request.url)
    assertEquals("Bearer $TOKEN", request.authorization)
    assertEquals("hako-android/0.1.0", request.userAgent)
    assertTrue(request.isJson)
    val body = Json.parseToJsonElement(request.body).jsonObject
    assertEquals(query.normalized(), body.getValue("query").jsonPrimitive.content.normalized())
    assertEquals(json(variables), body.getValue("variables"))
  }

  private fun String.normalized(): String = trim().replace(WHITESPACE, " ")

  /**
   * The questions the trending request answers, without the `Authorization` header — trending is
   * public data, so the header's absence is its own assertion, in the test that checks it.
   */
  private fun assertTrendingRequest(request: Recorded, variables: String) {
    assertEquals("POST", request.method)
    assertEquals("https://graphql.anilist.co", request.url)
    assertTrue(request.isJson)
    val body = Json.parseToJsonElement(request.body).jsonObject
    assertEquals(
      TRENDING_QUERY.normalized(),
      body.getValue("query").jsonPrimitive.content.normalized(),
    )
    assertEquals(json(variables), body.getValue("variables"))
  }

  private fun TrackerResult<*>.failureOrNull(): TrackerFailure? =
    (this as? TrackerResult.Failed)?.failure

  /** A result the test expects to have succeeded, failing the test rather than casting. */
  private fun <T> ok(result: TrackerResult<T>): T =
    when (result) {
      is TrackerResult.Ok -> result.value
      is TrackerResult.Failed -> error("expected an answer, got ${result.failure}")
    }
}

private val WHITESPACE = Regex("\\s+")

private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

/** `Viewer { id name }`, the account a token belongs to; `id` is what `read` addresses. */
private val VIEWER_QUERY = "query { Viewer { id name } }"

/** `Page.media`, the search: `search` is the keyword and `type` the kind. */
private val SEARCH_QUERY =
  "query (\$search: String!, \$type: MediaType!) { Page(perPage: 20) { " +
    "media(search: \$search, type: \$type) { id format startDate { year } title { romaji english native } " +
    "coverImage { extraLarge large } episodes chapters volumes } } }"

/** AniList's trending order: `Page(page:, perPage:)` on `TRENDING_DESC` anime, adults excluded. */
private val TRENDING_QUERY =
  "query (\$page: Int, \$perPage: Int) { Page(page: \$page, perPage: \$perPage) { " +
    "media(type: ANIME, sort: TRENDING_DESC, isAdult: false) { id title { romaji english native } " +
    "coverImage { extraLarge large } episodes } } }"

/** AC-91: a seasonal browse on `season` and `seasonYear`. */
private val TRENDING_SEASON_QUERY =
  "query (\$page: Int, \$perPage: Int, \$season: MediaSeason, \$seasonYear: Int) { " +
    "Page(page: \$page, perPage: \$perPage) { " +
    "media(type: ANIME, season: \$season, seasonYear: \$seasonYear, sort: POPULARITY_DESC, isAdult: false) { " +
    "id title { romaji english native } coverImage { extraLarge large } episodes } } }"

/** AC-91: a whole-year browse on `seasonYear` alone. */
private val TRENDING_YEAR_QUERY =
  "query (\$page: Int, \$perPage: Int, \$seasonYear: Int) { " +
    "Page(page: \$page, perPage: \$perPage) { " +
    "media(type: ANIME, seasonYear: \$seasonYear, sort: POPULARITY_DESC, isAdult: false) { " +
    "id title { romaji english native } coverImage { extraLarge large } episodes } } }"

/** `MediaList`: the viewer's own entry for one media; AniList never infers the account. */
private val ENTRY_QUERY =
  "query (\$userId: Int!, \$mediaId: Int!) { " +
    "MediaList(userId: \$userId, mediaId: \$mediaId) { mediaId status progress updatedAt " +
    "media { id title { romaji english native } startDate { year month day } " +
    "coverImage { extraLarge large } episodes chapters volumes } } } "

/** `SaveMediaListEntry`: the write, sending only the fields the engine owed (rule 6). */
private val SAVE_MUTATION =
  "mutation (\$mediaId: Int!, \$status: MediaListStatus, \$progress: Int) { " +
    "SaveMediaListEntry(mediaId: \$mediaId, status: \$status, progress: \$progress) { id } }"

/** `MediaListCollection`: every list the account has, the status ones and the custom ones. */
private val COLLECTION_QUERY =
  "query (\$userId: Int!, \$type: MediaType!) { " +
    "MediaListCollection(userId: \$userId, type: \$type) { " +
    "lists { entries { mediaId status progress updatedAt " +
    "media { id title { romaji english native } startDate { year month day } " +
    "coverImage { extraLarge large } episodes chapters volumes } } } } }"

/** The covers the fixtures send; the tests compare URLs, never fetch them. */
private const val FRIEREN_COVER_XL =
  "https://s4.anilist.co/file/anilistcdn/media/anime/cover/large/bx21-frieren-xl.jpg"

private const val MUSHISHI_COVER_LARGE =
  "https://s4.anilist.co/file/anilistcdn/media/anime/cover/medium/bx22-mushishi.jpg"

private const val MHA_COVER_XL =
  "https://s4.anilist.co/file/anilistcdn/media/manga/cover/large/bx31-mha-xl.jpg"

private const val YOTSUBA_COVER_XL =
  "https://s4.anilist.co/file/anilistcdn/media/manga/cover/large/bx32-yotsuba-xl.jpg"
