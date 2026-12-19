package com.azusachino.hako.core.model

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TitlesTest {
  private fun titles(
    original: String? = null,
    localized: String? = null,
    romaji: String? = null,
    english: String? = null,
  ) = Titles(original = original, localized = localized, romaji = romaji, english = english)

  @Test
  fun localizedWinsWhenLocalizedIsPreferred() {
    val all = titles(original = "葬送のフリーレン", localized = "葬送的芙莉莲", romaji = "Frieren")
    assertEquals("葬送的芙莉莲", all.display(preferLocalized = true))
    assertEquals("葬送のフリーレン", all.display(preferLocalized = false))
  }

  @Test
  fun nativeFirstIsTheDefaultOrder() {
    val all = titles(original = "葬送のフリーレン", localized = "葬送的芙莉莲", romaji = "Frieren")
    assertEquals("葬送のフリーレン", all.display())
    assertEquals(all.display(preferLocalized = false), all.display())
  }

  @Test
  fun eachStepOfTheLocalizedOrderAnswersInTurn() {
    assertEquals(
      "葬送のフリーレン",
      titles(original = "葬送のフリーレン", romaji = "Frieren").display(preferLocalized = true),
    )
    assertEquals(
      "Frieren",
      titles(romaji = "Frieren", english = "Frieren: Beyond Journey's End")
        .display(preferLocalized = true),
    )
    assertEquals(
      "Frieren: Beyond Journey's End",
      titles(english = "Frieren: Beyond Journey's End").display(preferLocalized = true),
    )
  }

  @Test
  fun eachStepOfTheOriginalOrderAnswersInTurn() {
    assertEquals(
      "葬送のフリーレン",
      titles(original = "葬送のフリーレン", romaji = "Frieren", localized = "葬送的芙莉莲")
        .display(preferLocalized = false),
    )
    assertEquals(
      "Frieren",
      titles(romaji = "Frieren", english = "Frieren: Beyond Journey's End")
        .display(preferLocalized = false),
    )
    assertEquals(
      "Frieren: Beyond Journey's End",
      titles(english = "Frieren: Beyond Journey's End", localized = "葬送的芙莉莲")
        .display(preferLocalized = false),
    )
    assertEquals("葬送的芙莉莲", titles(localized = "葬送的芙莉莲").display(preferLocalized = false))
  }

  @Test
  fun blankTitlesAreSkippedLikeMissingOnes() {
    val blanks = titles(original = "  ", localized = "", romaji = "\t", english = "Frieren")
    assertEquals("Frieren", blanks.display(preferLocalized = true))
    assertEquals("Frieren", blanks.display(preferLocalized = false))
  }

  @Test
  fun blanksDoNotShadowALaterTitleInTheOrder() {
    val partlyBlank = titles(original = "", localized = "葬送的芙莉莲")
    assertEquals("葬送的芙莉莲", partlyBlank.display(preferLocalized = false))
  }

  @Test
  fun theExistingTitleFieldAnswersOnlyWhenEveryTitleIsBlank() {
    val none = titles()
    assertEquals("Dune", none.display(preferLocalized = true, fallback = "Dune"))
    assertEquals("Dune", none.display(preferLocalized = false, fallback = "Dune"))
    assertEquals(
      "葬送的芙莉莲",
      titles(localized = "葬送的芙莉莲").display(preferLocalized = false, fallback = "Dune"),
    )
  }

  @Test
  fun nothingToDisplayIsNull() {
    assertNull(titles().display(preferLocalized = true))
    assertNull(
      titles(original = " ", localized = "").display(preferLocalized = true, fallback = ""),
    )
    assertNull(titles().display(preferLocalized = false, fallback = null))
  }

  @Test
  fun candidatesCarryNoCoverOrTitlesUntilAClientSendsThem() {
    val candidate = Candidate("21", "Frieren")
    assertNull(candidate.coverUrl)
    assertEquals(Titles(), candidate.titles)
    assertEquals("Frieren", candidate.titles.display(preferLocalized = true, candidate.title))
  }

  @Test
  fun remoteEntriesCarryNoCoverOrTitlesUntilAClientSendsThem() {
    val entry = RemoteEntry("21", Status.CURRENT, 0, Instant.parse("2026-01-05T00:00:00Z"))
    assertNull(entry.title)
    assertNull(entry.coverUrl)
    assertEquals(Titles(), entry.titles)
    assertNull(entry.titles.display(preferLocalized = false, entry.title))
  }
}
