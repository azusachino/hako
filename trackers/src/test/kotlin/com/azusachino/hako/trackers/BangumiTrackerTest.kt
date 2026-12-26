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
import io.ktor.http.HttpStatusCode
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every operation against Bangumi v0, on a `MockEngine`: the request it sends and the result it
 * maps back. The expected requests are written from the OpenAPI document
 * (`https://github.com/bangumi/api`, `open-api/v0.yaml`), not recorded from a real account.
 */
class BangumiTrackerTest {
  @Test
  fun viewerAsksForTheAccountBehindTheToken() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("me.json")))
    val result = runBlocking { fake.tracker.viewer(TOKEN) }

    assertEquals(TrackerResult.Ok(Viewer("测试用户")), result)
    val request = fake.requests.single()
    assertEquals("GET", request.method)
    assertEquals("https://api.bgm.tv/v0/me", request.url)
    assertEquals("Bearer $TOKEN", request.authorization)
    assertEquals("hako-android/0.1.0", request.userAgent)
    assertEquals("", request.body)
  }

  @Test
  fun viewerFallsBackToTheUsernameWhenTheNicknameIsBlank() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("me-no-nickname.json")))
    val result = runBlocking { fake.tracker.viewer(TOKEN) }

    assertEquals(TrackerResult.Ok(Viewer("test-user")), result)
  }

  @Test
  fun viewerMapsEveryFailure() {
    failures.forEach { (reply, expected) ->
      val fake = FakeBangumi(reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.viewer(TOKEN) },
      )
    }
  }

  @Test
  fun searchAsksForAnimeSubjectsAndCarriesBothNames() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("search-anime.json")))
    val result = runBlocking { fake.tracker.search(TOKEN, Kind.ANIME, "人形电脑天使心") }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          Candidate(
            "1001",
            "中文标题一",
            "Original Title One",
            titles = Titles("Original Title One", "中文标题一"),
          ),
          Candidate("1002", "Original Title Two", null, titles = Titles("Original Title Two")),
        ),
      ),
      result,
    )
    val request = fake.requests.single()
    assertEquals("POST", request.method)
    assertEquals("https://api.bgm.tv/v0/search/subjects?limit=20", request.url)
    assertEquals("Bearer $TOKEN", request.authorization)
    assertEquals("hako-android/0.1.0", request.userAgent)
    assertTrue(request.isJson)
    assertEquals(
      json("""{"keyword": "人形电脑天使心", "sort": "match", "filter": {"type": [2]}}"""),
      json(request.body),
    )
  }

  @Test
  fun searchOfAMangaOrABookAsksForBookSubjects() {
    listOf(Kind.MANGA, Kind.BOOK).forEach { kind ->
      val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("search-books.json")))
      runBlocking { fake.tracker.search(TOKEN, kind, "轻小说") }

      assertEquals(
        json("""{"keyword": "轻小说", "sort": "match", "filter": {"type": [1]}}"""),
        json(fake.requests.single().body),
      )
    }
  }

  /** The brief's candidate data: an anime's episode count is the item's `total` when known. */
  @Test
  fun searchCarriesAnAnimesEpisodeCount() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("search-anime-episodes.json")))
    val result = runBlocking { fake.tracker.search(TOKEN, Kind.ANIME, "人形电脑天使心") }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          Candidate(
            "1001",
            "中文标题一",
            "Original Title One",
            total = 12,
            titles = Titles("Original Title One", "中文标题一"),
            format = "TV",
            year = 2002,
          ),
        ),
      ),
      result,
    )
  }

  /**
   * AC-26: a search result carries the cover and both names, from the `Subject` fields the client
   * already reads. The cover is the widest size the subject has: `large`, then `common`, then
   * `medium` (the `Images` schema in `open-api/v0.yaml`).
   */
  @Test
  fun searchCarriesEachResultsCoverAndTitles() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("search-anime-covers.json")))
    val result = runBlocking { fake.tracker.search(TOKEN, Kind.ANIME, "人形电脑天使心") }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          Candidate(
            "1001",
            "中文标题一",
            "Original Title One",
            coverUrl = "https://lain.bgm.tv/pic/cover/l/aa/bb/1001.jpg",
            titles = Titles("Original Title One", "中文标题一"),
          ),
          Candidate(
            "1002",
            "Original Title Two",
            null,
            coverUrl = "https://lain.bgm.tv/pic/cover/c/cc/dd/1002.jpg",
            titles = Titles("Original Title Two"),
          ),
          Candidate(
            "1003",
            "中文标题三",
            "Original Title Three",
            coverUrl = "https://lain.bgm.tv/pic/cover/m/ee/ff/1003.jpg",
            titles = Titles("Original Title Three", "中文标题三"),
          ),
        ),
      ),
      result,
    )
  }

  /** Bangumi sends `"date": null` for a work with no air date; one such result hid all the rest. */
  @Test
  fun aResultWithNoAirDateDoesNotHideTheOthers() {
    val body =
      """{"total":2,"limit":20,"offset":0,"data":[
        {"id":1,"name":"Undated","date":null},
        {"id":2,"name":"Dated","date":"2026-07-02"}]}"""
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, body))

    val found = ok(runBlocking { fake.tracker.search(TOKEN, Kind.ANIME, "x") })

    assertEquals(listOf("1" to null, "2" to 2026), found.map { it.remoteId to it.year })
  }

  /** AC-26: a result the API sends without `images` still parses, and simply has no cover. */
  @Test
  fun searchWithoutImagesCarriesNoCover() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("search-anime.json")))
    val result = runBlocking { fake.tracker.search(TOKEN, Kind.ANIME, "人形电脑天使心") }

    val candidates = ok(result)
    assertEquals(2, candidates.size)
    candidates.forEach { assertEquals(null, it.coverUrl) }
    assertEquals(Titles("Original Title One", "中文标题一"), candidates[0].titles)
  }

  /** AC-7: a picked book's ISBN and page count come from `getSubjectById`'s infobox. */
  @Test
  fun factsReadABooksIsbnAndPagesFromTheInfobox() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("subject-book.json")))
    val result = runBlocking { fake.tracker.facts(TOKEN, "3001") }

    assertEquals(
      TrackerResult.Ok(CandidateFacts(total = 320, isbn = "9784041000000")),
      result,
    )
    val request = fake.requests.single()
    assertEquals("GET", request.method)
    assertEquals("https://api.bgm.tv/v0/subjects/3001", request.url)
    assertEquals("Bearer $TOKEN", request.authorization)
    assertEquals("", request.body)
  }

  /**
   * `WikiV0` allows a list of `{k, v}` values, and a book can carry one per edition. The ISBN is
   * taken per value, so the first valid one names the counterpart search; joining the list first
   * would concatenate both numbers into a query no edition has (AC-7).
   */
  @Test
  fun factsTakeTheFirstValidIsbnFromAnInfoboxList() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("subject-book-isbn-list.json")))

    assertEquals(
      TrackerResult.Ok(CandidateFacts(total = 288, isbn = "9784041000000")),
      runBlocking { fake.tracker.facts(TOKEN, "3003") },
    )
  }

  /** An infobox value that is not an ISBN is skipped, and the next value is still read. */
  @Test
  fun factsSkipAnInfoboxValueThatIsNotAnIsbn() {
    val fake =
      FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("subject-book-isbn-unvalid-first.json")))

    assertEquals(
      TrackerResult.Ok(CandidateFacts(total = 264, isbn = "9784041000024")),
      runBlocking { fake.tracker.facts(TOKEN, "3005") },
    )
  }

  /** Bangumi's wiki writes an ISBN with hyphens, and the search takes the bare number. */
  @Test
  fun factsReadAHyphenatedIsbn13() {
    val fake =
      FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("subject-book-isbn-hyphenated.json")))

    assertEquals(
      TrackerResult.Ok(CandidateFacts(total = 256, isbn = "9784041000000")),
      runBlocking { fake.tracker.facts(TOKEN, "3004") },
    )
  }

  /** An ISBN-10's check digit may be `X`, which is kept as the ISBN's own last character. */
  @Test
  fun factsReadAnIsbn10EndingInX() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("subject-book-isbn-10-x.json")))

    assertEquals(
      TrackerResult.Ok(CandidateFacts(total = 240, isbn = "404100001X")),
      runBlocking { fake.tracker.facts(TOKEN, "3006") },
    )
  }

  /** A book whose infobox has no ISBN still names its pages; the second side goes by title. */
  @Test
  fun factsWithoutAnIsbnCarryThePageCount() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("subject-book-no-isbn.json")))

    assertEquals(
      TrackerResult.Ok(CandidateFacts(total = 244, isbn = null)),
      runBlocking { fake.tracker.facts(TOKEN, "3002") },
    )
  }

  /**
   * AC-59: signed out, the public search still runs — with no `Authorization` header on the wire at
   * all, because `OptionalHTTPBearer` accepts an unauthenticated call
   * (<https://bangumi.github.io/api/>) — and its results parse as they do signed in.
   */
  @Test
  fun searchSignedOutSendsNoAuthorizationHeaderAndStillParses() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("search-anime.json")))
    val result = runBlocking { fake.tracker.search(BLANK_TOKEN, Kind.ANIME, "人形电脑天使心") }

    assertEquals(2, ok(result).size)
    assertEquals("中文标题一", ok(result).first().title)
    val request = fake.requests.single()
    assertEquals(null, request.authorization)
    assertEquals("hako-android/0.1.0", request.userAgent)
  }

  /** AC-59: `getSubjectById` is `OptionalHTTPBearer` too, so `facts` signs out the same way. */
  @Test
  fun factsSignedOutSendNoAuthorizationHeader() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("subject-book.json")))
    val result = runBlocking { fake.tracker.facts(BLANK_TOKEN, "3001") }

    assertEquals(
      TrackerResult.Ok(CandidateFacts(total = 320, isbn = "9784041000000")),
      result,
    )
    assertEquals(null, fake.requests.single().authorization)
  }

  /** AC-59: a subject's related works are read signed out the same way. */
  @Test
  fun relatedSignedOutSendsNoAuthorizationHeader() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("relations.json")))
    val result = runBlocking { fake.tracker.related(BLANK_TOKEN, "1001") }

    assertEquals(3, ok(result).size)
    assertEquals(null, fake.requests.single().authorization)
  }

  /**
   * The detail read (docs/spec.md's subject display data): one unauthenticated GET of the subject
   * itself, mapped to the page's display facts — the summary as written, the first tags in
   * Bangumi's own most-used order, the air date, platform and rating, and the count
   * `total_episodes` carries. Shaped from a live `GET https://api.bgm.tv/v0/subjects/496617`
   * (read-only, no auth, public wiki data only).
   */
  @Test
  fun subjectAsksTheApiUnauthenticatedAndMapsTheDisplayFacts() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("subject-anime.json")))
    val result = runBlocking { fake.tracker.subject("496617") }

    assertEquals(
      TrackerResult.Ok(
        SubjectDetail(
          summary = "最強の殺し屋がいた その名も坂本太郎――。\r\n\r\n" + "全ての悪党が恐れ、全ての殺し屋が憧れたその男は――ある日、恋をした‼",
          // The wiki's most-used first, cut at the display limit — twelve sent, ten kept.
          tags = listOf("战斗", "漫画改", "2025年1月", "搞笑", "TV", "日常", "JUMP", "2025", "TMS", "日本"),
          date = "2025-01-11",
          platform = "TV",
          score = 5.8,
          totalEpisodes = 11,
        ),
      ),
      result,
    )
    val request = fake.requests.single()
    assertEquals("GET", request.method)
    assertEquals("https://api.bgm.tv/v0/subjects/496617", request.url)
    assertEquals(null, request.authorization)
    assertEquals("hako-android/0.1.0", request.userAgent)
    assertEquals("", request.body)
  }

  /** An id Bangumi has no subject for answers 404, which reads as the body's rejection. */
  @Test
  fun subjectOfAnUnknownSubjectReadsTheApisRejection() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.NotFound, fixture("error-404.json")))

    assertEquals(
      TrackerResult.Failed(TrackerFailure.Rejected("Not Found: 404 Not Found")),
      runBlocking { fake.tracker.subject("99999999") },
    )
  }

  /** Rule 10's cases, the same list every other read here answers. */
  @Test
  fun subjectMapsEveryFailure() {
    failures.forEach { (reply, expected) ->
      val fake = FakeBangumi(reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.subject("496617") },
      )
    }
  }

  @Test
  fun searchMapsEveryFailure() {
    failures.forEach { (reply, expected) ->
      val fake = FakeBangumi(reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.search(TOKEN, Kind.ANIME, "query") },
      )
    }
  }

  @Test
  fun readAsksTheCollectionByTheViewersName() {
    val fake =
      FakeBangumi(
        Reply.Http(HttpStatusCode.OK, fixture("me.json")),
        Reply.Http(HttpStatusCode.OK, fixture("collection-anime.json")),
      )
    val result = runBlocking { fake.tracker.read(TOKEN, "1001") }

    assertEquals(
      TrackerResult.Ok(
        RemoteEntry(
          remoteId = "1001",
          status = Status.CURRENT,
          progress = 5,
          updatedAt = Instant.parse("2026-01-01T19:04:05.1234567Z"),
          // `SlimSubject`: the Chinese name, which is what the app shows (AC-5).
          title = "中文动画",
          titles = Titles("Original Anime", "中文动画"),
          // Rule 14's guard 4: the entry carries the subject's own episode count (AC-68).
          total = 12,
        ),
      ),
      result,
    )
    assertEquals(
      listOf(
        "https://api.bgm.tv/v0/me",
        "https://api.bgm.tv/v0/users/test-user/collections/1001",
      ),
      fake.requests.map { it.url },
    )
    fake.requests.forEach { request ->
      assertEquals("GET", request.method)
      assertEquals("Bearer $TOKEN", request.authorization)
      assertEquals("hako-android/0.1.0", request.userAgent)
    }
  }

  @Test
  fun readAsksTheViewerOncePerToken() {
    val fake =
      FakeBangumi(
        Reply.Http(HttpStatusCode.OK, fixture("me.json")),
        Reply.Http(HttpStatusCode.OK, fixture("collection-anime.json")),
        Reply.Http(HttpStatusCode.OK, fixture("collection-anime.json")),
      )
    runBlocking {
      fake.tracker.read(TOKEN, "1001")
      fake.tracker.read(TOKEN, "1001")
    }

    assertEquals(3, fake.requests.size)
    assertEquals(1, fake.requests.count { it.url == "https://api.bgm.tv/v0/me" })
  }

  /** AC-26: a collection entry carries the cover and both names its embedded subject holds. */
  @Test
  fun readCarriesTheCollectionEntrysCoverAndTitles() {
    val fake =
      FakeBangumi(
        Reply.Http(HttpStatusCode.OK, fixture("me.json")),
        Reply.Http(HttpStatusCode.OK, fixture("collection-covers.json")),
      )

    assertEquals(
      TrackerResult.Ok(
        RemoteEntry(
          remoteId = "1001",
          status = Status.CURRENT,
          progress = 5,
          updatedAt = Instant.parse("2026-01-01T19:04:05.1234567Z"),
          title = "中文动画",
          coverUrl = "https://lain.bgm.tv/pic/cover/l/aa/bb/1001.jpg",
          titles = Titles("Original Anime", "中文动画"),
          total = 12,
        ),
      ),
      runBlocking { fake.tracker.read(TOKEN, "1001") },
    )
  }

  @Test
  fun readTreatsAnUncollectedSubjectAsMissing() {
    val fake =
      FakeBangumi(
        Reply.Http(HttpStatusCode.OK, fixture("me.json")),
        Reply.Http(HttpStatusCode.NotFound),
      )

    assertEquals(TrackerResult.Ok(null), runBlocking { fake.tracker.read(TOKEN, "1001") })
  }

  @Test
  fun readTreatsAnUnknownCollectionTypeAsRetryable() {
    val fake =
      FakeBangumi(
        Reply.Http(HttpStatusCode.OK, fixture("me.json")),
        Reply.Http(HttpStatusCode.OK, fixture("collection-unknown-type.json")),
      )

    assertEquals(
      TrackerResult.Failed(TrackerFailure.BadAnswer(200)),
      runBlocking { fake.tracker.read(TOKEN, "1001") },
    )
  }

  @Test
  fun readMapsEveryFailure() {
    failures.forEach { (reply, expected) ->
      val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("me.json")), reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.read(TOKEN, "1001") },
      )
    }
  }

  @Test
  fun writeSendsOnlyTheStatusItWasGiven() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.NoContent))
    val result = runBlocking { fake.tracker.write(TOKEN, "1001", Kind.ANIME, Status.PAUSED, null) }

    assertEquals(TrackerResult.Ok(Unit), result)
    val request = fake.requests.single()
    assertEquals("POST", request.method)
    assertEquals("https://api.bgm.tv/v0/users/-/collections/1001", request.url)
    assertEquals("Bearer $TOKEN", request.authorization)
    assertEquals("hako-android/0.1.0", request.userAgent)
    assertTrue(request.isJson)
    assertEquals(json("""{"type": 4}"""), json(request.body))
  }

  @Test
  fun writeMapsEveryFailure() {
    failures.forEach { (reply, expected) ->
      val fake = FakeBangumi(reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.write(TOKEN, "1001", Kind.ANIME, Status.CURRENT, null) },
      )
      assertEquals(1, fake.requests.size)
    }
  }

  @Test
  fun writeMarksTheFirstMainEpisodesWatchedInOnePatch() {
    val fake =
      FakeBangumi(
        Reply.Http(HttpStatusCode.NoContent),
        Reply.Http(HttpStatusCode.OK, fixture("episodes.json")),
        Reply.Http(HttpStatusCode.NoContent),
      )
    val result = runBlocking { fake.tracker.write(TOKEN, "1001", Kind.ANIME, Status.CURRENT, 3) }

    assertEquals(TrackerResult.Ok(Unit), result)
    assertEquals(3, fake.requests.size)
    assertEquals(
      listOf(
        "POST https://api.bgm.tv/v0/users/-/collections/1001",
        "GET https://api.bgm.tv/v0/users/-/collections/1001/episodes" +
          "?episode_type=0&limit=1000&offset=0",
        "PATCH https://api.bgm.tv/v0/users/-/collections/1001/episodes",
      ),
      fake.requests.map { "${it.method} ${it.url}" },
    )
    assertEquals(json("""{"type": 3}"""), json(fake.requests[0].body))
    // Episode 4102 (sort 2) is already watched, so the batch skips it and covers the first 3 by
    // sort.
    assertEquals(
      json("""{"episode_id": [4101, 4103], "type": 2}"""),
      json(fake.requests[2].body),
    )
  }

  @Test
  fun writeNeverUnWatchesAnEpisode() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("episodes-all-watched.json")))
    val result = runBlocking { fake.tracker.write(TOKEN, "1001", Kind.ANIME, null, 1) }

    assertEquals(TrackerResult.Ok(Unit), result)
    assertEquals(listOf("GET"), fake.requests.map { it.method })
  }

  /** The engine says the item is a manga, so its chapters go to `ep_status` with no lookup. */
  @Test
  fun writeSendsAMangasProgressAsTheCollectionEpisodeStatus() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.NoContent))

    val result = runBlocking { fake.tracker.write(TOKEN, "2001", Kind.MANGA, Status.CURRENT, 7) }

    assertEquals(TrackerResult.Ok(Unit), result)
    val request = fake.requests.single()
    assertEquals("POST", request.method)
    assertEquals("https://api.bgm.tv/v0/users/-/collections/2001", request.url)
    assertEquals(json("""{"type": 3, "ep_status": 7}"""), json(request.body))
  }

  @Test
  fun writeRefusesAProgressForABookWithoutSendingARequest() {
    val fake = FakeBangumi()

    val thrown =
      assertThrows(IllegalArgumentException::class.java) {
        runBlocking { fake.tracker.write(TOKEN, "3001", Kind.BOOK, null, 5) }
      }

    assertTrue(thrown.message.orEmpty().contains("book's status only"))
    assertTrue(fake.requests.isEmpty())
  }

  @Test
  fun collectionPagesThroughEveryEntry() {
    val fake =
      FakeBangumi(
        Reply.Http(HttpStatusCode.OK, fixture("me.json")),
        Reply.Http(HttpStatusCode.OK, fixture("collections-page-1.json")),
        Reply.Http(HttpStatusCode.OK, fixture("collections-page-2.json")),
      )
    val result = runBlocking { fake.tracker.collection(TOKEN, Kind.ANIME) }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          RemoteEntry(
            "1001",
            Status.COMPLETED,
            12,
            Instant.parse("2026-01-01T00:00:00Z"),
            title = "中文动画",
            titles = Titles("Original Anime", "中文动画"),
            total = 12,
          ),
          RemoteEntry(
            "1002",
            Status.PLANNING,
            0,
            Instant.parse("2025-12-31T00:00:00Z"),
            title = "中文第二",
            titles = Titles("Original Second", "中文第二"),
            total = 12,
          ),
          RemoteEntry(
            "1003",
            Status.DROPPED,
            1,
            Instant.parse("2025-12-30T00:00:00Z"),
            title = "中文第三",
            titles = Titles("Original Third", "中文第三"),
            total = 12,
          ),
        ),
      ),
      result,
    )
    assertEquals(
      listOf(
        "GET https://api.bgm.tv/v0/me",
        "GET https://api.bgm.tv/v0/users/test-user/collections?subject_type=2&limit=50&offset=0",
        "GET https://api.bgm.tv/v0/users/test-user/collections?subject_type=2&limit=50&offset=2",
      ),
      fake.requests.map { "${it.method} ${it.url}" },
    )
    fake.requests.forEach { request ->
      assertEquals("Bearer $TOKEN", request.authorization)
      assertEquals("hako-android/0.1.0", request.userAgent)
    }
  }

  /**
   * AC-26: a collection page whose entries carry no `images` and no names still parses — the
   * entries come back with no cover and empty titles, rather than being dropped or failing the
   * read.
   */
  @Test
  fun collectionEntriesWithoutACoverOrNamesStillParse() {
    val fake =
      FakeBangumi(
        Reply.Http(HttpStatusCode.OK, fixture("me.json")),
        Reply.Http(HttpStatusCode.OK, fixture("collections-without-cover.json")),
      )
    val result = runBlocking { fake.tracker.collection(TOKEN, Kind.ANIME) }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          RemoteEntry(
            "1001",
            Status.COMPLETED,
            12,
            Instant.parse("2026-01-01T00:00:00Z"),
            title = "中文动画",
            titles = Titles("Original Anime", "中文动画"),
            total = 12,
          ),
          RemoteEntry(
            "1002",
            Status.CURRENT,
            0,
            Instant.parse("2026-01-02T00:00:00Z"),
            title = null,
            coverUrl = null,
            titles = Titles(),
            total = null,
          ),
        ),
      ),
      result,
    )
    ok(result).forEach { assertEquals(null, it.coverUrl) }
  }

  /**
   * Rule 14's guard 4: a book-wiki entry whose subject keeps only 卷数 carries the volume count as
   * its total, the count a manga's volume progress is kept in (`docs/spec.md`, Rule 14).
   */
  @Test
  fun collectionCarriesTheCountRule14ReadsForABookWikiEntry() {
    val fake =
      FakeBangumi(
        Reply.Http(HttpStatusCode.OK, fixture("me.json")),
        Reply.Http(HttpStatusCode.OK, fixture("collections-book.json")),
      )
    val result = runBlocking { fake.tracker.collection(TOKEN, Kind.MANGA) }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          RemoteEntry(
            "2001",
            Status.CURRENT,
            2,
            Instant.parse("2026-01-01T16:00:00Z"),
            title = "中文轻小说",
            titles = Titles("Original Novel Series", "中文轻小说"),
            total = 6,
          ),
        ),
      ),
      result,
    )
  }

  @Test
  fun collectionOfAMangaOrABookAsksForBookSubjects() {
    listOf(Kind.MANGA, Kind.BOOK).forEach { kind ->
      val fake =
        FakeBangumi(
          Reply.Http(HttpStatusCode.OK, fixture("me.json")),
          Reply.Http(HttpStatusCode.OK, fixture("collections-book.json")),
        )
      runBlocking { fake.tracker.collection(TOKEN, kind) }

      assertEquals(
        "https://api.bgm.tv/v0/users/test-user/collections?subject_type=1&limit=50&offset=0",
        fake.requests.last().url,
      )
    }
  }

  /**
   * AC-19: the import reads both wiki types, keeps every entry's two names, and takes its state as
   * the collection page reports it. The anime page is asked first, the book wiki second.
   */
  @Test
  fun collectedReadsBothWikiTypesWithTheirNames() {
    val fake =
      FakeBangumi(
        Reply.Http(HttpStatusCode.OK, fixture("me.json")),
        Reply.Http(HttpStatusCode.OK, fixture("collections-import-anime.json")),
        Reply.Http(HttpStatusCode.OK, fixture("collections-import-book.json")),
      )
    val result = runBlocking { fake.tracker.collected(TOKEN) }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          Collected(
            entry =
              RemoteEntry(
                remoteId = "5001",
                status = Status.CURRENT,
                progress = 12,
                updatedAt = Instant.parse("2026-01-03T00:00:00Z"),
                title = "葬送的芙莉莲",
                titles = Titles("Sousou no Frieren", "葬送的芙莉莲"),
                total = 28,
              ),
            name = "Sousou no Frieren",
            nameCn = "葬送的芙莉莲",
            subjectType = 2,
          ),
          Collected(
            entry =
              RemoteEntry(
                remoteId = "5002",
                status = Status.COMPLETED,
                progress = 26,
                updatedAt = Instant.parse("2026-01-04T00:00:00Z"),
                title = "星际牛仔",
                titles = Titles("Cowboy Bebop", "星际牛仔"),
                total = 26,
              ),
            name = "Cowboy Bebop",
            nameCn = "星际牛仔",
            subjectType = 2,
          ),
          Collected(
            entry =
              RemoteEntry(
                remoteId = "6001",
                status = Status.CURRENT,
                progress = 30,
                updatedAt = Instant.parse("2026-01-05T00:00:00Z"),
                title = "小书痴的下克上",
                titles = Titles("Honzuki no Gekokujou", "小书痴的下克上"),
                total = 30,
              ),
            name = "Honzuki no Gekokujou",
            nameCn = "小书痴的下克上",
            subjectType = 1,
          ),
        ),
      ),
      result,
    )
    assertEquals(
      listOf(
        "https://api.bgm.tv/v0/me",
        "https://api.bgm.tv/v0/users/test-user/collections?subject_type=2&limit=50&offset=0",
        "https://api.bgm.tv/v0/users/test-user/collections?subject_type=1&limit=50&offset=0",
      ),
      fake.requests.map { it.url },
    )
  }

  /** AC-20: an entry's search name is the original one, so AniList is asked the name it holds. */
  @Test
  fun collectedSearchNamePrefersTheOriginal() {
    val named =
      Collected(
        entry = RemoteEntry("6001", Status.PLANNING, 0, Instant.parse("2026-01-05T00:00:00Z")),
        name = "Honzuki no Gekokujou",
        nameCn = "小书痴的下克上",
        subjectType = 1,
      )
    assertEquals("Honzuki no Gekokujou", named.searchName)
    assertEquals(
      "小书痴的下克上",
      named.copy(name = "").searchName,
    )
  }

  /**
   * AC-19: an entry the collection page sends without a name is retried, never imported nameless.
   */
  @Test
  fun collectedTreatsANamelessEntryAsRetryable() {
    val page =
      """
      {"total": 1, "limit": 50, "offset": 0, "data": [{"subject_id": 7001, "subject_type": 2,
        "type": 3, "ep_status": 0, "updated_at": "2026-01-06T00:00:00Z"}]}
      """
        .trimIndent()
    val fake =
      FakeBangumi(
        Reply.Http(HttpStatusCode.OK, fixture("me.json")),
        Reply.Http(HttpStatusCode.OK, page),
      )

    assertEquals(
      TrackerResult.Failed(TrackerFailure.BadAnswer(200)),
      runBlocking { fake.tracker.collected(TOKEN) },
    )
  }

  /** AC-19: the platform the manga-or-book rule reads comes from the subject itself. */
  @Test
  fun platformReadsTheSubjectsPlatform() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("subject-book.json")))

    assertEquals(
      TrackerResult.Ok("小说"),
      runBlocking { fake.tracker.platform(TOKEN, "3001") },
    )
    assertEquals("https://api.bgm.tv/v0/subjects/3001", fake.requests.single().url)
  }

  /**
   * AC-27: `getRelatedSubjectsBySubjectId` answers a bare array of `v0_subject_relation`, and every
   * field the schema documents is mapped: the related subject's id and kind, the relation's own
   * label, its two names, and its cover (widest size first, as AC-26's search mapping reads it).
   */
  @Test
  fun relatedMapsEveryFieldOfEveryRelatedSubject() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("relations.json")))
    val result = runBlocking { fake.tracker.related(TOKEN, "1001") }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          Relation(
            remoteId = "2001",
            kind = Kind.ANIME,
            relation = "前传",
            titles = Titles("Original Prequel", "中文前传"),
            coverUrl = "https://lain.bgm.tv/pic/cover/l/aa/bb/2001.jpg",
          ),
          // The book wiki (type 1) documents no `platform`, so it is a book, and its blank `large`
          // falls back to `common`.
          Relation(
            remoteId = "2002",
            kind = Kind.BOOK,
            relation = "改编",
            titles = Titles("Original Novel", "中文小说"),
            coverUrl = "https://lain.bgm.tv/pic/cover/c/cc/dd/2002.jpg",
          ),
          // A game is no kind hako tracks, and a blank `name_cn` is no title: neither is invented.
          Relation(
            remoteId = "2003",
            kind = null,
            relation = "其他",
            titles = Titles("Original Game"),
            coverUrl = null,
          ),
        ),
      ),
      result,
    )
    val request = fake.requests.single()
    assertEquals("GET", request.method)
    assertEquals("https://api.bgm.tv/v0/subjects/1001/subjects", request.url)
    assertEquals("Bearer $TOKEN", request.authorization)
    assertEquals("hako-android/0.1.0", request.userAgent)
    assertEquals("", request.body)
  }

  /** AC-27: a relation sent without `images` or `name_cn` still parses, and simply has no cover. */
  @Test
  fun relatedWithoutImagesOrAChineseNameStillParses() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("relations-minimal.json")))

    assertEquals(
      TrackerResult.Ok(
        listOf(
          Relation(
            remoteId = "2004",
            kind = Kind.ANIME,
            relation = "续集",
            titles = Titles("Original Sequel"),
            coverUrl = null,
          ),
        ),
      ),
      runBlocking { fake.tracker.related(TOKEN, "1001") },
    )
  }

  /** A subject with no relations at all is an empty list, not a failure. */
  @Test
  fun relatedOfASubjectWithNoneIsEmpty() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, "[]"))

    assertEquals(
      TrackerResult.Ok(emptyList<Relation>()),
      runBlocking { fake.tracker.related(TOKEN, "1001") },
    )
  }

  /**
   * AC-27's failures are the client's other reads': 401 signs the tracker out, and every other 4xx
   * is a rejection rule 10 shows visibly rather than retrying.
   */
  @Test
  fun relatedMapsEveryFailure() {
    failures.forEach { (reply, expected) ->
      val fake = FakeBangumi(reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.related(TOKEN, "1001") },
      )
      assertEquals("https://api.bgm.tv/v0/subjects/1001/subjects", fake.requests.single().url)
    }
  }

  /** An id Bangumi has no subject for answers 404, which reads as a rejection like `facts`' own. */
  @Test
  fun relatedOfAnUnknownSubjectIsARejection() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.NotFound))

    assertEquals(
      TrackerResult.Failed(TrackerFailure.Rejected("Not Found")),
      runBlocking { fake.tracker.related(TOKEN, "9999") },
    )
    assertEquals("https://api.bgm.tv/v0/subjects/9999/subjects", fake.requests.single().url)
  }

  /** A related subject with no relation label is retried, never shown as an unlabelled row. */
  @Test
  fun relatedTreatsAnUnlabelledRelationAsRetryable() {
    val body = """[{"id": 2005, "type": 2, "name": "Original", "relation": ""}]"""
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, body))

    assertEquals(
      TrackerResult.Failed(TrackerFailure.BadAnswer(200)),
      runBlocking { fake.tracker.related(TOKEN, "1001") },
    )
  }

  /** AC-19: a book-wiki entry is a manga only when its platform says so; nothing is all-book. */
  @Test
  fun kindOfSplitsMangaFromEveryOtherBookPlatform() {
    assertEquals(Kind.MANGA, BangumiKinds.kindOf("漫画"))
    assertEquals(Kind.BOOK, BangumiKinds.kindOf("小说"))
    assertEquals(Kind.BOOK, BangumiKinds.kindOf("书籍"))
    assertEquals(Kind.BOOK, BangumiKinds.kindOf("画集"))
    assertEquals(Kind.BOOK, BangumiKinds.kindOf(""))
  }

  @Test
  fun collectionMapsEveryFailure() {
    failures.forEach { (reply, expected) ->
      val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("me.json")), reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.collection(TOKEN, Kind.ANIME) },
      )
    }
  }

  /**
   * design.md §5.1: trending is asked on the next-generation host, anime subjects only, paged by
   * `limit`/`offset`, with no `Authorization` header at all — the endpoint is unauthenticated. A
   * page maps like a search page: the widest cover, both names, and no episode count (the p1
   * subject carries none), which is what lets a trending card open search's own flow.
   */
  @Test
  fun trendingAsksTheNextHostUnauthenticatedAndMapsLikeSearch() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("trending-anime.json")))
    val result = runBlocking { fake.tracker.trending(limit = 24, offset = 0) }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          Candidate(
            "1001",
            "中文标题一",
            "オリジナルタイトル一",
            coverUrl = "https://lain.bgm.tv/pic/cover/l/aa/bb/1001.jpg",
            titles = Titles("オリジナルタイトル一", "中文标题一"),
          ),
          // A blank `nameCN` and no `images` read as absent: the native name is the title and there
          // is no cover, exactly as a search result with neither would map.
          Candidate(
            "1002",
            "Original Title Two",
            null,
            titles = Titles("Original Title Two"),
          ),
        ),
      ),
      result,
    )
    val request = fake.requests.single()
    assertEquals("GET", request.method)
    assertEquals("https://next.bgm.tv/p1/trending/subjects?type=2&limit=24&offset=0", request.url)
    assertEquals(null, request.authorization)
    assertEquals("hako-android/0.1.0", request.userAgent)
    assertEquals("", request.body)
  }

  /** An offset past the end is an empty page, which is how paging stops; the offset is carried. */
  @Test
  fun trendingOfAnEmptyPageIsEmpty() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, """{"data": [], "total": 1000}"""))

    assertEquals(
      TrackerResult.Ok(emptyList<Candidate>()),
      runBlocking { fake.tracker.trending(limit = 24, offset = 24) },
    )
    assertEquals(
      "https://next.bgm.tv/p1/trending/subjects?type=2&limit=24&offset=24",
      fake.requests.single().url,
    )
  }

  /** An entry whose subject is missing reads as absent, not as a failed page. */
  @Test
  fun trendingSkipsAnEntryWithoutASubject() {
    val body = """{"data": [{"count": 12}], "total": 1}"""
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, body))

    assertEquals(
      TrackerResult.Ok(emptyList<Candidate>()),
      runBlocking { fake.tracker.trending(limit = 24, offset = 0) },
    )
  }

  /** A subject with no name at all is retried, never drawn as a nameless card. */
  @Test
  fun trendingTreatsANamelessSubjectAsRetryable() {
    val body = """{"data": [{"subject": {"id": 1003, "name": "", "nameCN": ""}}]}"""
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, body))

    assertEquals(
      TrackerResult.Failed(TrackerFailure.BadAnswer(200)),
      runBlocking { fake.tracker.trending(limit = 24, offset = 0) },
    )
  }

  /** Trending's failures are the client's other reads': rule 10, one reply per case. */
  @Test
  fun trendingMapsEveryFailure() {
    failures.forEach { (reply, expected) ->
      val fake = FakeBangumi(reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.trending(limit = 24, offset = 0) },
      )
      assertEquals(
        "https://next.bgm.tv/p1/trending/subjects?type=2&limit=24&offset=0",
        fake.requests.single().url,
      )
    }
  }

  /**
   * design.md §5.1, §14 slice 2: a tag browse is `searchSubjects` with a tag filter and a rank
   * floor, asked on the v0 host unauthenticated (`OptionalHTTPBearer`, so no `Authorization`
   * header), POSTed with the exact body the OpenAPI document describes and Kazumi's popular page
   * pairs with the same sort — empty keyword, `rank` order, anime subjects, one tag, the unranked
   * excluded, NSFW off — and paged by `limit`/`offset`. The answer is the `Page<Subject>` search
   * maps, so a tagged card maps like a search result: both names, the widest cover, and an anime's
   * episode count, which the p1 trending subject carries none of.
   */
  @Test
  fun taggedAsksTheSearchEndpointUnauthenticatedAndMapsLikeSearch() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("tagged-anime.json")))
    val result = runBlocking { fake.tracker.tagged(tag = "日常", limit = 24, offset = 24) }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          Candidate(
            "1001",
            "中文标题一",
            "オリジナルタイトル一",
            total = 12,
            coverUrl = "https://lain.bgm.tv/pic/cover/l/aa/bb/1001.jpg",
            titles = Titles("オリジナルタイトル一", "中文标题一"),
            format = "TV",
            year = 2026,
          ),
          // A blank `name_cn`, no `images` and no episode count read as absent, exactly as a search
          // result with neither would map: the native name is the title and there is no cover.
          Candidate("1002", "Original Title Two", null, titles = Titles("Original Title Two")),
        ),
      ),
      result,
    )
    val request = fake.requests.single()
    assertEquals("POST", request.method)
    assertEquals("https://api.bgm.tv/v0/search/subjects?limit=24&offset=24", request.url)
    assertEquals(null, request.authorization)
    assertEquals("hako-android/0.1.0", request.userAgent)
    assertTrue(request.isJson)
    assertEquals(
      json(
        """{"keyword": "", "sort": "rank", "filter": {"type": [2], "tag": ["日常"], "rank": [">0"], "nsfw": false}}""",
      ),
      json(request.body),
    )
  }

  /**
   * AC-91: a chosen period sends the OpenAPI document's `filter.air_date` comparison strings and
   * still combines the tag when one is chosen.
   */
  @Test
  fun taggedWithAPeriodSendsAirDateRangeAndKeepsTheTag() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("tagged-anime.json")))
    val result = runBlocking {
      fake.tracker.tagged(
        tag = "日常",
        limit = 24,
        offset = 0,
        airDateFrom = "2026-10-01",
        airDateTo = "2027-01-01",
      )
    }

    assertTrue(result is TrackerResult.Ok)
    assertEquals(
      json(
        """{"keyword": "", "sort": "heat", "filter": {"type": [2], "tag": ["日常"], "air_date": [">=2026-10-01", "<2027-01-01"], "nsfw": false}}""",
      ),
      json(fake.requests.single().body),
    )
  }

  /**
   * AC-91: with a period but no tag the filter carries `air_date` and no `tag` key at all, and an
   * undated subject (`"date": null`) still maps without breaking the page.
   */
  @Test
  fun taggedWithAPeriodAndNoTagOmitsTagAndKeepsUndatedWorks() {
    val body =
      """{"data": [{"id": 1001, "type": 2, "name": "Undated", "name_cn": "", "date": null}, {"id": 1002, "type": 2, "name": "Dated", "name_cn": "", "date": "2026-10-03"}], "total": 2}"""
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, body))
    val result = runBlocking {
      fake.tracker.tagged(
        tag = null,
        limit = 24,
        offset = 0,
        airDateFrom = "2026-10-01",
        airDateTo = "2027-01-01",
      )
    }

    val candidates = ok(result)
    assertEquals(
      listOf(null, 2026),
      candidates.map { it.year },
    )
    assertEquals(
      json(
        """{"keyword": "", "sort": "heat", "filter": {"type": [2], "air_date": [">=2026-10-01", "<2027-01-01"], "nsfw": false}}""",
      ),
      json(fake.requests.single().body),
    )
  }

  /** An offset past the end is an empty page, which is how paging stops; the ask is carried. */
  @Test
  fun taggedOfAnEmptyPageIsEmpty() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, """{"data": [], "total": 400}"""))

    assertEquals(
      TrackerResult.Ok(emptyList<Candidate>()),
      runBlocking { fake.tracker.tagged(tag = "日常", limit = 24, offset = 24) },
    )
    assertEquals(
      "https://api.bgm.tv/v0/search/subjects?limit=24&offset=24",
      fake.requests.single().url,
    )
  }

  /** Tagged's failures are the client's other reads': rule 10, one reply per case. */
  @Test
  fun taggedMapsEveryFailure() {
    failures.forEach { (reply, expected) ->
      val fake = FakeBangumi(reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.tagged(tag = "日常", limit = 24, offset = 0) },
      )
      assertEquals(
        "https://api.bgm.tv/v0/search/subjects?limit=24&offset=0",
        fake.requests.single().url,
      )
    }
  }

  /**
   * design.md §5.2, §14 slice 3: the calendar is asked on the next-generation host, one GET, paged
   * by nothing, with no `Authorization` header at all — the endpoint is unauthenticated. The
   * answer's seven day keys each map like a trending page: the widest cover, both names, and no
   * episode count (the p1 subject carries none), which is what lets a calendar card open search's
   * own flow.
   */
  @Test
  fun calendarReadsTheNextHostUnauthenticatedAndMapsAllSevenDays() {
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, fixture("calendar.json")))
    val result = runBlocking { fake.tracker.calendar() }

    val days = ok(result)
    assertEquals(listOf(1, 2, 3, 4, 5, 6, 7), days.keys.sorted())
    // Day 1 is the live shape's fullest entry: both names, the widest cover, mapped like a
    // trending subject — and no episode count, which the p1 subject carries none of.
    assertEquals(
      listOf(
        Candidate(
          "1001",
          "中文标题一",
          "オリジナルタイトル一",
          coverUrl = "https://lain.bgm.tv/pic/cover/l/aa/bb/1001.jpg",
          titles = Titles("オリジナルタイトル一", "中文标题一"),
        ),
      ),
      days[1],
    )
    // A blank `nameCN` and no `images` read as absent: the native name is the title and there is
    // no cover, exactly as a trending subject with neither would map.
    assertEquals(
      listOf(Candidate("1002", "Original Title Two", null, titles = Titles("Original Title Two"))),
      days[2],
    )
    val request = fake.requests.single()
    assertEquals("GET", request.method)
    assertEquals("https://next.bgm.tv/p1/calendar", request.url)
    assertEquals(null, request.authorization)
    assertEquals("hako-android/0.1.0", request.userAgent)
    assertEquals("", request.body)
  }

  /**
   * A day the answer omits, or one it sends empty, is a day with nothing airing — the calendar's
   * empty day, not a failure. Keys the client cannot read as a week day are dropped.
   */
  @Test
  fun calendarOfAMissingOrEmptyDayIsEmptyAndAnUnreadableKeyIsDropped() {
    val body =
      """{"1": [{"subject": {"id": 1001, "name": "Monday", "nameCN": ""}}], "2": [], "0": []}"""
    val fake = FakeBangumi(Reply.Http(HttpStatusCode.OK, body))

    val days = ok(runBlocking { fake.tracker.calendar() })
    assertEquals(listOf(1, 2), days.keys.sorted())
    assertEquals(listOf(Candidate("1001", "Monday", null, titles = Titles("Monday"))), days[1])
    assertEquals(emptyList<Candidate>(), days[2])
    assertEquals(null, days[3])
  }

  /** The calendar's failures are the client's other reads': rule 10, one reply per case. */
  @Test
  fun calendarMapsEveryFailure() {
    failures.forEach { (reply, expected) ->
      val fake = FakeBangumi(reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.calendar() },
      )
      assertEquals("https://next.bgm.tv/p1/calendar", fake.requests.single().url)
    }
  }

  /**
   * AC-95: the collection carries `SlimSubject.date` as a partial release date; a missing or
   * unreadable date is absent and never fails the rest of the list.
   */
  @Test
  fun collectionCarriesEachWorksReleaseDateAndIgnoresABadOne() {
    val body =
      """
      {"total": 4, "limit": 50, "offset": 0, "data": [
        {"subject_id": 1, "type": 2, "ep_status": 1, "updated_at": "2026-01-01T00:00:00Z",
         "subject": {"id": 1, "name": "A", "name_cn": "", "date": "2020-04-02"}},
        {"subject_id": 2, "type": 2, "ep_status": 1, "updated_at": "2026-01-01T00:00:00Z",
         "subject": {"id": 2, "name": "B", "name_cn": ""}},
        {"subject_id": 3, "type": 2, "ep_status": 1, "updated_at": "2026-01-01T00:00:00Z",
         "subject": {"id": 3, "name": "C", "name_cn": "", "date": "not-a-date"}},
        {"subject_id": 4, "type": 2, "ep_status": 1, "updated_at": "2026-01-01T00:00:00Z",
         "subject": {"id": 4, "name": "D", "name_cn": "", "date": "2021"}}
      ]}
      """
        .trimIndent()
    val fake =
      FakeBangumi(
        Reply.Http(HttpStatusCode.OK, fixture("me.json")),
        Reply.Http(HttpStatusCode.OK, body),
      )

    val entries = ok(runBlocking { fake.tracker.collection(TOKEN, Kind.ANIME) })

    assertEquals(listOf("1", "2", "3", "4"), entries.map { it.remoteId })
    assertEquals(ReleaseDate(2020, 4, 2), entries[0].releaseDate)
    assertEquals(null, entries[1].releaseDate)
    assertEquals(null, entries[2].releaseDate)
    assertEquals(ReleaseDate(2021), entries[3].releaseDate)
  }

  /**
   * AC-95: a `SlimSubject.date` sent as a number, object, array or boolean reads as absent and
   * never fails the collection list; the dated entries beside it survive.
   */
  @Test
  fun collectionReadsWrongJsonDateTypesAsAbsentAndKeepsTheRest() {
    val body =
      """
      {"total": 6, "limit": 50, "offset": 0, "data": [
        {"subject_id": 1, "type": 2, "ep_status": 1, "updated_at": "2026-01-01T00:00:00Z",
         "subject": {"id": 1, "name": "A", "name_cn": "", "date": "2020-04-02"}},
        {"subject_id": 2, "type": 2, "ep_status": 1, "updated_at": "2026-01-01T00:00:00Z",
         "subject": {"id": 2, "name": "B", "name_cn": "", "date": 20200402}},
        {"subject_id": 3, "type": 2, "ep_status": 1, "updated_at": "2026-01-01T00:00:00Z",
         "subject": {"id": 3, "name": "C", "name_cn": "", "date": {"year": 2020}}},
        {"subject_id": 4, "type": 2, "ep_status": 1, "updated_at": "2026-01-01T00:00:00Z",
         "subject": {"id": 4, "name": "D", "name_cn": "", "date": ["2020-04-02"]}},
        {"subject_id": 5, "type": 2, "ep_status": 1, "updated_at": "2026-01-01T00:00:00Z",
         "subject": {"id": 5, "name": "E", "name_cn": "", "date": true}},
        {"subject_id": 6, "type": 2, "ep_status": 1, "updated_at": "2026-01-01T00:00:00Z",
         "subject": {"id": 6, "name": "F", "name_cn": "", "date": "2022-09-03"}}
      ]}
      """
        .trimIndent()
    val fake =
      FakeBangumi(
        Reply.Http(HttpStatusCode.OK, fixture("me.json")),
        Reply.Http(HttpStatusCode.OK, body),
      )

    val entries = ok(runBlocking { fake.tracker.collection(TOKEN, Kind.ANIME) })

    assertEquals(listOf("1", "2", "3", "4", "5", "6"), entries.map { it.remoteId })
    assertEquals(ReleaseDate(2020, 4, 2), entries[0].releaseDate)
    assertEquals(null, entries[1].releaseDate)
    assertEquals(null, entries[2].releaseDate)
    assertEquals(null, entries[3].releaseDate)
    assertEquals(null, entries[4].releaseDate)
    assertEquals(ReleaseDate(2022, 9, 3), entries[5].releaseDate)
  }

  private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

  /** A result the test expects to have succeeded, failing the test rather than casting. */
  private fun <T> ok(result: TrackerResult<T>): T =
    when (result) {
      is TrackerResult.Ok -> result.value
      is TrackerResult.Failed -> error("expected an answer, got ${result.failure}")
    }
}
