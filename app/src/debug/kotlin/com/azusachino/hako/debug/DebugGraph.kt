package com.azusachino.hako.debug

import android.app.Application
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.di.AppGraph
import com.azusachino.hako.explore.TrendingSource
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
   * design.md §5.1: the journey's trending answers an empty page, so the Explore tab opens on its
   * §12 empty state — deterministic, and no real request reaches `next.bgm.tv` from an emulator.
   */
  @Provides
  fun provideTrendingSource(): TrendingSource = TrendingSource { _, _ ->
    TrackerResult.Ok(emptyList())
  }
}

/** The app's graph with [fakes] in place of the three real clients. */
fun debugGraph(application: Application, fakes: FakeTrackers): AppGraph =
  createDynamicGraphFactory<AppGraph.Factory>(FakeTrackerBindings(fakes.map)).create(application)
