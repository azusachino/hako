package com.azusachino.hako.trackers

/**
 * What every tracker client says about itself. The User-Agent names the app and its version, never
 * the account or the device, so a tracker's logs cannot become personal data.
 */
internal object HakoClient {
  /** Bumped with the app; this module has no Android version to read. */
  const val VERSION: String = "0.1.0"

  const val USER_AGENT_PREFIX: String = "hako-android/"

  fun userAgent(appVersion: String): String = "$USER_AGENT_PREFIX$appVersion"
}
