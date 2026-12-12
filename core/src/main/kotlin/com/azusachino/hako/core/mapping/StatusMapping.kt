package com.azusachino.hako.core.mapping

import com.azusachino.hako.core.model.Status

/** Bangumi's collection type ids, as its API names them. */
enum class BangumiCollectionType(val id: Int) {
  WISH(1),
  COLLECT(2),
  DOING(3),
  ON_HOLD(4),
  DROPPED(5),
}

/** AniList's `MediaListStatus`. `REPEATING` reads as `current`. */
enum class AniListStatus {
  PLANNING,
  CURRENT,
  REPEATING,
  COMPLETED,
  PAUSED,
  DROPPED,
}

/**
 * Hardcover's reading statuses and their ids, as its User Books page lists them
 * (<https://docs.hardcover.app/api/graphql/schemas/userbooks/>, read 2026-12-11): 1 Want to Read, 2
 * Currently Reading, 3 Read, 4 Paused, 5 Did Not Finish. Its sixth, 6 Ignored, has no local status
 * and is deliberately absent here, so a book the owner ignored is never pulled as tracked.
 */
enum class HardcoverStatus(val id: Int) {
  WANT_TO_READ(1),
  CURRENTLY_READING(2),
  READ(3),
  PAUSED(4),
  DID_NOT_FINISH(5);

  companion object {
    /** The status a `status_id` names, or `null` for one this app does not track (6, Ignored). */
    fun byId(id: Int): HardcoverStatus? = entries.firstOrNull { it.id == id }
  }
}

/** The spec's status table, one pure pair of functions per tracker. */
object StatusMapping {
  fun toBangumi(status: Status): BangumiCollectionType =
    when (status) {
      Status.PLANNING -> BangumiCollectionType.WISH
      Status.CURRENT -> BangumiCollectionType.DOING
      Status.COMPLETED -> BangumiCollectionType.COLLECT
      Status.PAUSED -> BangumiCollectionType.ON_HOLD
      Status.DROPPED -> BangumiCollectionType.DROPPED
    }

  fun fromBangumi(type: BangumiCollectionType): Status =
    when (type) {
      BangumiCollectionType.WISH -> Status.PLANNING
      BangumiCollectionType.DOING -> Status.CURRENT
      BangumiCollectionType.COLLECT -> Status.COMPLETED
      BangumiCollectionType.ON_HOLD -> Status.PAUSED
      BangumiCollectionType.DROPPED -> Status.DROPPED
    }

  fun toAniList(status: Status): AniListStatus =
    when (status) {
      Status.PLANNING -> AniListStatus.PLANNING
      Status.CURRENT -> AniListStatus.CURRENT
      Status.COMPLETED -> AniListStatus.COMPLETED
      Status.PAUSED -> AniListStatus.PAUSED
      Status.DROPPED -> AniListStatus.DROPPED
    }

  fun fromAniList(status: AniListStatus): Status =
    when (status) {
      AniListStatus.PLANNING -> Status.PLANNING
      AniListStatus.CURRENT,
      AniListStatus.REPEATING -> Status.CURRENT
      AniListStatus.COMPLETED -> Status.COMPLETED
      AniListStatus.PAUSED -> Status.PAUSED
      AniListStatus.DROPPED -> Status.DROPPED
    }

  fun toHardcover(status: Status): HardcoverStatus =
    when (status) {
      Status.PLANNING -> HardcoverStatus.WANT_TO_READ
      Status.CURRENT -> HardcoverStatus.CURRENTLY_READING
      Status.COMPLETED -> HardcoverStatus.READ
      Status.PAUSED -> HardcoverStatus.PAUSED
      Status.DROPPED -> HardcoverStatus.DID_NOT_FINISH
    }

  fun fromHardcover(status: HardcoverStatus): Status =
    when (status) {
      HardcoverStatus.WANT_TO_READ -> Status.PLANNING
      HardcoverStatus.CURRENTLY_READING -> Status.CURRENT
      HardcoverStatus.READ -> Status.COMPLETED
      HardcoverStatus.PAUSED -> Status.PAUSED
      HardcoverStatus.DID_NOT_FINISH -> Status.DROPPED
    }
}
