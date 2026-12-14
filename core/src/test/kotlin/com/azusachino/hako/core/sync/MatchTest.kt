package com.azusachino.hako.core.sync

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Titles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * AC-60's `:core` half: `bestMatch` pre-selects the counterpart the owner confirms with one tap —
 * by exact ISBN when both sides carry one (and *only* then: different ISBNs disqualify title
 * matching, so Volume 1 never suggests Volume 2), else by exact normalized title with a signal
 * length (at least 2 CJK or 4 ASCII alphanumeric characters, no fuzzy or substring matching).
 */
class MatchTest {

  @Test
  fun ac60_anExactIsbnMatchWinsEvenWhenTheTitlesDisagree() {
    val seed = Candidate(remoteId = "seed", title = "Placeholder Novel", isbn = "9784041010000")
    val candidates =
      listOf(
        Candidate(remoteId = "c1", title = "Other Name", isbn = "9784041010000"),
        Candidate(remoteId = "c2", title = "Placeholder Novel", isbn = "9784049999999"),
      )

    assertEquals("c1", Match.bestMatch(seed, candidates)!!.remoteId)
  }

  @Test
  fun ac60_differentIsbnsDisqualifyTheTitleMatch() {
    val seed = Candidate(remoteId = "seed", title = "Placeholder Novel", isbn = "9784041010000")
    val candidates =
      listOf(Candidate(remoteId = "c1", title = "Placeholder Novel", isbn = "9784049999999"))

    assertNull(Match.bestMatch(seed, candidates))
  }

  @Test
  fun ac60_anExactNormalizedTitleMatchSuggestsTheCounterpart() {
    val seed = Candidate(remoteId = "seed", title = "  Placeholder  Novel ")
    val candidates =
      listOf(
        Candidate(remoteId = "c1", title = "placeholder   novel"),
        Candidate(remoteId = "c2", title = "Something Else"),
      )

    assertEquals("c1", Match.bestMatch(seed, candidates)!!.remoteId)
  }

  @Test
  fun ac60_aTitleKnownOnOneSideOnlyStillMatchesAcrossLanguages() {
    val seed =
      Candidate(
        remoteId = "seed",
        title = "Placeholder Novel",
        titles = Titles(original = "プレースホルダー"),
      )
    val candidates = listOf(Candidate(remoteId = "c1", title = "プレースホルダー"))

    assertEquals("c1", Match.bestMatch(seed, candidates)!!.remoteId)
  }

  @Test
  fun ac60_aTwoLetterAsciiTitleIsTooShortToMatchOn() {
    val seed = Candidate(remoteId = "seed", title = "Up")
    val candidates = listOf(Candidate(remoteId = "c1", title = "Up"))

    assertNull(Match.bestMatch(seed, candidates))
  }

  @Test
  fun ac60_noMatchAnswersNull() {
    val seed = Candidate(remoteId = "seed", title = "Placeholder Novel")
    val candidates = listOf(Candidate(remoteId = "c1", title = "Different Work"))

    assertNull(Match.bestMatch(seed, candidates))
  }

  @Test
  fun ac60_theFirstExactMatchInTheCandidateListWins() {
    val seed = Candidate(remoteId = "seed", title = "Placeholder Novel")
    val candidates =
      listOf(
        Candidate(remoteId = "c1", title = "Different Work"),
        Candidate(remoteId = "c2", title = "Placeholder Novel"),
      )

    assertEquals("c2", Match.bestMatch(seed, candidates)!!.remoteId)
  }
}
