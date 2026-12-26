package com.azusachino.hako.data

import android.content.Context
import com.azusachino.hako.core.model.TrackerId
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** AC-4: tokens live app-privately, one per tracker, and signing out deletes them. */
@RunWith(RobolectricTestRunner::class)
class TokenStoreTest {
  private lateinit var context: Context
  private lateinit var store: TokenStore

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    store = newTokenStore(context)
  }

  @After
  fun tearDown() {
    File(context.filesDir, TokenStore.DIR_NAME).deleteRecursively()
  }

  @Test
  fun tokensAreStoredPerTrackerInAnAppPrivateDirectory() {
    store.save(TrackerId.BANGUMI, "bangumi-token")
    store.save(TrackerId.ANILIST, "anilist-token")

    assertEquals("bangumi-token", store.token(TrackerId.BANGUMI))
    assertEquals("anilist-token", store.token(TrackerId.ANILIST))
    assertEquals(
      mapOf(TrackerId.BANGUMI to "bangumi-token", TrackerId.ANILIST to "anilist-token"),
      store.all(),
    )
    val directory = File(context.filesDir, TokenStore.DIR_NAME)
    assertTrue(directory.isDirectory)
    assertEquals(context.filesDir.canonicalPath, directory.canonicalFile.parent)
  }

  @Test
  fun signingOutDeletesTheToken() {
    store.save(TrackerId.HARDCOVER, "hardcover-token")

    store.delete(TrackerId.HARDCOVER)

    assertNull(store.token(TrackerId.HARDCOVER))
    assertEquals(emptyMap<TrackerId, String>(), store.all())
  }

  /** AC-49: the name lives as long as the token, and never without one. */
  @Test
  fun theAccountNameIsDeletedWithItsToken() {
    store.save(TrackerId.ANILIST, "anilist-token")
    store.saveAccountName(TrackerId.ANILIST, "test-owner")
    assertEquals("test-owner", store.accountName(TrackerId.ANILIST))
    assertEquals(mapOf(TrackerId.ANILIST to "anilist-token"), store.all())

    store.delete(TrackerId.ANILIST)
    store.saveAccountName(TrackerId.ANILIST, "late-answer")

    assertNull(store.accountName(TrackerId.ANILIST))
  }

  /** The backup rules name this exact directory, so the two cannot drift apart. */
  @Test
  fun theDirectoryNameIsTheOneTheBackupRulesExclude() {
    assertEquals("tokens", TokenStore.DIR_NAME)
  }
}
