package com.azusachino.hako.debug

import android.app.Application
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.di.AppGraph
import com.azusachino.hako.explore.TrendingSource
import com.azusachino.hako.item.SubjectSource
import com.azusachino.hako.trackers.SubjectDetail
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.createDynamicGraphFactory

/**
 * AC-24: the one binding the instrumented journey replaces. A dynamic graph swaps it into a graph
 * built for the test, and Metro prunes the real `DataProviders.provideTrackers` binding for that
 * graph only, so the app in production keeps its real clients. Sources:
 * <https://zacsweers.github.io/metro/latest/dependency-graphs/#dynamic-graphs> and
 * <https://zacsweers.github.io/metro/latest/faq/#how-can-i-replicate-hilts-hiltandroidtest>.
 *
 * Debug-only: no release variant compiles `app/src/debug/`, so neither these fakes nor this
 * container is in a release APK.
 */
@BindingContainer
class FakeTrackerBindings(private val trackers: Map<TrackerId, Tracker>) {
  @Provides fun provideTrackers(): Map<TrackerId, Tracker> = trackers

  /**
   * design.md §5.1, §5.2, §5.3, §14 slices 1–4: the journey's Explore reads answer empty — trending
   * and the tag menu's tagged read alike, AniList's trending page, and the calendar every day empty
   * — so the tab opens on its §12 empty states, deterministic, and no real request reaches
   * `next.bgm.tv`, `api.bgm.tv` or `graphql.anilist.co` from an emulator.
   */
  @Provides
  fun provideTrendingSource(): TrendingSource =
    object : TrendingSource {
      override suspend fun trending(limit: Int, offset: Int) =
        TrackerResult.Ok(emptyList<Candidate>())

      override suspend fun trendingAniList(
        page: Int,
        perPage: Int,
        season: String?,
        seasonYear: Int?,
      ) = TrackerResult.Ok(emptyList<Candidate>())

      override suspend fun tagged(
        tag: String?,
        limit: Int,
        offset: Int,
        airDateFrom: String?,
        airDateTo: String?,
      ) = TrackerResult.Ok(emptyList<Candidate>())

      override suspend fun calendar() = TrackerResult.Ok(emptyMap<Int, List<Candidate>>())
    }

  /**
   * docs/spec.md's subject display data: the journey's Detail pages answer one fixed subject from
   * memory — deterministic, and no real request reaches `api.bgm.tv` from an emulator (AC-24).
   */
  @Provides
  fun provideSubjectSource(): SubjectSource =
    object : SubjectSource {
      override suspend fun subject(tracker: TrackerId, remoteId: String) =
        TrackerResult.Ok(
          SubjectDetail(
            summary = "A fake subject for the journey.",
            tags = listOf("日常", "TV"),
            date = "2026-01-01",
            platform = "TV",
            score = 7.0,
            totalEpisodes = 12,
          ),
        )
    }
}

/** The app's graph with [fakes] in place of the three real clients. */
fun debugGraph(application: Application, fakes: FakeTrackers): AppGraph =
  createDynamicGraphFactory<AppGraph.Factory>(FakeTrackerBindings(fakes.map)).create(application)
