package com.azusachino.hako.trackers

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.CandidateFacts
import com.azusachino.hako.core.model.Kind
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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every operation against Hardcover's GraphQL API, on a `MockEngine`: the request it sends and the
 * result it maps back. The expected queries are written from the published `schema.graphql` and the
 * pages under `docs.hardcover.app/api/`, not recorded from a real account.
 */
class HardcoverTrackerTest {
  @Test
  fun viewerAsksForTheAccountBehindTheToken() {
    val fake = FakeHardcover(Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")))
    val result = runBlocking { fake.tracker.viewer(TOKEN) }

    assertEquals(TrackerResult.Ok(Viewer("TestReader")), result)
    assertRequest(fake.requests.single(), VIEWER_QUERY, "{}")
  }

  /** A pasted token may still hold its `Bearer ` prefix; the header adds one, never two. */
  @Test
  fun viewerAcceptsATokenThatKeepsItsBearerPrefix() {
    val fake = FakeHardcover(Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")))
    val result = runBlocking { fake.tracker.viewer("Bearer $TOKEN") }

    assertEquals(TrackerResult.Ok(Viewer("TestReader")), result)
    assertRequest(fake.requests.single(), VIEWER_QUERY, "{}")
  }

  @Test
  fun viewerMapsEveryFailure() {
    hardcoverFailures.forEach { (reply, expected) ->
      val fake = FakeHardcover(reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.viewer(TOKEN) },
      )
      assertRequest(fake.requests.single(), VIEWER_QUERY, "{}")
    }
  }

  /** A title is found by `search`, then read back as books: its ids alone name no title. */
  @Test
  fun searchAsksForBooksByTitleAndThenForTheirNames() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("search.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("books.json")),
      )
    val result = runBlocking { fake.tracker.search(TOKEN, Kind.BOOK, "dune") }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          // AC-26: the result carries the book's cover and its own title as `Titles.original`.
          Candidate(
            "101",
            "Dune",
            "Frank Herbert",
            coverUrl = "https://assets.hardcover.app/cover/101/dune.jpg",
            titles = Titles(original = "Dune"),
            year = 1965,
          ),
          // A book Hardcover holds no image for is still a result, with a null cover.
          Candidate(
            "102",
            "Dune Messiah",
            "Frank Herbert",
            titles = Titles(original = "Dune Messiah"),
            year = 1969,
          ),
        ),
      ),
      result,
    )
    assertRequest(fake.requests[0], SEARCH_QUERY, """{"query": "dune", "perPage": 20}""")
    assertRequest(fake.requests[1], BOOKS_QUERY, """{"ids": [101, 102]}""")
  }

  /** An ISBN names editions, and an edition names the work; the year stands in with no author. */
  @Test
  fun searchOfAnIsbnAsksEditionsAndKeepsEachWorkOnce() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("editions-isbn.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("books-isbn.json")),
      )
    val result = runBlocking { fake.tracker.search(TOKEN, Kind.BOOK, "978-0-441-01359-3") }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          // A response with no `image` still parses: the cover is null, the title still maps.
          Candidate(
            "101",
            "Dune",
            "Frank Herbert",
            titles = Titles(original = "Dune"),
            year = 1965,
          ),
          Candidate(
            "103",
            "A Book With No Author Listed",
            "1974",
            titles = Titles(original = "A Book With No Author Listed"),
            year = 1974,
          ),
        ),
      ),
      result,
    )
    assertRequest(fake.requests[0], EDITIONS_QUERY, """{"isbns": ["9780441013593"]}""")
    assertRequest(fake.requests[1], BOOKS_QUERY, """{"ids": [101, 103]}""")
  }

  /** The brief's candidate data: a book's `pages` is the item's `total`. */
  @Test
  fun searchCarriesABooksPageCount() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("search.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("books-pages.json")),
      )
    val result = runBlocking { fake.tracker.search(TOKEN, Kind.BOOK, "dune") }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          Candidate(
            "101",
            "Dune",
            "Frank Herbert",
            total = 412,
            titles = Titles(original = "Dune"),
            year = 1965,
          ),
        ),
      ),
      result,
    )
    assertRequest(fake.requests[1], BOOKS_QUERY, """{"ids": [101, 102]}""")
  }

  /** AC-7's other direction: a picked book's page count and the ISBN its editions carry. */
  @Test
  fun factsReadABooksPagesAndTheIsbnOfItsEditions() {
    val fake = FakeHardcover(Reply.Http(HttpStatusCode.OK, fixtureHardcover("facts.json")))
    val result = runBlocking { fake.tracker.facts(TOKEN, "101") }

    assertEquals(
      TrackerResult.Ok(CandidateFacts(total = 412, isbn = "9780441013593")),
      result,
    )
    assertRequest(fake.requests.single(), FACTS_QUERY, """{"id": 101}""")
  }

  /** AC-90: the detail page's read, spoilers and content warnings left out of the tags. */
  @Test
  fun subjectReadsABooksDisplayFacts() {
    val fake = FakeHardcover(Reply.Http(HttpStatusCode.OK, fixtureHardcover("subject.json")))
    val result = runBlocking { fake.tracker.subject(TOKEN, "101") }

    assertEquals(
      TrackerResult.Ok(
        SubjectDetail(
          summary = "An invented book's summary.",
          tags = listOf("Fantasy", "reflective"),
          date = "2001-02-03",
          platform = null,
          score = 4.1,
          totalEpisodes = null,
        ),
      ),
      result,
    )
    assertRequest(fake.requests.single(), SUBJECT_QUERY, """{"id": 101}""")
  }

  @Test
  fun subjectReadsABookWithNothingSetAsAbsentFacts() {
    val fake = FakeHardcover(Reply.Http(HttpStatusCode.OK, fixtureHardcover("subject-bare.json")))

    assertEquals(
      TrackerResult.Ok(SubjectDetail("", emptyList(), null, null, null, null)),
      runBlocking { fake.tracker.subject(TOKEN, "101") },
    )
  }

  @Test
  fun subjectAnswersEveryFailureAsItsOwn() {
    hardcoverFailures.forEach { (reply, failure) ->
      val fake = FakeHardcover(reply)

      assertEquals(failure, runBlocking { fake.tracker.subject(TOKEN, "101") }.failureOrNull())
      assertEquals(1, fake.requests.size)
    }
  }

  /**
   * AC-90: a display field Hardcover sends in another type reads as absent, and the fields beside
   * it still show.
   */
  @Test
  fun subjectReadsAMistypedFieldAsAbsentBesideTheValidOnes() {
    val tag =
      """{ "spoiler_ratio": 0.0, "tag": { "tag": "Fantasy", "tag_category": { "category": "Genre" } } }"""
    val cases =
      listOf(
        """{ "description": { "text": 7 }, "release_date": "2001-02-03", "rating": 4.0526, "taggable_counts": [$tag] }""" to
          SubjectDetail("", listOf("Fantasy"), "2001-02-03", null, 4.1, null),
        """{ "description": "An invented book's summary.", "release_date": 20010203, "rating": 4.0526, "taggable_counts": [$tag] }""" to
          SubjectDetail(
            "An invented book's summary.",
            listOf("Fantasy"),
            null,
            null,
            4.1,
            null,
          ),
        """{ "description": "An invented book's summary.", "release_date": "2001-02-03", "rating": { "average": 4.1 }, "taggable_counts": [$tag] }""" to
          SubjectDetail(
            "An invented book's summary.",
            listOf("Fantasy"),
            "2001-02-03",
            null,
            null,
            null,
          ),
      )
    cases.forEach { (book, expected) ->
      val fake = FakeHardcover(Reply.Http(HttpStatusCode.OK, """{"data":{"books":[$book]}}"""))

      assertEquals(TrackerResult.Ok(expected), runBlocking { fake.tracker.subject(TOKEN, "101") })
    }
  }

  /**
   * AC-90: one bad tag drops that tag alone — a tag with no readable name, an entry that is not a
   * tag, a spoiler too widely marked and a content warning all sit between good tags.
   */
  @Test
  fun subjectDropsABadTagBetweenGoodOnes() {
    val body =
      """{"data":{"books":[{"description":{"text":7},"taggable_counts":[
        { "spoiler_ratio": 0.0, "tag": { "tag": "Fantasy", "tag_category": { "category": "Genre" } } },
        { "spoiler_ratio": 0.0, "tag": { "tag": 9, "tag_category": { "category": "Genre" } } },
        "not a tag",
        { "spoiler_ratio": 0.9, "tag": { "tag": "Twist ending", "tag_category": { "category": "Tag" } } },
        { "spoiler_ratio": 0.0, "tag": { "tag": "Violence", "tag_category": { "category": "ContentWarning" } } },
        { "spoiler_ratio": 0.0, "tag": { "tag": "reflective" } }
      ]}]}}"""
    val fake = FakeHardcover(Reply.Http(HttpStatusCode.OK, body))

    assertEquals(
      TrackerResult.Ok(
        SubjectDetail(
          summary = "",
          tags = listOf("Fantasy", "reflective"),
          date = null,
          platform = null,
          score = null,
          totalEpisodes = null,
        ),
      ),
      runBlocking { fake.tracker.subject(TOKEN, "101") },
    )
  }

  /**
   * AC-90: a number sent as text reads as its number, for `rating` and for a tag's spoiler mark.
   */
  @Test
  fun subjectReadsANumberSentAsTextAsItsNumber() {
    val body =
      """{"data":{"books":[{"description":"An invented book's summary.","release_date":"2001-02-03","rating":"4.0526","taggable_counts":[
        { "spoiler_ratio": "0.0", "tag": { "tag": "Fantasy", "tag_category": { "category": "Genre" } } },
        { "spoiler_ratio": "0.9", "tag": { "tag": "Twist ending", "tag_category": { "category": "Tag" } } }
      ]}]}}"""
    val fake = FakeHardcover(Reply.Http(HttpStatusCode.OK, body))

    assertEquals(
      TrackerResult.Ok(
        SubjectDetail(
          summary = "An invented book's summary.",
          tags = listOf("Fantasy"),
          date = "2001-02-03",
          platform = null,
          score = 4.1,
          totalEpisodes = null,
        ),
      ),
      runBlocking { fake.tracker.subject(TOKEN, "101") },
    )
  }

  /**
   * AC-90: a tag whose spoiler or warning mark is present but unreadable is dropped, never shown; a
   * missing or null mark still shows the tag.
   */
  @Test
  fun subjectDropsATagWhoseSpoilerOrWarningMarkIsUnreadable() {
    val body =
      """{"data":{"books":[{"taggable_counts":[
        { "spoiler_ratio": 0.0, "tag": { "tag": "Fantasy", "tag_category": { "category": "Genre" } } },
        { "spoiler_ratio": { "ratio": 0.0 }, "tag": { "tag": "BadSpoilerObject", "tag_category": { "category": "Genre" } } },
        { "spoiler_ratio": true, "tag": { "tag": "BadSpoilerBoolean", "tag_category": { "category": "Genre" } } },
        { "spoiler_ratio": null, "tag": { "tag": "NullSpoiler", "tag_category": { "category": "Genre" } } },
        { "tag": { "tag": "NoSpoilerMark", "tag_category": { "category": "Genre" } } },
        { "spoiler_ratio": 0.0, "tag": { "tag": "BadCategoryObject", "tag_category": 4 } },
        { "spoiler_ratio": 0.0, "tag": { "tag": "BadCategoryName", "tag_category": { "category": 7 } } },
        { "spoiler_ratio": 0.0, "tag": { "tag": "NullCategory" } }
      ]}]}}"""
    val fake = FakeHardcover(Reply.Http(HttpStatusCode.OK, body))

    assertEquals(
      TrackerResult.Ok(
        SubjectDetail(
          summary = "",
          tags = listOf("Fantasy", "NullSpoiler", "NoSpoilerMark", "NullCategory"),
          date = null,
          platform = null,
          score = null,
          totalEpisodes = null,
        ),
      ),
      runBlocking { fake.tracker.subject(TOKEN, "101") },
    )
  }

  /**
   * AC-90: the lenient read covers the book's fields only; a GraphQL `errors` answer still fails.
   */
  @Test
  fun subjectStillFailsWhenHardcoverAnswersErrorsBesideABook() {
    val body =
      """{"errors":[{"message":"field 'nope' not found in type: 'query_root'"}],"data":{"books":[{"description":{"text":7}}]}}"""
    val fake = FakeHardcover(Reply.Http(HttpStatusCode.OK, body))

    assertEquals(
      TrackerResult.Failed(TrackerFailure.Rejected("field 'nope' not found in type: 'query_root'")),
      runBlocking { fake.tracker.subject(TOKEN, "101") },
    )
  }

  /** AC-90: an answer with no `books` at all is still a bad answer. */
  @Test
  fun subjectWithNoBooksStillFails() {
    listOf("""{"data":{}}""", """{"data":{"books":[]}}""").forEach { body ->
      val fake = FakeHardcover(Reply.Http(HttpStatusCode.OK, body))

      assertEquals(
        TrackerResult.Failed(TrackerFailure.BadAnswer(200)),
        runBlocking { fake.tracker.subject(TOKEN, "101") },
      )
    }
  }

  @Test
  fun searchWithNoResultsAsksForNoBooks() {
    val fake = FakeHardcover(Reply.Http(HttpStatusCode.OK, fixtureHardcover("search-empty.json")))

    assertEquals(
      TrackerResult.Ok(emptyList<Candidate>()),
      runBlocking { fake.tracker.search(TOKEN, Kind.BOOK, "no such book") },
    )
    assertRequest(
      fake.requests.single(),
      SEARCH_QUERY,
      """{"query": "no such book", "perPage": 20}""",
    )
  }

  /** Hardcover's own search refusal is a rejected request, never an empty result. */
  @Test
  fun searchRefusedByHardcoverIsRejected() {
    val fake = FakeHardcover(Reply.Http(HttpStatusCode.OK, fixtureHardcover("search-error.json")))

    assertEquals(
      TrackerResult.Failed(TrackerFailure.Rejected("query must be at least 2 characters")),
      runBlocking { fake.tracker.search(TOKEN, Kind.BOOK, "a") },
    )
    assertRequest(fake.requests.single(), SEARCH_QUERY, """{"query": "a", "perPage": 20}""")
  }

  /** Hardcover carries books, so another kind is empty and costs no request (`docs/intent.md`). */
  @Test
  fun searchOfSomethingThatIsNotABookAsksNothing() {
    val fake = FakeHardcover()

    for (kind in listOf(Kind.ANIME, Kind.MANGA)) {
      assertEquals(
        TrackerResult.Ok(emptyList<Candidate>()),
        runBlocking { fake.tracker.search(TOKEN, kind, "frieren") },
      )
    }
    assertTrue(fake.requests.isEmpty())
  }

  /**
   * AC-59's other side: Hardcover's docs put the `authorization` header on every request
   * (<https://docs.hardcover.app/api/getting-started/>), so a blank token rides along and the API
   * refuses it — search is not public there.
   */
  @Test
  fun searchWithoutATokenStillSendsTheHeaderAndIsSignedOut() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.Unauthorized, fixtureHardcover("error-invalid-token.json")),
      )
    val result = runBlocking { fake.tracker.search(BLANK_TOKEN, Kind.BOOK, "dune") }

    assertEquals(TrackerResult.Failed(TrackerFailure.Unauthorized), result)
    assertEquals("Bearer ", fake.requests.single().authorization)
  }

  @Test
  fun searchMapsEveryFailure() {
    hardcoverFailures.forEach { (reply, expected) ->
      val fake = FakeHardcover(reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.search(TOKEN, Kind.BOOK, "dune") },
      )
      assertRequest(fake.requests.single(), SEARCH_QUERY, """{"query": "dune", "perPage": 20}""")
    }
  }

  @Test
  fun readAsksTheViewersOwnShelfRowForTheBook() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("user-book.json")),
      )
    val result = runBlocking { fake.tracker.read(TOKEN, "101") }

    assertEquals(
      TrackerResult.Ok(
        RemoteEntry(
          remoteId = "101",
          status = Status.CURRENT,
          progress = 142,
          updatedAt = Instant.parse("2026-01-02T03:04:05Z"),
          title = "A Shelf Book",
          // AC-26: the row's own `book` carries the cover and the title.
          coverUrl = "https://assets.hardcover.app/cover/101/a-shelf-book.jpg",
          titles = Titles(original = "A Shelf Book"),
          // Rule 14's guard 4: the work's `pages` and its first edition's ISBN (AC-68).
          total = 412,
          isbn = "9781234567890",
        ),
      ),
      result,
    )
    assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
    assertRequest(fake.requests[1], USER_BOOK_QUERY, """{"userId": 4321, "bookId": 101}""")
  }

  @Test
  fun readAsksTheViewerOncePerToken() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("user-book.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("user-book.json")),
      )
    runBlocking {
      fake.tracker.read(TOKEN, "101")
      fake.tracker.read(TOKEN, "101")
    }

    assertEquals(3, fake.requests.size)
    assertEquals(1, fake.requests.count { it.body.contains("Viewer") })
    assertRequest(fake.requests[1], USER_BOOK_QUERY, """{"userId": 4321, "bookId": 101}""")
    assertRequest(fake.requests[2], USER_BOOK_QUERY, """{"userId": 4321, "bookId": 101}""")
  }

  /** Rule 11: a book the shelf has not got is `Ok(null)`, not a failure. */
  @Test
  fun readOfABookOffTheShelfIsMissing() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("user-book-missing.json")),
      )

    assertEquals(TrackerResult.Ok(null), runBlocking { fake.tracker.read(TOKEN, "101") })
    assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
    assertRequest(fake.requests[1], USER_BOOK_QUERY, """{"userId": 4321, "bookId": 101}""")
  }

  /**
   * `status_id` 6 is Ignored, which is not one of the local statuses: the book is not tracked, so
   * it reads as no entry instead of as a status the app would then write back.
   */
  @Test
  fun readOfAnIgnoredBookIsNotTracked() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("user-book-ignored.json")),
      )

    assertEquals(TrackerResult.Ok(null), runBlocking { fake.tracker.read(TOKEN, "101") })
    assertRequest(fake.requests[1], USER_BOOK_QUERY, """{"userId": 4321, "bookId": 101}""")
  }

  @Test
  fun readMapsEveryFailure() {
    hardcoverFailures.forEach { (reply, expected) ->
      val fake =
        FakeHardcover(Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")), reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.read(TOKEN, "101") },
      )
      assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
      assertRequest(fake.requests[1], USER_BOOK_QUERY, """{"userId": 4321, "bookId": 101}""")
    }
  }

  /** Hardcover ids are numbers; anything else is a rejected request, never a crash. */
  @Test
  fun readRefusesAnIdThatIsNotANumberWithoutARequest() {
    val fake = FakeHardcover()

    val result = runBlocking { fake.tracker.read(TOKEN, "dune") }

    assertEquals(TrackerFailure.Rejected::class.java, result.failureOrNull()?.javaClass)
    assertTrue(fake.requests.isEmpty())
  }

  /** No shelf row: the row is inserted with the status, and the read it starts takes the pages. */
  @Test
  fun writeCreatesTheShelfRowAndWritesTheStartOfARead() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("user-book-missing.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("insert-user-book.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("update-read.json")),
      )
    val result = runBlocking { fake.tracker.write(TOKEN, "101", Kind.BOOK, Status.CURRENT, 3) }

    assertEquals(TrackerResult.Ok(Unit), result)
    assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
    assertRequest(fake.requests[1], USER_BOOK_QUERY, """{"userId": 4321, "bookId": 101}""")
    assertRequest(fake.requests[2], INSERT_USER_BOOK, """{"bookId": 101, "statusId": 2}""")
    assertRequest(fake.requests[3], UPDATE_READ, """{"id": 78, "progressPages": 3}""")
  }

  @Test
  fun writeUpdatesTheStatusAndTheReadsPagesOnAnExistingRow() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("user-book.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("update-user-book.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("update-read.json")),
      )
    val result = runBlocking { fake.tracker.write(TOKEN, "101", Kind.BOOK, Status.PAUSED, 120) }

    assertEquals(TrackerResult.Ok(Unit), result)
    assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
    assertRequest(fake.requests[1], USER_BOOK_QUERY, """{"userId": 4321, "bookId": 101}""")
    assertRequest(fake.requests[2], UPDATE_USER_BOOK, """{"id": 9001, "statusId": 4}""")
    assertRequest(fake.requests[3], UPDATE_READ, """{"id": 77, "progressPages": 120}""")
  }

  /** Rule 6: a status owed alone is written alone, and a book not on the shelf is still added. */
  @Test
  fun writeSendsOnlyTheStatusWhenNoPagesAreOwed() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("user-book-missing.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("insert-user-book.json")),
      )
    val result = runBlocking { fake.tracker.write(TOKEN, "101", Kind.BOOK, Status.DROPPED, null) }

    assertEquals(TrackerResult.Ok(Unit), result)
    assertEquals(3, fake.requests.size)
    assertRequest(fake.requests[2], INSERT_USER_BOOK, """{"bookId": 101, "statusId": 5}""")
  }

  @Test
  fun writeSendsOnlyThePagesWhenNoStatusIsOwed() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("user-book.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("update-read.json")),
      )
    val result = runBlocking { fake.tracker.write(TOKEN, "101", Kind.BOOK, null, 150) }

    assertEquals(TrackerResult.Ok(Unit), result)
    assertEquals(3, fake.requests.size)
    assertRequest(fake.requests[2], UPDATE_READ, """{"id": 77, "progressPages": 150}""")
  }

  /** A row added straight to a shelf has no read; the pages start one. */
  @Test
  fun writeStartsAReadWhenTheShelfRowHasNone() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("user-book-no-read.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("insert-read.json")),
      )
    val result = runBlocking { fake.tracker.write(TOKEN, "101", Kind.BOOK, null, 12) }

    assertEquals(TrackerResult.Ok(Unit), result)
    assertEquals(3, fake.requests.size)
    assertRequest(fake.requests[2], INSERT_READ, """{"userBookId": 9001, "progressPages": 12}""")
  }

  @Test
  fun writeOfNothingIsNotARequest() {
    val fake = FakeHardcover()

    val result = runBlocking { fake.tracker.write(TOKEN, "101", Kind.BOOK, null, null) }

    assertEquals(TrackerResult.Ok(Unit), result)
    assertTrue(fake.requests.isEmpty())
  }

  /** `docs/intent.md`'s tracker table: Hardcover has books only, so another kind is refused. */
  @Test
  fun writeRefusesAKindHardcoverDoesNotCarryWithoutARequest() {
    val fake = FakeHardcover()

    for (kind in listOf(Kind.ANIME, Kind.MANGA)) {
      val thrown =
        assertThrows(IllegalArgumentException::class.java) {
          runBlocking { fake.tracker.write(TOKEN, "101", kind, Status.CURRENT, 3) }
        }
      assertTrue(thrown.message.orEmpty().contains("books only"))
    }
    assertTrue(fake.requests.isEmpty())
  }

  /** A mutation's own `error` field is rule 10's rejected case, not a silent success. */
  @Test
  fun writeOfAMutationHardcoverRefusesIsRejected() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("user-book-missing.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("mutation-error.json")),
      )
    val result = runBlocking { fake.tracker.write(TOKEN, "101", Kind.BOOK, Status.CURRENT, 3) }

    assertEquals(
      TrackerResult.Failed(TrackerFailure.Rejected("Book 101 could not be added")),
      result,
    )
    assertRequest(fake.requests[2], INSERT_USER_BOOK, """{"bookId": 101, "statusId": 2}""")
  }

  @Test
  fun writeMapsEveryFailure() {
    hardcoverFailures.forEach { (reply, expected) ->
      val fake =
        FakeHardcover(Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")), reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.write(TOKEN, "101", Kind.BOOK, Status.CURRENT, 3) },
      )
      assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
      assertRequest(fake.requests[1], USER_BOOK_QUERY, """{"userId": 4321, "bookId": 101}""")
    }
  }

  @Test
  fun collectionReadsTheViewersShelfPageByPage() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("collection-page.json")),
      )
    val result = runBlocking { fake.tracker.collection(TOKEN, Kind.BOOK) }

    assertEquals(
      TrackerResult.Ok(
        listOf(
          RemoteEntry(
            "101",
            Status.COMPLETED,
            412,
            Instant.parse("2026-01-02T03:04:05Z"),
            title = "Book 101",
            coverUrl = "https://assets.hardcover.app/cover/101/book-101.jpg",
            titles = Titles(original = "Book 101"),
            total = 500,
            isbn = "9781234567897",
          ),
          // A book only added to the shelf has no read, so it has no page count either, no cover
          // and no edition; it is still a collection entry.
          RemoteEntry(
            "102",
            Status.PLANNING,
            null,
            Instant.parse("2026-01-03T03:04:05Z"),
            title = "Book 102",
            titles = Titles(original = "Book 102"),
          ),
        ),
      ),
      result,
    )
    assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
    assertRequest(
      fake.requests[1],
      COLLECTION_QUERY,
      """{"userId": 4321, "limit": 100, "offset": 0}""",
    )
  }

  /** A full page means there may be more: the next one asks again from where the last ended. */
  @Test
  fun collectionPagesUntilAPageComesBackShort() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")),
        Reply.Http(HttpStatusCode.OK, collectionPage(count = 100, firstBookId = 1000)),
        Reply.Http(HttpStatusCode.OK, collectionPage(count = 2, firstBookId = 2000)),
      )
    val result = runBlocking { fake.tracker.collection(TOKEN, Kind.BOOK) }

    assertTrue(result is TrackerResult.Ok)
    val entries = (result as TrackerResult.Ok<List<RemoteEntry>>).value
    assertEquals(102, entries.size)
    assertEquals("1000", entries.first().remoteId)
    assertEquals("2001", entries.last().remoteId)
    assertEquals(3, fake.requests.size)
    assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
    assertRequest(
      fake.requests[1],
      COLLECTION_QUERY,
      """{"userId": 4321, "limit": 100, "offset": 0}""",
    )
    assertRequest(
      fake.requests[2],
      COLLECTION_QUERY,
      """{"userId": 4321, "limit": 100, "offset": 100}""",
    )
  }

  /** A row Hardcover calls Ignored is not a local status, so a pull leaves it out. */
  @Test
  fun collectionLeavesAnIgnoredRowOut() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("user-book-ignored.json")),
      )

    assertEquals(
      TrackerResult.Ok(emptyList<RemoteEntry>()),
      runBlocking { fake.tracker.collection(TOKEN, Kind.BOOK) },
    )
    assertRequest(
      fake.requests[1],
      COLLECTION_QUERY,
      """{"userId": 4321, "limit": 100, "offset": 0}""",
    )
  }

  /**
   * A row whose `book` carries neither `title` nor `image` is still an entry: the cover stays null
   * and the titles stay empty, rather than the whole pull failing over display data (AC-26).
   */
  @Test
  fun collectionKeepsARowWhoseBookHasNoTitleOrCover() {
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")),
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("collection-no-cover.json")),
      )

    assertEquals(
      TrackerResult.Ok(
        listOf(
          RemoteEntry(
            "105",
            Status.COMPLETED,
            7,
            Instant.parse("2026-01-04T03:04:05Z"),
            title = null,
            coverUrl = null,
            titles = Titles(),
          ),
        ),
      ),
      runBlocking { fake.tracker.collection(TOKEN, Kind.BOOK) },
    )
    assertRequest(
      fake.requests[1],
      COLLECTION_QUERY,
      """{"userId": 4321, "limit": 100, "offset": 0}""",
    )
  }

  @Test
  fun collectionMapsEveryFailure() {
    hardcoverFailures.forEach { (reply, expected) ->
      val fake =
        FakeHardcover(Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")), reply)
      assertEquals(
        TrackerResult.Failed(expected),
        runBlocking { fake.tracker.collection(TOKEN, Kind.BOOK) },
      )
      assertRequest(fake.requests[0], VIEWER_QUERY, "{}")
      assertRequest(
        fake.requests[1],
        COLLECTION_QUERY,
        """{"userId": 4321, "limit": 100, "offset": 0}""",
      )
    }
  }

  @Test
  fun collectionOfAKindHardcoverDoesNotCarryIsRefused() {
    val fake = FakeHardcover()

    for (kind in listOf(Kind.ANIME, Kind.MANGA)) {
      val thrown =
        assertThrows(IllegalArgumentException::class.java) {
          runBlocking { fake.tracker.collection(TOKEN, kind) }
        }
      assertTrue(thrown.message.orEmpty().contains("books only"))
    }
    assertTrue(fake.requests.isEmpty())
  }

  /**
   * AC-95: `books.release_date` reaches the collection entry, read as leniently as `subject` reads
   * it — a mistyped, malformed or absent date is absent and the list survives.
   */
  @Test
  fun collectionCarriesEachBooksReleaseDateLeniently() {
    val body =
      """
      {"data": {"user_books": [
        {"id": 1, "book_id": 1, "status_id": 3, "updated_at": "2026-01-02T03:04:05+00:00",
         "book": {"title": "A", "release_date": "2020-04-02"}, "user_book_reads": []},
        {"id": 2, "book_id": 2, "status_id": 3, "updated_at": "2026-01-02T03:04:05+00:00",
         "book": {"title": "B", "release_date": 20200402}, "user_book_reads": []},
        {"id": 3, "book_id": 3, "status_id": 3, "updated_at": "2026-01-02T03:04:05+00:00",
         "book": {"title": "C", "release_date": "not-a-date"}, "user_book_reads": []},
        {"id": 4, "book_id": 4, "status_id": 3, "updated_at": "2026-01-02T03:04:05+00:00",
         "book": {"title": "D"}, "user_book_reads": []}
      ]}}
      """
        .trimIndent()
    val fake =
      FakeHardcover(
        Reply.Http(HttpStatusCode.OK, fixtureHardcover("viewer.json")),
        Reply.Http(HttpStatusCode.OK, body),
      )

    val result = runBlocking { fake.tracker.collection(TOKEN, Kind.BOOK) }
    val entries = (result as TrackerResult.Ok<List<RemoteEntry>>).value

    assertEquals(listOf("1", "2", "3", "4"), entries.map { it.remoteId })
    assertEquals(ReleaseDate(2020, 4, 2), entries[0].releaseDate)
    assertEquals(null, entries[1].releaseDate)
    assertEquals(null, entries[2].releaseDate)
    assertEquals(null, entries[3].releaseDate)
  }

  /**
   * The questions every request answers: a `POST` to the GraphQL endpoint, the token, JSON, a
   * User-Agent without personal data, and the query text and variables the operation documents.
   */
  private fun assertRequest(request: Recorded, query: String, variables: String) {
    assertEquals("POST", request.method)
    assertEquals("https://api.hardcover.app/v1/graphql", request.url)
    assertEquals("Bearer $TOKEN", request.authorization)
    assertEquals("hako-android/0.1.0", request.userAgent)
    assertTrue(request.isJson)
    val body = Json.parseToJsonElement(request.body).jsonObject
    assertEquals(query.normalized(), body.getValue("query").jsonPrimitive.content.normalized())
    assertEquals(json(variables), body.getValue("variables"))
  }

  private fun String.normalized(): String = trim().replace(WHITESPACE, " ")

  private fun TrackerResult<*>.failureOrNull(): TrackerFailure? =
    (this as? TrackerResult.Failed)?.failure
}

private val SUBJECT_QUERY =
  """
  query Subject(${'$'}id: Int!) {
    books(where: {id: {_eq: ${'$'}id}}) {
      description
      release_date
      rating
      taggable_counts(order_by: {count: desc}, limit: 30) {
        spoiler_ratio
        tag {
          tag
          tag_category {
            category
          }
        }
      }
    }
  }
  """

private val WHITESPACE = Regex("\\s+")

private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

/** A page of `user_books` rows as the docs shape them, so a full page can be written by hand. */
private fun collectionPage(count: Int, firstBookId: Int): String {
  val rows =
    (0 until count).joinToString(",\n") { index ->
      val bookId = firstBookId + index
      """
      {
        "id": ${bookId + 50000},
        "book_id": $bookId,
        "status_id": 3,
        "updated_at": "2026-01-02T03:04:05+00:00",
        "book": { "title": "Book $bookId" },
        "user_book_reads": [
          {
            "id": ${bookId + 70000},
            "progress_pages": 5
          }
        ]
      }
      """
        .trimIndent()
        .prependIndent("    ")
    }
  return """
    {
      "data": {
        "user_books": [
    $rows
        ]
      }
    }
    """
    .trimIndent()
}

/** `me { id username }`: the account a token belongs to, as a one-element array. */
private val VIEWER_QUERY = "query Viewer { me { id username } }"

/** `search(query:, query_type: "Book", per_page:, page:)`: book ids and Typesense's own refusal. */
private val SEARCH_QUERY =
  "query Search(\$query: String!, \$perPage: Int!) { search(query: \$query, query_type: \"Book\", " +
    "per_page: \$perPage, page: 1) { ids error } }"

/** `editions`: the works an ISBN belongs to, both spellings of the identifier. */
private val EDITIONS_QUERY =
  "query EditionsByIsbn(\$isbns: [String!]!) { editions(where: {_or: [{isbn_13: {_in: \$isbns}}, " +
    "{isbn_10: {_in: \$isbns}}]}) { book_id } }"

/** `books`: the title a search id names, with its first contribution's author and release year. */
private val BOOKS_QUERY =
  "query Books(\$ids: [Int!]!) { books(where: {id: {_in: \$ids}}) { id title release_year pages " +
    "image { url } contributions(order_by: {id: asc}, limit: 1) { author { name } } } }"

/** `books` and `editions` for one work: its page count and the ISBNs its editions carry (AC-7). */
private val FACTS_QUERY =
  "query Facts(\$id: Int!) { books(where: {id: {_eq: \$id}}) { pages } " +
    "editions(where: {book_id: {_eq: \$id}}, order_by: {id: asc}, limit: 5) { isbn_13 isbn_10 } }"

/** `user_books` for one book: the viewer's own row, and the read its pages live on. */
private val USER_BOOK_QUERY =
  "query UserBook(\$userId: Int!, \$bookId: Int!) { user_books(where: {user_id: {_eq: \$userId}, " +
    "book_id: {_eq: \$bookId}}, limit: 1) { id book_id status_id updated_at " +
    "book { title release_date pages image { url } editions(order_by: {id: asc}, limit: 1) " +
    "{ isbn_13 isbn_10 } } user_book_reads(order_by: {id: desc}, limit: 1) " +
    "{ id progress_pages } } }"

/** `user_books` for the whole shelf, ordered by id so an offset is stable. */
private val COLLECTION_QUERY =
  "query Collection(\$userId: Int!, \$limit: Int!, \$offset: Int!) { user_books(" +
    "where: {user_id: {_eq: \$userId}}, order_by: {id: asc}, limit: \$limit, offset: \$offset) { " +
    "id book_id status_id updated_at book { title release_date pages image { url } " +
    "editions(order_by: {id: asc}, limit: 1) { isbn_13 isbn_10 } } " +
    "user_book_reads(order_by: {id: desc}, limit: 1) { id progress_pages } } }"

/** `insert_user_book`: the row, with the status only when one is owed. */
private val INSERT_USER_BOOK =
  "mutation InsertUserBook(\$bookId: Int!, \$statusId: Int) { insert_user_book(" +
    "object: {book_id: \$bookId, status_id: \$statusId}) { id error user_book { id book_id " +
    "status_id updated_at book { title release_date pages image { url } editions(order_by: {id: asc}, " +
    "limit: 1) { isbn_13 isbn_10 } } user_book_reads(order_by: {id: desc}, limit: 1) " +
    "{ id progress_pages } } } }"

/** `update_user_book`: the status of a row that already exists. */
private val UPDATE_USER_BOOK =
  "mutation UpdateUserBook(\$id: Int!, \$statusId: Int!) { update_user_book(id: \$id, " +
    "object: {status_id: \$statusId}) { id error user_book { id book_id status_id updated_at " +
    "book { title release_date pages image { url } editions(order_by: {id: asc}, limit: 1) " +
    "{ isbn_13 isbn_10 } } user_book_reads(order_by: {id: desc}, limit: 1) " +
    "{ id progress_pages } } } }"

/** `update_user_book_read`: the pages go on the read in progress. */
private val UPDATE_READ =
  "mutation UpdateUserBookRead(\$id: Int!, \$progressPages: Int!) { update_user_book_read(" +
    "id: \$id, object: {progress_pages: \$progressPages}) { id error user_book_read " +
    "{ id progress_pages } } }"

/** `insert_user_book_read`: a shelf row with no read starts one holding the pages. */
private val INSERT_READ =
  "mutation InsertUserBookRead(\$userBookId: Int!, \$progressPages: Int!) { insert_user_book_read(" +
    "user_book_id: \$userBookId, user_book_read: {progress_pages: \$progressPages}) { id error " +
    "user_book_read { id progress_pages } } }"
