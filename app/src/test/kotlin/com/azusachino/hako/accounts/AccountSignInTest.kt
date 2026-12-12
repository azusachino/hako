package com.azusachino.hako.accounts

import android.content.Context
import com.azusachino.hako.core.model.SyncState
import com.azusachino.hako.core.model.TrackerFailure
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.model.Viewer
import com.azusachino.hako.data.FakeScheduler
import com.azusachino.hako.data.FakeTracker
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.data.newDatabase
import com.azusachino.hako.data.newRepository
import java.io.File
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * AC-2 and AC-4 at the seam where a token becomes stored state: only `viewer`'s acceptance saves
 * it, signing out forgets it and the signed-out flag, and a sign-in queues the drain rule 10 kept.
 */
@RunWith(RobolectricTestRunner::class)
class AccountSignInTest {
  private lateinit var context: Context
  private lateinit var database: HakoDatabase
  private lateinit var scheduler: FakeScheduler
  private lateinit var tokens: TokenStore
  private lateinit var repository: HakoRepository

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    database = newDatabase(context)
    scheduler = FakeScheduler()
    tokens = TokenStore(File(context.filesDir, "tokens-${UUID.randomUUID()}"))
  }

  @After
  fun tearDown() {
    database.close()
  }

  private fun accountSignIn(tracker: FakeTracker): AccountSignIn {
    repository = newRepository(database, scheduler, mapOf(tracker.id to tracker), tokens)
    return AccountSignIn(
      trackers = mapOf(tracker.id to tracker),
      tokenStore = tokens,
      repository = repository,
      aniListClientId = "test-client-id",
    )
  }

  /** AC-2: an unauthorized token is not saved and the result says it was rejected. */
  @Test
  fun unauthorizedTokenIsNotSaved() = runTest {
    val tracker =
      FakeTracker(
        TrackerId.BANGUMI,
        viewerResult = TrackerResult.Failed(TrackerFailure.Unauthorized),
      )

    val result = accountSignIn(tracker).signIn(TrackerId.BANGUMI, "test-bad-token")

    assertEquals(SignInResult.Rejected, result)
    assertNull(tokens.token(TrackerId.BANGUMI))
  }

  /** AC-2: a rejected token is not saved either. */
  @Test
  fun rejectedTokenIsNotSaved() = runTest {
    val tracker =
      FakeTracker(
        TrackerId.HARDCOVER,
        viewerResult = TrackerResult.Failed(TrackerFailure.Rejected("400 invalid token")),
      )

    val result = accountSignIn(tracker).signIn(TrackerId.HARDCOVER, "test-bad-token")

    assertEquals(SignInResult.Rejected, result)
    assertNull(tokens.token(TrackerId.HARDCOVER))
  }

  /** AC-2: a transient failure could not check the token, and also saves nothing. */
  @Test
  fun transientFailureSavesNothing() = runTest {
    val tracker =
      FakeTracker(TrackerId.ANILIST, viewerResult = TrackerResult.Failed(TrackerFailure.Transient))

    val result = accountSignIn(tracker).signIn(TrackerId.ANILIST, "test-unchecked-token")

    assertEquals(SignInResult.Unchecked, result)
    assertNull(tokens.token(TrackerId.ANILIST))
  }

  /**
   * AC-4: a sign-in for a tracker a 401 marked signed out clears the flag (the owed writes are kept
   * and now drain) and queues the drain, while an accepted token is stored.
   */
  @Test
  fun signInClearsTheSignedOutFlagAndEnqueuesTheDrain() = runTest {
    val tracker =
      FakeTracker(TrackerId.ANILIST, viewerResult = TrackerResult.Ok(Viewer("test-viewer")))
    val signIn = accountSignIn(tracker)
    repository.save(SyncState(signedOut = setOf(TrackerId.ANILIST)))

    val result = signIn.signIn(TrackerId.ANILIST, "test-access-token")

    assertEquals(SignInResult.SignedIn("test-viewer"), result)
    assertEquals("test-access-token", tokens.token(TrackerId.ANILIST))
    assertTrue(repository.state().signedOut.isEmpty())
    assertTrue(scheduler.drains.isNotEmpty())
  }

  /** AC-4: signing out deletes the token and clears the signed-out flag. */
  @Test
  fun signOutDeletesTheTokenAndClearsTheFlag() = runTest {
    tokens.save(TrackerId.BANGUMI, "test-token")
    val signIn = accountSignIn(FakeTracker(TrackerId.BANGUMI))
    repository.save(SyncState(signedOut = setOf(TrackerId.BANGUMI)))

    signIn.signOut(TrackerId.BANGUMI)

    assertNull(tokens.token(TrackerId.BANGUMI))
    assertTrue(repository.state().signedOut.isEmpty())
  }
}
