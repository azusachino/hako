package com.azusachino.hako.add

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Titles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * AC-36's one rule, from its own side: the ISBN answers first for a book, then a name in common
 * once width, case, punctuation and spacing are gone, and two equally good candidates answer
 * nothing at all.
 */
class MatchTest {
  /** AC-36: a book's ISBN beats a title that also matched, because the ISBN names the edition. */
  @Test
  fun anIsbnEqualToThePicksWinsOverATitleThatAlsoMatched() {
    val picked = Candidate("1", "本", titles = Titles(original = "Hon", localized = "本"))
    val byTitle = Candidate("2", "Hon", titles = Titles(original = "Hon"))
    val byIsbn =
      Candidate(
        "3",
        "Different Edition",
        titles = Titles(original = "Betsu"),
        isbn = "978-4-04-100000-0",
      )

    val match = bestMatch(picked, listOf(byTitle, byIsbn), Kind.BOOK, isbn = "9784041000000")

    assertEquals(byIsbn, match)
  }

  /** AC-36: with no ISBN known, each of the pick's `Titles` fields can be the name in common. */
  @Test
  fun everyTitleFieldOfThePickCanCarryTheMatch() {
    val picked =
      Candidate(
        "1",
        "表示名",
        titles =
          Titles(
            original = "Original Name",
            localized = "本地名",
            romaji = "Romaji Name",
            english = "English Name",
          ),
      )

    listOf("Original Name", "本地名", "Romaji Name", "English Name").forEach { name ->
      val candidate = Candidate("2", "Display", titles = Titles(english = name))

      assertEquals(candidate, bestMatch(picked, listOf(candidate), Kind.ANIME))
    }
  }

  /** AC-36: the candidate's own display name is one of its names, so it can be the match too. */
  @Test
  fun aCandidatesDisplayTitleCanBeTheNameInCommon() {
    val picked = Candidate("1", "表示名", titles = Titles(original = "Sousou no Frieren"))
    val candidate = Candidate("2", "Sousou no Frieren")

    assertEquals(candidate, bestMatch(picked, listOf(candidate), Kind.ANIME))
  }

  /** AC-36's normalisation: case, full/half width, punctuation and spacing tell nothing apart. */
  @Test
  fun normalisationFoldsCaseWidthPunctuationAndSpacing() {
    val picked = Candidate("1", "表示名", titles = Titles(original = "Re:ZERO -Starting Life-"))
    val candidate = Candidate("2", "ＲＥ:ＺＥＲＯ　ＳＴＡＲＴＩＮＧ　ＬＩＦＥ")

    assertEquals(candidate, bestMatch(picked, listOf(candidate), Kind.ANIME))
    assertEquals("rezerostartinglife", normalizedName("Ｒｅ：ＺＥＲＯ　Starting Life"))
  }

  /** AC-36: two equally good candidates are not one answer, so the owner chooses. */
  @Test
  fun twoEquallyGoodCandidatesAreNoAnswer() {
    val picked = Candidate("1", "表示名", titles = Titles(original = "Hon"))
    val first = Candidate("2", "Hon")
    val second = Candidate("3", "ＨＯＮ")

    assertNull(bestMatch(picked, listOf(first, second), Kind.BOOK))
  }

  /** AC-36: the same ISBN on two candidates is the same tie: two editions, no answer. */
  @Test
  fun anIsbnTwoCandidatesCarryIsNoAnswer() {
    val picked = Candidate("1", "表示名", titles = Titles(original = "Hon"))
    val first = Candidate("2", "Hon", titles = Titles(original = "Hon"), isbn = "9784041000000")
    val second = Candidate("3", "Hon", isbn = "978-4-04-100000-0")

    assertNull(bestMatch(picked, listOf(first, second), Kind.BOOK, isbn = "9784041000000"))
  }

  /** AC-36's last tier: different names on every candidate answer nothing. */
  @Test
  fun noNameInCommonIsNoAnswer() {
    val picked = Candidate("1", "表示名", titles = Titles(original = "Sousou no Frieren"))
    val candidates = listOf(Candidate("2", "Some Other Show"), Candidate("3", "Another One"))

    assertNull(bestMatch(picked, candidates, Kind.ANIME))
  }

  /** AC-36: an ISBN is a book's identifier, so an anime pick never matches by one. */
  @Test
  fun anIsbnIsOnlyConsultedForABook() {
    val picked = Candidate("1", "表示名", titles = Titles(original = "Sousou no Frieren"))
    val candidate = Candidate("2", "Some Other Show", isbn = "9784041000000")

    assertNull(bestMatch(picked, listOf(candidate), Kind.ANIME, isbn = "9784041000000"))
  }

  /**
   * AC-36 and AC-34: the Search tab hands a pick over as a title alone, so a pick with an empty
   * `Titles` still finds its counterpart by the name it displays.
   */
  @Test
  fun aPickWithNoTitlesMatchesByItsDisplayTitle() {
    val picked = Candidate("1", "Sousou no Frieren")
    val candidate = Candidate("2", "ＳＯＵＳＯＵ　ＮＯ　ＦＲＩＥＲＥＮ")

    assertEquals(candidate, bestMatch(picked, listOf(candidate), Kind.ANIME))
  }

  /** AC-36: a pick with nothing but a display title and no candidate sharing it matches nothing. */
  @Test
  fun aPickWithNoTitlesAndNoSharedNameIsNoAnswer() {
    val picked = Candidate("1", "Sousou no Frieren")
    val candidate = Candidate("2", "Some Other Show")

    assertNull(bestMatch(picked, listOf(candidate), Kind.ANIME))
  }
}
