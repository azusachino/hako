package com.azusachino.hako.item

import com.azusachino.hako.accounts.HardcoverSession
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.trackers.BangumiTracker
import com.azusachino.hako.trackers.HardcoverAuth
import com.azusachino.hako.trackers.HardcoverTracker
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-90: the real subject source, on the token every other Hardcover call reads. */
class TrackerSubjectSourceTest {
  private val requests = mutableListOf<HttpRequestData>()
  private val engine = MockEngine { request ->
    requests += request
    respond("""{"data":{"books":[{"description":"Invented."}]}}""")
  }
  private val tokens =
    TokenStore(File(System.getProperty("java.io.tmpdir"), "tokens-${UUID.randomUUID()}"))
  private val source =
    TrackerSubjectSource(
      BangumiTracker(engine),
      HardcoverTracker(engine),
      HardcoverSession(HardcoverAuth(engine), tokens, clientId = null),
      tokens,
    )

  @Test
  fun signedOutOfHardcoverNothingIsSent() = runBlocking {
    assertEquals(
      TrackerResult.Failed(TrackerFailure.Unauthorized),
      source.subject(TrackerId.HARDCOVER, "101"),
    )
    assertTrue(requests.isEmpty())
  }

  @Test
  fun aSignedInHardcoverReadCarriesTheStoredToken() = runBlocking {
    tokens.save(TrackerId.HARDCOVER, "invented-token")

    val read = source.subject(TrackerId.HARDCOVER, "101")

    assertEquals("Invented.", (read as TrackerResult.Ok).value.summary)
    assertEquals("Bearer invented-token", requests.single().headers[HttpHeaders.Authorization])
  }
}
