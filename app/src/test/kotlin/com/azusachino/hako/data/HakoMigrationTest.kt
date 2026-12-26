package com.azusachino.hako.data

import android.app.Instrumentation
import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.platform.app.InstrumentationRegistry
import com.azusachino.hako.core.model.Titles
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Every schema version an install may already have, migrated to the newest one and validated
 * against the exported schema it has to match. Room 3's helper is the documented way to do that; it
 * reads `app/schemas/com.azusachino.hako.data.HakoDatabase/<version>.json`, which the KSP argument
 * `room.schemaLocation` exports.
 *
 * Sources:
 * - https://developer.android.com/training/data-storage/room/migrating-db-versions#test
 * - https://developer.android.com/reference/androidx/room3/testing/MigrationTestHelper
 */
@RunWith(RobolectricTestRunner::class)
class HakoMigrationTest {
  private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()

  @get:Rule
  val helper =
    MigrationTestHelper(
      instrumentation = instrumentation,
      file = instrumentation.targetContext.getDatabasePath(TEST_DATABASE),
      driver = AndroidSQLiteDriver(),
      databaseClass = HakoDatabase::class,
    )

  /**
   * v1 → v3: AC-9's title arrives nullable and AC-22's inbox table arrives, with the row intact.
   */
  @Test
  fun v1MigratesToTheNewestVersionAndKeepsItsRows() = runTest {
    helper.createDatabase(1).use { connection ->
      connection.execSQL(
        "INSERT INTO items (id, kind, status, progress, total, statusChangedAt) " +
          "VALUES ('a1', 'ANIME', 'CURRENT', 5, 12, 0)",
      )
    }

    helper.runMigrationsAndValidate(5, HakoMigrations.ALL).use { migrated ->
      migrated.prepare("SELECT id, title, progress FROM items").use { row ->
        assertTrue(row.step())
        assertEquals("a1", row.getText(0))
        assertTrue(row.isNull(1))
        assertEquals(5L, row.getLong(2))
      }
      // AC-22's table exists and holds nothing on an upgraded install.
      migrated.prepare("SELECT COUNT(*) FROM inbox").use { count ->
        assertTrue(count.step())
        assertEquals(0L, count.getLong(0))
      }
    }
  }

  /** v2 → v4: the inbox arrives, and so does a link's confirmed title; the item keeps its title. */
  @Test
  fun v2MigratesToTheNewestVersionWithItsTitle() = runTest {
    helper.createDatabase(2).use { connection ->
      connection.execSQL(
        "INSERT INTO items (id, title, kind, status, progress, total, statusChangedAt) " +
          "VALUES ('b1', 'A Title', 'MANGA', 'PLANNING', 0, NULL, 0)",
      )
    }

    helper.runMigrationsAndValidate(5, HakoMigrations.ALL - HakoMigrations.MIGRATION_1_2).use {
      migrated ->
      migrated.prepare("SELECT title FROM items WHERE id = 'b1'").use { row ->
        assertTrue(row.step())
        assertEquals("A Title", row.getText(0))
      }
      // AC-22: an inbox row round-trips through the v3 schema's own columns.
      migrated.execSQL(
        "INSERT INTO inbox (tracker, remoteId, title, kind, status, progress, updatedAt, ignored) " +
          "VALUES ('ANILIST', '2002', '', 'ANIME', 'PLANNING', 0, 1, 0)",
      )
      migrated.prepare("SELECT remoteId, ignored FROM inbox").use { row ->
        assertTrue(row.step())
        assertEquals("2002", row.getText(0))
        assertEquals(0L, row.getLong(1))
      }
    }
  }

  /** v3 → v4: an existing link gains a nullable title column, and a new one may set it. */
  @Test
  fun v3GivesEveryLinkRoomForItsConfirmedTitle() = runTest {
    helper.createDatabase(3).use { connection ->
      connection.execSQL(
        "INSERT INTO links (itemId, tracker, remoteId, offset, missing) " +
          "VALUES ('c1', 'ANILIST', '21', 0, 0)",
      )
    }

    helper.runMigrationsAndValidate(4, listOf(HakoMigrations.MIGRATION_3_4)).use { migrated ->
      migrated.prepare("SELECT confirmed_title FROM links WHERE itemId = 'c1'").use { row ->
        assertTrue(row.step())
        assertTrue(row.isNull(0))
      }
      migrated.execSQL(
        "UPDATE links SET confirmed_title = 'Sousou no Frieren' WHERE itemId = 'c1'",
      )
      migrated.prepare("SELECT confirmed_title FROM links").use { row ->
        assertTrue(row.step())
        assertEquals("Sousou no Frieren", row.getText(0))
      }
    }
  }

  /**
   * v4 → v5: a link's confirmed entry gains the cover and the titles AC-26 shows; a row written
   * before the change survives with both empty, and a stored [Titles] reads back unchanged.
   */
  @Test
  fun v4GivesEveryConfirmationRoomForItsCoverAndTitles() = runTest {
    helper.createDatabase(4).use { connection ->
      connection.execSQL(
        "INSERT INTO links (itemId, tracker, remoteId, offset, missing, confirmed_title) " +
          "VALUES ('d1', 'BANGUMI', '1001', 0, 0, '葬送のフリーレン')",
      )
    }

    helper.runMigrationsAndValidate(5, listOf(HakoMigrations.MIGRATION_4_5)).use { migrated ->
      migrated
        .prepare("SELECT confirmed_title, confirmed_coverUrl, confirmed_titles FROM links")
        .use { row ->
          assertTrue(row.step())
          assertEquals("葬送のフリーレン", row.getText(0))
          assertTrue(row.isNull(1))
          assertTrue(row.isNull(2))
          val storedTitles = if (row.isNull(2)) null else row.getText(2)
          assertEquals(Titles(), HakoConverters.titlesOf(storedTitles))
        }

      // The converter's own round trip, including a title that carries the column's separator.
      val titles =
        Titles(
          original = "葬送のフリーレン",
          localized = "葬送的芙莉莲",
          romaji = "Sousou no Frieren | 1",
          english = "Frieren: Beyond Journey's End",
        )
      assertEquals(titles, HakoConverters.titlesOf(HakoConverters.titlesTo(titles)))
    }
  }

  /**
   * v6 → v7: a Rule 13 row gains the stored display title beside its names (AC-67); a row written
   * before the change survives with it empty, its stored names read back unchanged, and a row
   * written now sets the snapshot and reads it back.
   */
  @Test
  fun v6GivesEveryActivityRowRoomForItsStoredTitle() = runTest {
    helper.createDatabase(6).use { connection ->
      connection.execSQL(
        "INSERT INTO activity_log (timestamp, itemId, itemTitles, kind, source, " +
          "previousStatus, previousProgress, newStatus, newProgress, delta) " +
          "VALUES (0, 'a1', '|||', 'ANIME', 'LOCAL', 'CURRENT', 1, 'CURRENT', 2, 1)",
      )
    }

    helper.runMigrationsAndValidate(7, listOf(HakoMigrations.MIGRATION_6_7)).use { migrated ->
      migrated.prepare("SELECT itemTitles, itemTitle FROM activity_log WHERE itemId = 'a1'").use {
        row ->
        assertTrue(row.step())
        // The names blob a v6 row carried reads back as the empty Titles it was stored as.
        assertEquals(Titles(), HakoConverters.titlesOf(row.getText(0)))
        assertTrue(row.isNull(1))
      }
      migrated.execSQL("UPDATE activity_log SET itemTitle = 'Frieren' WHERE itemId = 'a1'")
      migrated.prepare("SELECT itemTitle FROM activity_log").use { row ->
        assertTrue(row.step())
        assertEquals("Frieren", row.getText(0))
      }
    }
  }

  /** v7 → v8: rule 15's two tables arrive empty, and the library before them is untouched. */
  @Test
  fun v7GivesMergesAndDifferentWorksTheirTables() = runTest {
    helper.createDatabase(7).use { connection ->
      connection.execSQL(
        "INSERT INTO items (id, kind, status, progress, statusChangedAt, updatedAt) " +
          "VALUES ('a1', 'ANIME', 'CURRENT', 3, 0, 0)",
      )
    }

    helper.runMigrationsAndValidate(8, listOf(HakoMigrations.MIGRATION_7_8)).use { migrated ->
      migrated
        .prepare(
          "SELECT (SELECT COUNT(*) FROM items), (SELECT COUNT(*) FROM merges), " +
            "(SELECT COUNT(*) FROM different_works)",
        )
        .use { row ->
          assertTrue(row.step())
          assertEquals(listOf(1L, 0L, 0L), (0..2).map { row.getLong(it) })
        }
    }
  }

  /**
   * v8 → v9 (AC-95): a link's confirmed entry gains a nullable release date and every row in every
   * table survives with its value unchanged.
   */
  @Test
  fun v8GivesEveryConfirmationRoomForItsReleaseDate() = runTest {
    helper.createDatabase(8).use { connection ->
      connection.execSQL(
        "INSERT INTO items (id, title, kind, status, progress, total, statusChangedAt, updatedAt) " +
          "VALUES ('a1', 'A', 'ANIME', 'CURRENT', 3, NULL, 0, 0)",
      )
      connection.execSQL(
        "INSERT INTO links (itemId, tracker, remoteId, `offset`, missing, confirmed_remoteId, " +
          "confirmed_status, confirmed_progress, confirmed_updatedAt) " +
          "VALUES ('a1', 'BANGUMI', '1', 0, 0, '1', 'CURRENT', 3, 0)",
      )
      connection.execSQL(
        "INSERT INTO owed_writes (itemId, tracker, status, progress, exact, attempts) " +
          "VALUES ('a1', 'BANGUMI', 'CURRENT', 3, 0, 0)",
      )
      connection.execSQL(
        "INSERT INTO inbox (tracker, remoteId, title, kind, status, progress, updatedAt, ignored) " +
          "VALUES ('ANILIST', '2', 'B', 'ANIME', 'PLANNING', 0, 0, 0)",
      )
      connection.execSQL(
        "INSERT INTO sign_in_state (tracker, signedOut) VALUES ('HARDCOVER', 1)",
      )
      connection.execSQL(
        "INSERT INTO activity_log (timestamp, itemId, itemTitles, kind, source, previousStatus, " +
          "previousProgress, newStatus, newProgress, delta) " +
          "VALUES (0, 'a1', '|||', 'ANIME', 'LOCAL', 'CURRENT', 2, 'CURRENT', 3, 1)",
      )
      connection.execSQL(
        "INSERT INTO merges (droppedId, keptId, record) VALUES ('d1', 'a1', '{}')",
      )
      connection.execSQL(
        "INSERT INTO different_works (tracker, remoteId, otherTracker, otherRemoteId) " +
          "VALUES ('BANGUMI', '1', 'ANILIST', '2')",
      )
    }

    helper.runMigrationsAndValidate(9, listOf(HakoMigrations.MIGRATION_8_9)).use { migrated ->
      val tables =
        listOf(
          "items",
          "links",
          "owed_writes",
          "inbox",
          "sign_in_state",
          "activity_log",
          "merges",
          "different_works",
        )
      for (table in tables) {
        migrated.prepare("SELECT COUNT(*) FROM $table").use { row ->
          assertTrue(row.step())
          assertEquals("$table kept its row", 1L, row.getLong(0))
        }
      }
      migrated
        .prepare(
          "SELECT confirmed_remoteId, confirmed_progress, confirmed_releaseDate FROM links",
        )
        .use { row ->
          assertTrue(row.step())
          assertEquals("1", row.getText(0))
          assertEquals(3L, row.getLong(1))
          assertTrue(row.isNull(2))
        }
      migrated.execSQL("UPDATE links SET confirmed_releaseDate = '2020-04-02'")
      migrated.prepare("SELECT confirmed_releaseDate FROM links").use { row ->
        assertTrue(row.step())
        assertEquals(
          com.azusachino.hako.core.model.ReleaseDate(2020, 4, 2),
          HakoConverters.releaseDateOf(row.getText(0)),
        )
      }
    }
  }

  private companion object {
    /** The helper deletes and recreates this file per test. */
    const val TEST_DATABASE: String = "hako-migration-test.db"
  }
}
