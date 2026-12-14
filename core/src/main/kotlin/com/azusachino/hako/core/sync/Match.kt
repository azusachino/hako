package com.azusachino.hako.core.sync

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Titles

/**
 * AC-60's counterpart suggestion: one pure function over the owner's chosen candidate and the
 * other plugin's search results. The rules are AC-36's, restated for `Add & Track`:
 *
 * - An exact ISBN match wins, and different ISBNs disqualify title matching — so a book's Volume 1
 *   never suggests Volume 2, however similar the titles.
 * - Otherwise an exact **normalized** title match: whitespace collapsed and ASCII case folded,
 *   compared across every title field both sides carry. A title counts only when it has a signal
 *   length — at least 2 CJK characters or 4 ASCII alphanumeric ones — so a stray "Up" never links
 *   two unrelated works.
 * - No fuzzy or substring matching: `bestMatch` answers `null` unless something matches exactly.
 */
object Match {
  /** ISBN-10/13 digits only, so hyphens and spaces never make two identical ISBNs differ. */
  internal fun normalizedIsbn(isbn: String): String = isbn.filter { it.isDigit() }

  /** The signal length a title must reach before exact equality counts as a match. */
  internal fun hasSignal(title: String): Boolean {
    val cjk = title.count { it.code in 0x2E80..0x9FFF || it.code in 0xF900..0xFAFF }
    if (cjk >= 2) return true
    return title.count { it.isLetterOrDigit() && it.code < 0x80 } >= 4
  }

  /** One side's comparable title strings: its display title plus every per-language name. */
  internal fun titlesOf(title: String?, titles: Titles): List<String> =
    buildList {
      add(title.orEmpty())
      add(titles.original.orEmpty())
      add(titles.localized.orEmpty())
      add(titles.romaji.orEmpty())
      add(titles.english.orEmpty())
    }.filter { it.isNotBlank() }

  internal fun normalized(title: String): String =
    title.replace(Regex("\\s+"), " ").trim().lowercase()

  fun bestMatch(seed: Candidate, candidates: List<Candidate>): Candidate? {
    val seedTitles = titlesOf(seed.title, seed.titles).map(::normalized).toSet()
    val seedIsbn = seed.isbn?.let(::normalizedIsbn)
    for (candidate in candidates) {
      val candidateIsbn = candidate.isbn?.let(::normalizedIsbn)
      if (seedIsbn != null && candidateIsbn != null) {
        // Both sides carry an ISBN: it alone decides.
        if (seedIsbn == candidateIsbn) return candidate
        continue
      }
      val candidateTitles = titlesOf(candidate.title, candidate.titles).map(::normalized)
      val agrees = candidateTitles.any { it in seedTitles && hasSignal(it) }
      if (agrees) return candidate
    }
    return null
  }
}
