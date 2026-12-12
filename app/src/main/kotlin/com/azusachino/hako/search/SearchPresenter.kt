package com.azusachino.hako.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.azusachino.hako.accounts.AccountsScreen
import com.azusachino.hako.add.AddScreen
import com.azusachino.hako.add.ItemSetup
import com.azusachino.hako.add.SearchOutcome
import com.azusachino.hako.add.label
import com.azusachino.hako.core.model.Candidate
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.data.TokenStore
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.launch

/**
 * AC-34's presenter. The search is [ItemSetup.search] — the same call the add flow makes, on the
 * same tokens — so this screen adds no second way to ask a tracker. A result opens the add flow
 * with [AddScreen.prefill], which is where the item and its links are written; nothing is written
 * here.
 *
 * The [Navigator] is Circuit's, taken as an assisted parameter because it exists per screen.
 * Source: <https://zacsweers.github.io/metro/latest/circuit/#assisted-injection>.
 */
@AssistedInject
class SearchPresenter(
  @Assisted private val navigator: Navigator,
  private val setup: ItemSetup,
  private val tokens: TokenStore,
) : Presenter<SearchScreen.State> {
  @CircuitInject(SearchScreen::class, AppScope::class)
  @AssistedFactory
  fun interface Factory {
    fun create(@Assisted navigator: Navigator): SearchPresenter
  }

  @Composable
  override fun present(): SearchScreen.State {
    var kind by remember { mutableStateOf(Kind.ANIME) }
    var source by remember { mutableStateOf(setup.sourcesOf(Kind.ANIME).first()) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<SearchScreen.Row>()) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var signedOut by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // AC-1: a tracker without a stored token is signed out, and the screen says so instead of
    // asking a tracker that can only refuse.
    LaunchedEffect(source) { signedOut = tokens.token(source) == null }

    fun clear() {
      results = emptyList()
      searched = false
      message = null
      loading = false
    }

    /** AC-34: one tracker's answer, as the rows this screen shows. */
    fun search() {
      val typed = query.trim()
      if (typed.isEmpty()) {
        message = "Type a name or an ISBN to search for."
        return
      }
      // AC-1: the token is read at the moment of the search, so signing in on Accounts and coming
      // back here needs no restart of this screen before it can ask a tracker.
      val token = tokens.token(source) != null
      signedOut = !token
      if (!token) {
        message = "Sign in to ${source.label()} in Me → Accounts to search."
        return
      }
      val asked = kind
      val tracker = source
      scope.launch {
        loading = true
        message = null
        when (val answer = setup.search(asked, tracker, typed)) {
          is SearchOutcome.Found -> results = answer.candidates.map { it.row(asked, tracker) }
          is SearchOutcome.Failed -> {
            results = emptyList()
            message = answer.message
          }
        }
        loading = false
        searched = true
      }
    }

    val sink: (SearchScreen.Event) -> Unit = sink@{ event ->
      when (event) {
        is SearchScreen.Event.ChooseKind -> {
          kind = event.kind
          source = setup.sourcesOf(event.kind).first()
          clear()
        }
        is SearchScreen.Event.ChooseSource -> {
          source = event.tracker
          clear()
        }
        is SearchScreen.Event.ChangeQuery -> {
          query = event.query
          message = null
        }
        SearchScreen.Event.Search -> search()
        is SearchScreen.Event.Open -> {
          val row = results.firstOrNull { it.remoteId == event.remoteId } ?: return@sink
          navigator.goTo(
            AddScreen(
              prefill =
                AddScreen.Prefill(
                  tracker = row.tracker,
                  remoteId = row.remoteId,
                  kind = row.kind,
                  title = row.pickTitle,
                ),
            ),
          )
        }
        SearchScreen.Event.OpenAccounts -> navigator.goTo(AccountsScreen)
      }
    }

    return SearchScreen.State(
      kind = kind,
      sources = setup.sourcesOf(kind),
      source = source,
      query = query,
      results = results,
      loading = loading,
      searched = searched,
      message = message,
      signedOut = signedOut,
      eventSink = sink,
    )
  }
}

/**
 * AC-34: one result as a row. The headline prefers the owner's language and the line under it is
 * the original name (AC-26); [Candidate.titles] carries both, and a candidate that carries none
 * falls back to its `title` and `alternateTitle`, so a client that stopped filling titles would
 * still read on this screen. [SearchScreen.Row.pickTitle] stays the pick's own name, which is what
 * the add flow records (AC-9).
 */
internal fun Candidate.row(kind: Kind, tracker: TrackerId): SearchScreen.Row {
  val headline = titles.display(preferLocalized = true, fallback = title) ?: title
  val original = titles.display(preferLocalized = false, fallback = alternateTitle)
  return SearchScreen.Row(
    tracker = tracker,
    remoteId = remoteId,
    kind = kind,
    title = headline,
    originalTitle = original?.takeIf { it.isNotBlank() && it != headline },
    pickTitle = title,
    coverUrl = coverUrl,
  )
}
