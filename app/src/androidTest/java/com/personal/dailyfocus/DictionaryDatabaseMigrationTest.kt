package com.personal.dailyfocus

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.dailyfocus.data.DailyFocusDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DictionaryDatabaseMigrationTest {
    private val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        DailyFocusDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migrationFromVersionThreePreservesSavedWordsAndDailyHistory() {
        val databaseName = "dictionary_migration_test"
        helper.createDatabase(databaseName, 3).use { database ->
            database.execSQL(
                """
                INSERT INTO vocabulary_entries
                    (id, word, normalizedWord, meaning, exampleSentence, partOfSpeech,
                     pronunciation, source, apiPayloadJson, apiLastFetchedAtEpoch,
                     createdAtEpoch, updatedAtEpoch)
                VALUES
                    (1, 'ONE', 'ONE', 'Meaning one', 'Example one', NULL,
                     NULL, 'legacy', NULL, NULL, 1, 1),
                    (2, 'TWO', 'TWO', 'Meaning two', 'Example two', NULL,
                     NULL, 'legacy', NULL, NULL, 1, 1),
                    (3, 'THREE', 'THREE', 'Meaning three', 'Example three', NULL,
                     NULL, 'legacy', NULL, NULL, 1, 1)
                """.trimIndent(),
            )
            database.execSQL("INSERT INTO saved_vocabulary (entryId, savedAtEpoch) VALUES (1, 10)")
            database.execSQL(
                """
                INSERT INTO daily_vocabulary_selections
                    (id, selectedDate, selectedAtEpoch, createdAtEpoch)
                VALUES (1, '2026-11-12', 10, 10)
                """.trimIndent(),
            )
            database.execSQL(
                """
                INSERT INTO daily_selection_words (selectionId, wordId, displayOrder)
                VALUES (1, 1, 0), (1, 2, 1), (1, 3, 2)
                """.trimIndent(),
            )
            database.execSQL(
                "INSERT INTO vocabulary_rotation_history (entryId, historyType) VALUES (1, 'general')",
            )
        }

        helper.runMigrationsAndValidate(
            databaseName,
            4,
            true,
            DailyFocusDatabase.MIGRATION_3_4,
        ).use { database ->
            database.query("SELECT COUNT(*) FROM saved_vocabulary").use { cursor ->
                cursor.moveToFirst()
                assertEquals(1, cursor.getInt(0))
            }
            database.query(
                "SELECT COUNT(*) FROM daily_selection_words WHERE selectionId = 1",
            ).use { cursor ->
                cursor.moveToFirst()
                assertEquals(3, cursor.getInt(0))
            }
            database.query(
                "SELECT historyType FROM vocabulary_rotation_history WHERE entryId = 1",
            ).use { cursor ->
                cursor.moveToFirst()
                assertEquals("general", cursor.getString(0))
            }
            database.query(
                "SELECT audioUrl, apiCacheStatus FROM vocabulary_entries WHERE id = 1",
            ).use { cursor ->
                cursor.moveToFirst()
                assertNull(cursor.getString(0))
                assertEquals("none", cursor.getString(1))
            }
            database.query("SELECT COUNT(*) FROM vocabulary_definitions").use { cursor ->
                cursor.moveToFirst()
                assertEquals(0, cursor.getInt(0))
            }
        }
    }
}
