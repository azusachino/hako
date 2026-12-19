package com.azusachino.hako.core.model

/**
 * One work's name in each language a tracker offers it in, mapped from the trackers' own fields:
 *
 * | Field       | Bangumi   | AniList         | Hardcover |
 * |-------------|-----------|-----------------|-----------|
 * | [original]  | `name`    | `title.native`  | `title`   |
 * | [localized] | `name_cn` | —               | —         |
 * | [romaji]    | —         | `title.romaji`  | —         |
 * | [english]   | —         | `title.english` | —         |
 *
 * Display data only: no sync or mapping step reads it (rules 6 to 9 merge status, progress and time
 * only), so a title that disagrees between trackers changes nothing about what is written.
 */
data class Titles(
  val original: String? = null,
  val localized: String? = null,
  val romaji: String? = null,
  val english: String? = null,
) {
  /**
   * The first non-blank title, in this order:
   *
   * - the default: [original], [romaji], [english], [localized] — the native name first, the
   *   owner's title preference for every screen.
   * - [preferLocalized] `true`: [localized], [original], [romaji], [english] — kept for the one
   *   secondary line that names the owner's language beside the native headline (AC-59's search
   *   row).
   *
   * A blank title — empty or whitespace only — is skipped as if the tracker had sent nothing.
   * [fallback] is the caller's existing title field and answers only when every title here is
   * blank, so a candidate that carries no titles displays exactly as it did before.
   */
  fun display(preferLocalized: Boolean = false, fallback: String? = null): String? {
    val order =
      if (preferLocalized) listOf(localized, original, romaji, english)
      else listOf(original, romaji, english, localized)
    return order.firstOrNull { !it.isNullOrBlank() } ?: fallback?.takeIf { it.isNotBlank() }
  }
}
