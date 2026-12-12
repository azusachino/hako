package com.azusachino.hako.settings.about

import androidx.compose.runtime.Composable
import com.azusachino.hako.BuildConfig
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject

/**
 * AC-56's presenter. It holds no state of its own: the three facts are constants of the build, so
 * one state per composition is the whole job and the presentation cannot drift from the APK. The
 * [Navigator] is Circuit's assisted parameter, as on every other section.
 */
@AssistedInject
class AboutPresenter(@Assisted private val navigator: Navigator) : Presenter<AboutScreen.State> {
  @CircuitInject(AboutScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): AboutPresenter
  }

  @Composable
  override fun present(): AboutScreen.State =
    AboutScreen.State(
      version = BuildConfig.VERSION_NAME,
      license = HAKO_LICENSE,
      sourceUrl = HAKO_SOURCE_URL,
      eventSink = { event ->
        when (event) {
          AboutScreen.Event.Back -> navigator.pop()
        }
      },
    )
}
