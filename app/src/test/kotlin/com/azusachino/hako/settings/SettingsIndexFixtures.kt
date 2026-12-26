package com.azusachino.hako.settings

import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.settings.backup.auto.AutoBackupResult
import com.azusachino.hako.settings.backup.auto.AutoBackupResultStore
import com.slack.circuit.runtime.Navigator
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** AC-92: the index's last automatic backup result, in memory. */
internal class FakeAutoBackupResultStore(initial: AutoBackupResult = AutoBackupResult()) :
  AutoBackupResultStore {
  private val state = MutableStateFlow(initial)

  override val result: Flow<AutoBackupResult> = state

  override suspend fun recordSuccess(at: Instant) {
    state.value = AutoBackupResult(succeededAt = at)
  }

  override suspend fun recordFailure(reason: String) {
    state.value = AutoBackupResult(failure = reason)
  }

  fun emit(result: AutoBackupResult) {
    state.value = result
  }
}

/** AC-92: a token store no test writes into, so routing tests need no files. */
internal fun emptyTokenStore(): TokenStore =
  TokenStore(File(System.getProperty("java.io.tmpdir"), "hako-settings-test-${UUID.randomUUID()}"))

/** AC-92: the index presenter over in-memory stores, for the routing tests of each section. */
internal fun settingsIndexPresenter(
  navigator: Navigator,
  store: SettingsStore = RecordingSettingsStore(),
  tokens: TokenStore = emptyTokenStore(),
  results: AutoBackupResultStore = FakeAutoBackupResultStore(),
): SettingsPresenter = SettingsPresenter(navigator, store, tokens, results)
