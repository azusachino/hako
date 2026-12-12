package com.azusachino.hako.me

import androidx.compose.runtime.Composable
import com.azusachino.hako.accounts.AccountsScreen
import com.azusachino.hako.importer.ImportScreen
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject

/**
 * AC-28: the Me tab opens the two screens that were buttons on the list before — Circuit's
 * [Navigator] pushes them onto this tab's own stack, so the app bar's back arrow returns here.
 */
@AssistedInject
class MePresenter(@Assisted private val navigator: Navigator) : Presenter<MeScreen.State> {
  @Composable
  override fun present(): MeScreen.State = MeScreen.State { event ->
    when (event) {
      MeScreen.Event.OpenAccounts -> navigator.goTo(AccountsScreen)
      MeScreen.Event.OpenImport -> navigator.goTo(ImportScreen)
    }
  }

  @CircuitInject(MeScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): MePresenter
  }
}
