package com.azusachino.hako.data

import com.azusachino.hako.core.model.TrackerId
import java.io.File
import java.nio.file.Files
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AC-39: the refresh token and the expiry live beside the access token in the same private
 * directory, so one file per value and never a half-written pair; signing out takes all of them.
 */
class TokenStoreGrantTest {
  private val directory: File = Files.createTempDirectory("hako-tokens").toFile()

  private val store = TokenStore(directory)

  @Test
  fun aGrantIsSavedAndReadBack() {
    val grant = TokenGrant("test-refresh-token", Instant.parse("2026-12-19T00:00:00Z"))

    store.saveGrant(TrackerId.BANGUMI, grant)

    assertEquals(grant, store.grant(TrackerId.BANGUMI))
  }

  /** A pasted token has no grant, so there is nothing to renew and nothing to read. */
  @Test
  fun aTrackerWithoutAGrantReadsAsNull() {
    store.save(TrackerId.BANGUMI, "test-access-token")

    assertNull(store.grant(TrackerId.BANGUMI))
  }

  /** AC-4 and AC-39: signing out deletes the access token, the refresh token and the expiry. */
  @Test
  fun deletingATrackerDeletesItsGrantToo() {
    store.save(TrackerId.BANGUMI, "test-access-token")
    store.saveGrant(
      TrackerId.BANGUMI,
      TokenGrant("test-refresh-token", Instant.parse("2026-12-19T00:00:00Z")),
    )

    store.delete(TrackerId.BANGUMI)

    assertNull(store.token(TrackerId.BANGUMI))
    assertNull(store.grant(TrackerId.BANGUMI))
    assertTrue(store.all().isEmpty())
  }

  /** AC-39: a rejected refresh drops the refresh token but leaves the access token to 401 on. */
  @Test
  fun deletingTheGrantLeavesTheAccessToken() {
    store.save(TrackerId.BANGUMI, "test-access-token")
    store.saveGrant(
      TrackerId.BANGUMI,
      TokenGrant("test-refresh-token", Instant.parse("2026-12-19T00:00:00Z")),
    )

    store.deleteGrant(TrackerId.BANGUMI)

    assertEquals("test-access-token", store.token(TrackerId.BANGUMI))
    assertNull(store.grant(TrackerId.BANGUMI))
  }
}
