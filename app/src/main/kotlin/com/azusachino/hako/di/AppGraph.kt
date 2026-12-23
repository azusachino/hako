package com.azusachino.hako.di

import android.app.Application
import com.azusachino.hako.accounts.AccountSignIn
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.sync.HakoWorkerFactory
import com.azusachino.hako.sync.PeriodicPullScheduling
import com.azusachino.hako.sync.SyncScheduler
import com.azusachino.hako.ui.theme.AppNightMode
import com.slack.circuit.foundation.Circuit
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.screen.CircuitSaver
import com.slack.circuit.runtime.ui.Ui
import com.slack.circuit.serialization.CircuitSerializerRegistration
import com.slack.circuit.serialization.SerializableCircuitSaver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/**
 * Circuit factories arrive as multibindings: Circuit's KSP code generation contributes one per
 * `@CircuitInject` declaration, and this container is the empty declaration Metro requires. Source:
 * https://zacsweers.github.io/metro/latest/circuit/
 */
@ContributesTo(AppScope::class)
@BindingContainer
interface CircuitProviders {
  @Multibinds fun presenterFactories(): Set<Presenter.Factory>

  @Multibinds fun uiFactories(): Set<Ui.Factory>

  @Multibinds fun circuitSerializerRegistrations(): Set<CircuitSerializerRegistration>

  companion object {
    @SingleIn(AppScope::class)
    @Provides
    fun provideCircuitSaver(registrations: Set<CircuitSerializerRegistration>): CircuitSaver =
      SerializableCircuitSaver(registrations)

    @SingleIn(AppScope::class)
    @Provides
    fun provideCircuit(
      presenterFactories: Set<Presenter.Factory>,
      uiFactories: Set<Ui.Factory>,
      circuitSaver: CircuitSaver,
    ): Circuit =
      Circuit.Builder()
        .addPresenterFactories(presenterFactories)
        .addUiFactories(uiFactories)
        .setCircuitSaver(circuitSaver)
        .build()
  }
}

@DependencyGraph(scope = AppScope::class)
interface AppGraph {
  val circuit: Circuit

  val repository: HakoRepository

  val syncScheduler: SyncScheduler

  /**
   * AC-48: the scheduling the Sync screen writes through, and the one a cold start applies the
   * stored interval and network to, so `off` survives a restart instead of the default coming back.
   */
  val periodicPullScheduling: PeriodicPullScheduling

  val accountSignIn: AccountSignIn

  val workerFactory: HakoWorkerFactory

  /**
   * AC-44 and AC-45: the appearance is read before the first composition and collected afterwards,
   * so the theme a cold start draws with is the owner's choice rather than the default.
   */
  val settingsStore: SettingsStore

  /**
   * AC-81: persists the owner's [com.azusachino.hako.settings.ThemeMode] to `UiModeManager` so the
   * next cold start's launch window and splash screen match the app's own Light/Dark/System choice.
   */
  val appNightMode: AppNightMode

  /** The application is a graph input: Room, the token store and WorkManager need it. */
  @DependencyGraph.Factory
  fun interface Factory {
    fun create(@Provides application: Application): AppGraph
  }
}
