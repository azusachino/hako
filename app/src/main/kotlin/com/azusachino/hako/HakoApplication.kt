package com.azusachino.hako

import android.app.Application
import androidx.work.Configuration
import com.azusachino.hako.di.AppGraph
import dev.zacsweers.metro.createGraphFactory

/**
 * WorkManager's default initializer is removed in the manifest so the graph's WorkerFactory is the
 * only way workers are built. Source:
 * <https://developer.android.com/topic/libraries/architecture/workmanager/advanced/custom-configuration>
 */
class HakoApplication : Application(), Configuration.Provider {
  /**
   * AC-24: the instrumented journey hands in a graph built with the fake trackers before the first
   * screen reads one. A release build never sets it, and the fakes themselves live in
   * `app/src/debug/`, so nothing test-only can reach a release APK.
   */
  var graphOverride: AppGraph? = null

  val graph: AppGraph by lazy {
    graphOverride ?: createGraphFactory<AppGraph.Factory>().create(this)
  }

  override val workManagerConfiguration: Configuration
    get() = Configuration.Builder().setWorkerFactory(graph.workerFactory).build()
}
