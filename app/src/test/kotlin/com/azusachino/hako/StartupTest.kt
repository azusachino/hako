package com.azusachino.hako

import androidx.work.WorkManager
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The real startup path, with no test WorkManager installed first: WorkManager initializes on
 * demand from [HakoApplication.workManagerConfiguration], whose worker factory comes from the same
 * graph that provides the scheduler. That graph must not need WorkManager to build the factory, or
 * the app overflows its stack on launch.
 */
@RunWith(RobolectricTestRunner::class)
class StartupTest {
  @Test
  fun workManagerInitializesOnTheAppGraphWithoutRecursing() {
    val application = RuntimeEnvironment.getApplication() as HakoApplication

    assertNotNull(WorkManager.getInstance(application))
  }
}
