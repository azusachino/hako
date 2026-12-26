package com.azusachino.hako

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import com.azusachino.hako.di.AppGraph
import dev.zacsweers.metro.createGraphFactory

/**
 * WorkManager's default initializer is removed in the manifest so the graph's WorkerFactory is the
 * only way workers are built. Source:
 * <https://developer.android.com/topic/libraries/architecture/workmanager/advanced/custom-configuration>
 */
class HakoApplication : Application(), Configuration.Provider, SingletonImageLoader.Factory {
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

  /**
   * AC-97: one image loader for the app, with a 500 MB disk cache for the cover library at Coil's
   * present default directory (`cacheDir/coil3_disk_cache`) so covers already saved stay usable;
   * everything else keeps Coil's defaults. Source:
   * <https://coil-kt.github.io/coil/image_loaders/#singleton>.
   */
  override fun newImageLoader(context: Context): ImageLoader =
    ImageLoader.Builder(context)
      .diskCache {
        DiskCache.Builder()
          .directory(context.cacheDir.resolve(COVER_DISK_CACHE_DIR))
          .maxSizeBytes(COVER_DISK_CACHE_MAX_BYTES)
          .build()
      }
      .build()

  companion object {
    const val COVER_DISK_CACHE_DIR: String = "coil3_disk_cache"
    const val COVER_DISK_CACHE_MAX_BYTES: Long = 500L * 1024 * 1024
  }
}
