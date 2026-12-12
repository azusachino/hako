package com.azusachino.hako.add

import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Titles

/**
 * AC-36: the one counterpart worth pre-selecting for the pick the owner just made, or `null` when
 * no single candidate is it. This is the only place the choice is made — the add flow (AC-6, AC-7)
 * and the import (AC-20) both call it, so a suggestion is picked by the same rule in both.
 *
 * The order, first match wins:
 * 1. **ISBN.** For a [Kind.BOOK] pick whose [isbn] is known, a candidate whose [Candidate.isbn] is
 *    that ISBN once [normalizedName] has dropped its hyphens and spaces. A book is identified by
 *    its ISBN, so this answers before any name does.
 * 2. **A name in common.** A candidate any of whose names — its [Titles] fields and its display
 *    [Candidate.title] / [Candidate.alternateTitle] — equals, after [normalizedName], any of the
 *    pick's names, read the same way: its [Titles] fields and its display title and alternate one.
 *    The pick's display name counts because the Search tab hands a pick over as a title alone
 *    (AC-34), and a pick nothing else is known about still has to find its counterpart.
 * 3. **None.** `null`, and the owner starts with nothing pre-selected.
 *
 * A tier that more than one candidate satisfies answers `null` rather than a guess: two equally
 * good candidates are not one answer, and the owner chooses. Nothing here writes, links or reads:
 * the caller still needs a confirm tap (AC-20, AC-36).
 */
fun bestMatch(
  picked: Candidate,
  candidates: List<Candidate>,
  kind: Kind,
  isbn: String? = null,
): Candidate? {
  val askedIsbn =
    if (kind == Kind.BOOK) isbn?.let(::normalizedName)?.takeIf { it.isNotEmpty() } else null
  if (askedIsbn != null) {
    val byIsbn =
      candidates
        .filter { candidate -> candidate.isbn?.let(::normalizedName) == askedIsbn }
        .distinctBy { it.remoteId }
    if (byIsbn.isNotEmpty()) return byIsbn.singleOrNull()
  }

  val pickedNames = namesOf(picked)
  if (pickedNames.isEmpty()) return null
  val byName =
    candidates
      .filter { candidate -> namesOf(candidate).any { it in pickedNames } }
      .distinctBy { it.remoteId }
  return byName.singleOrNull()
}

/**
 * One name as the comparison sees it: full-width ASCII and the ideographic space folded to their
 * half-width form, then case-folded and reduced to letters and digits, so case, width, punctuation
 * and spacing no longer tell two spellings of one name apart.
 */
internal fun normalizedName(raw: String): String = buildString {
  for (char in raw) {
    val folded =
      when {
        char == '\u3000' -> ' '
        char in '\uFF01'..'\uFF5E' -> char - 0xFEE0
        else -> char
      }
    if (folded.isLetterOrDigit()) append(folded.lowercaseChar())
  }
}

/** The per-language names a tracker reports for one title (AC-26). */
private fun namesOf(titles: Titles): Set<String> =
  listOfNotNull(titles.original, titles.romaji, titles.english, titles.localized)
    .map(::normalizedName)
    .filter { it.isNotEmpty() }
    .toSet()

/**
 * Every name a candidate carries: its per-language ones and the two its row displays. A pick is a
 * candidate too, so this is also how its own names are read.
 */
private fun namesOf(candidate: Candidate): Set<String> =
  (namesOf(candidate.titles) +
      listOfNotNull(candidate.title, candidate.alternateTitle).map(::normalizedName))
    .filter { it.isNotEmpty() }
    .toSet()
