package com.azusachino.hako.trackers

import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.RemoteEntry

/**
 * One entry of the owner's Bangumi collection, as AC-19 imports it: the state the collection page
 * reports, plus the names `SlimSubject` carries beside it and the wiki type the entry came from
 * (`UserSubjectCollection.subject_type`, `open-api/v0.yaml` in <https://github.com/bangumi/api>).
 *
 * The entry's own kind is *not* here: the collection page's `SlimSubject` documents no `platform`
 * (its fields stop at `type`, which only says "book wiki" or "anime"), so a book-wiki entry's kind
 * is read from the subject itself — [BangumiKinds.kindOf] with the platform
 * `BangumiTracker.platform` answers.
 */
data class Collected(
  val entry: RemoteEntry,
  val name: String,
  val nameCn: String,
  /** `SubjectType` as the API sends it: 1 is the book wiki, 2 anime. */
  val subjectType: Int,
) {
  /**
   * The name AC-20 searches AniList by: a Bangumi subject's original name, never its Chinese one.
   */
  val searchName: String
    get() = name.takeIf { it.isNotBlank() } ?: nameCn
}

/**
 * AC-19's kind rule for a Bangumi book-wiki subject: its `platform` decides, because one
 * `subject_type` holds manga and novels alike.
 *
 * Source: `Subject.platform` is a required string, documented with examples `TV, Web, 欧美剧, DLC...`
 * for anime; the book wiki's values are 漫画, 小说, 画集, 绘本 and similar.
 * <https://github.com/bangumi/api/blob/master/open-api/v0.yaml>
 *
 * The rule is: a platform naming 漫画 (comic) is a [Kind.MANGA]; every other platform — 小说 (novel),
 * 书籍 (book), 画集 (art book), 绘本, or a blank one the wiki never set — is a [Kind.BOOK]. Nothing here
 * turns every entry into a book: the manga a wiki marks as 漫画 stay manga.
 */
object BangumiKinds {
  /** The platform Bangumi's book wiki uses for comics; the only one that is a manga. */
  const val MANGA_PLATFORM: String = "漫画"

  fun kindOf(platform: String): Kind =
    if (platform.contains(MANGA_PLATFORM)) Kind.MANGA else Kind.BOOK
}
