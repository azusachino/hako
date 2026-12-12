package com.azusachino.hako.settings.about

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import kotlinx.serialization.Serializable

/**
 * AC-56: Settings → About. Three facts about the build and nothing else: the version this APK was
 * built as, the license the source is offered under, and where the source lives.
 */
@CircuitSerializable(AppScope::class)
@Serializable
data object AboutScreen : Screen {
  data class State(
    /** AC-56: what Gradle stamped into this build, so it is the version the owner runs. */
    val version: String,
    /** AC-56: the license the repository's `LICENSE` file grants. */
    val license: String,
    /** AC-56: the source repository the link opens. */
    val sourceUrl: String,
    val eventSink: (Event) -> Unit,
  ) : CircuitUiState

  sealed interface Event : CircuitUiEvent {
    data object Back : Event
  }
}

/**
 * AC-56: hako is MIT-licensed and its source is one public repository, read from the `LICENSE` file
 * at the repository root on 2026-12-13. The version is not a constant here: it comes from
 * `BuildConfig`, so a release bump is the Gradle `versionName` and nothing in this screen.
 */
const val HAKO_LICENSE: String = "MIT"

const val HAKO_SOURCE_URL: String = "https://github.com/azusachino/hako"
