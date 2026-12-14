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
 * AC-74: `MIGRATION_5_6` on the owner's real data — a v5 database holding items, links (with a
 * confirmed entry), inbox rows and owed writes migrates to v6 with **no row lost**, the items'
 * cover and titles backfilled from their links and `updatedAt` from `statusChangedAt`, the inbox
 * gaining its cover and titles columns, `activity_log` created empty, and the migrated schema equal
 * to the exported `6.json` (which `runMigrationsAndValidate` checks).
 */
@RunWith(RobolectricTestRunner::class)
class Migration5To6Test {
  private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()

  @get:Rule
  val helper =
    MigrationTestHelper(
      instrumentation = instrumentation,
      file = instrumentation.targetContext.getDatabasePath(TEST_DATABASE),
      driver = AndroidSQLiteDriver(),
      databaseClass = HakoDatabase::class,
    )

  /** AC-74: every v5 row survives, and the app-owned columns arrive already filled. */
  @Test
  fun aV5DatabaseMigratesWithoutLosingARowAndBackfillsWhatTheOwnerHad() = runTest {
    helper.createDatabase(5).use { connection ->
      // Two items: one with two links (Bangumi's confirmed entry carries a cover and titles and
      // so wins the backfill over AniList's, which carries only a cover), one with no link at all.
      connection.execSQL(
        "INSERT INTO items (id, kind, status, progress, total, statusChangedAt) " +
          "VALUES ('f1', 'ANIME', 'CURRENT', 5, 12, 1000)",
      )
      connection.execSQL(
        "INSERT INTO items (id, kind, status, progress, total, statusChangedAt) " +
          "VALUES ('f2', 'BOOK', 'PLANNING', 0, NULL, 2000)",
      )
      connection.execSQL(
        "INSERT INTO links (itemId, tracker, remoteId, offset, missing, " +
          "confirmed_remoteId, confirmed_status, confirmed_progress, confirmed_updatedAt, " +
          "confirmed_title, confirmed_coverUrl, confirmed_titles) " +
          "VALUES ('f1', 'ANILIST', '21', 0, 0, '21', 'CURRENT', 5, 1500, " +
          "'AniList Name', 'https://example.test/anilist.jpg', NULL)",
      )
      connection.execSQL(
        "INSERT INTO links (itemId, tracker, remoteId, offset, missing, " +
          "confirmed_remoteId, confirmed_status, confirmed_progress, confirmed_updatedAt, " +
          "confirmed_title, confirmed_coverUrl, confirmed_titles) " +
          "VALUES ('f1', 'BANGUMI', '1001', 0, 0, '1001', 'CURRENT', 5, 1600, " +
          "'Bangumi Name', 'https://example.test/bangumi.jpg', " +
          "'Original|Localized||')",
      )
      // The other half of a v5 library: a pending write and an inbox entry the owner has not
      // answered yet — neither may be dropped by the upgrade.
      connection.execSQL(
        "INSERT INTO owed_writes (itemId, tracker, status, progress, exact, attempts, dueAt, failure) " +
          "VALUES ('f1', 'ANILIST', 'CURRENT', 6, 0, 1, NULL, NULL)",
      )
      connection.execSQL(
        "INSERT INTO inbox (tracker, remoteId, title, kind, status, progress, updatedAt, ignored) " +
          "VALUES ('BANGUMI', '77', '', 'ANIME', 'PLANNING', 0, 3000, 0)",
      )
    }

    helper.runMigrationsAndValidate(6, listOf(HakoMigrations.MIGRATION_5_6)).use { migrated ->
      // No row lost: every v5 table still holds exactly what it held.
      migrated.prepare("SELECT COUNT(*) FROM items").use { row ->
        assertTrue(row.step())
        assertEquals(2L, row.getLong(0))
      }
      migrated.prepare("SELECT COUNT(*) FROM links").use { row ->
        assertTrue(row.step())
        assertEquals(2L, row.getLong(0))
      }
      migrated.prepare("SELECT COUNT(*) FROM owed_writes").use { row ->
        assertTrue(row.step())
        assertEquals(1L, row.getLong(0))
      }
      migrated.prepare("SELECT COUNT(*) FROM inbox").use { row ->
        assertTrue(row.step())
        assertEquals(1L, row.getLong(0))
      }
      // The backfill: the linked item's cover and titles come from its Bangumi confirmation (the
      // display order a v0.2 grid read them in) and its last edit from statusChangedAt; the
      // 0-link item keeps both empty and its own instant.
      migrated.prepare("SELECT coverUrl, titles, updatedAt FROM items WHERE id = 'f1'").use { row ->
        assertTrue(row.step())
        assertEquals("https://example.test/bangumi.jpg", row.getText(0))
        assertEquals(
          Titles(original = "Original", localized = "Localized"),
          HakoConverters.titlesOf(row.getText(1)),
        )
        assertEquals(1000L, row.getLong(2))
      }
      migrated.prepare("SELECT coverUrl, titles, updatedAt FROM items WHERE id = 'f2'").use { row ->
        assertTrue(row.step())
        assertTrue(row.isNull(0))
        assertTrue(row.isNull(1))
        assertEquals(2000L, row.getLong(2))
      }
      // The inbox rows gain the columns with nothing in them; a later pull fills them.
      migrated.prepare("SELECT coverUrl, titles FROM inbox").use { row ->
        assertTrue(row.step())
        assertTrue(row.isNull(0))
        assertTrue(row.isNull(1))
      }
      // A link's confirmed entry gains the ISBN and total Rule 14's guards read, empty on the
      // rows that arrived before the change.
      migrated.prepare("SELECT confirmed_isbn, confirmed_total FROM links").use { row ->
        assertTrue(row.step())
        assertTrue(row.isNull(0))
        assertTrue(row.isNull(1))
      }
      // Rule 13's log arrives empty: history starts at the upgrade.
      migrated.prepare("SELECT COUNT(*) FROM activity_log").use { row ->
        assertTrue(row.step())
        assertEquals(0L, row.getLong(0))
      }
    }
  }

  /**
   * AC-74: the names merge field by field across the links, the way v0.2's `Library.titles` read
   * them — an empty `Titles()` encodes as the *non-NULL* `'|||'`, so a link that carried no names
   * must not shadow one that did, and a Bangumi blob with only the original name keeps the romaji
   * and english only AniList confirmed.
   */
  @Test
  fun theTitlesBackfillMergesFieldByFieldAcrossTheLinks() = runTest {
    val anilistNames =
      Titles(romaji = "Sousou no Frieren", english = "Frieren: Beyond Journey's End")
    helper.createDatabase(5).use { connection ->
      // Item 'shadowed': a Bangumi read that carried no names ('|||', not NULL) and an AniList
      // link whose blob has the romaji and english — v0.2 displayed both.
      connection.execSQL(
        "INSERT INTO items (id, kind, status, progress, total, statusChangedAt) " +
          "VALUES ('shadowed', 'ANIME', 'CURRENT', 5, 12, 1000)",
      )
      connection.execSQL(
        "INSERT INTO links (itemId, tracker, remoteId, offset, missing, " +
          "confirmed_remoteId, confirmed_status, confirmed_progress, confirmed_updatedAt, " +
          "confirmed_titles) VALUES ('shadowed', 'BANGUMI', '1001', 0, 0, '1001', 'CURRENT', 5, " +
          "1600, '" +
          HakoConverters.titlesTo(Titles()) +
          "')",
      )
      connection.execSQL(
        "INSERT INTO links (itemId, tracker, remoteId, offset, missing, " +
          "confirmed_remoteId, confirmed_status, confirmed_progress, confirmed_updatedAt, " +
          "confirmed_titles) VALUES ('shadowed', 'ANILIST', '21', 0, 0, '21', 'CURRENT', 5, " +
          "1500, '" +
          HakoConverters.titlesTo(anilistNames) +
          "')",
      )
      // Item 'split': Bangumi carries only the original name; AniList only the romaji and
      // english. v0.2 merged all three fields across the two links.
      connection.execSQL(
        "INSERT INTO items (id, kind, status, progress, total, statusChangedAt) " +
          "VALUES ('split', 'MANGA', 'CURRENT', 2, NULL, 2000)",
      )
      connection.execSQL(
        "INSERT INTO links (itemId, tracker, remoteId, offset, missing, " +
          "confirmed_remoteId, confirmed_status, confirmed_progress, confirmed_updatedAt, " +
          "confirmed_titles) VALUES ('split', 'BANGUMI', '1002', 0, 0, '1002', 'CURRENT', 2, " +
          "1600, '" +
          HakoConverters.titlesTo(Titles(original = "Bangumi Original")) +
          "')",
      )
      connection.execSQL(
        "INSERT INTO links (itemId, tracker, remoteId, offset, missing, " +
          "confirmed_remoteId, confirmed_status, confirmed_progress, confirmed_updatedAt, " +
          "confirmed_titles) VALUES ('split', 'ANILIST', '22', 0, 0, '22', 'CURRENT', 2, " +
          "1500, '" +
          HakoConverters.titlesTo(
            Titles(romaji = "Frieren", english = "Frieren: Beyond Journey's End"),
          ) +
          "')",
      )
    }

    helper.runMigrationsAndValidate(6, listOf(HakoMigrations.MIGRATION_5_6)).use { migrated ->
      migrated.prepare("SELECT titles FROM items WHERE id = 'shadowed'").use { row ->
        assertTrue(row.step())
        assertEquals(anilistNames, HakoConverters.titlesOf(row.getText(0)))
      }
      migrated.prepare("SELECT titles FROM items WHERE id = 'split'").use { row ->
        assertTrue(row.step())
        assertEquals(
          Titles(
            original = "Bangumi Original",
            romaji = "Frieren",
            english = "Frieren: Beyond Journey's End",
          ),
          HakoConverters.titlesOf(row.getText(0)),
        )
      }
    }
  }

  private companion object {
    /** The helper deletes and recreates this file per test. */
    const val TEST_DATABASE: String = "hako-migration-5-6-test.db"
  }
}
