package com.personal.dailyfocus.data

import android.content.Context
import androidx.room.Database
import androidx.room.migration.Migration
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        VocabularyEntryEntity::class,
        VocabularySynonymEntity::class,
        VocabularyAntonymEntity::class,
        VocabularyFormEntity::class,
        SavedVocabularyEntity::class,
        DailyVocabularySelectionEntity::class,
        DailySelectionWordEntity::class,
        ActivityTaskEntity::class,
        VocabularyTestResultEntity::class,
        NotificationRecordEntity::class,
        ReportRecordEntity::class,
        MigrationStateEntity::class,
        VocabularyRotationHistoryEntity::class,
        CuratedVocabularyCandidateEntity::class,
        VocabularyDefinitionEntity::class,
        VocabularyVisitDayEntity::class,
    ],
    version = 6,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class DailyFocusDatabase : RoomDatabase() {
    abstract fun vocabularyEntryDao(): VocabularyEntryDao
    abstract fun savedVocabularyDao(): SavedVocabularyDao
    abstract fun dailyVocabularySelectionDao(): DailyVocabularySelectionDao
    abstract fun activityTaskDao(): ActivityTaskDao
    abstract fun vocabularyTestResultDao(): VocabularyTestResultDao
    abstract fun notificationRecordDao(): NotificationRecordDao
    abstract fun reportRecordDao(): ReportRecordDao
    abstract fun migrationStateDao(): MigrationStateDao
    abstract fun vocabularyRotationHistoryDao(): VocabularyRotationHistoryDao
    abstract fun curatedVocabularyDao(): CuratedVocabularyDao
    abstract fun vocabularyVisitDao(): VocabularyVisitDao

    companion object {
        @Volatile
        private var INSTANCE: DailyFocusDatabase? = null

        fun getInstance(context: Context): DailyFocusDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    DailyFocusDatabase::class.java,
                    "daily_focus_db",
                )
                    .addMigrations(MIGRATION_1_2)
                    .addMigrations(MIGRATION_2_3)
                    .addMigrations(MIGRATION_3_4)
                    .addMigrations(MIGRATION_4_5)
                    .addMigrations(MIGRATION_5_6)
                    .build()
                    .also { INSTANCE = it }
            }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS migration_state (
                        migrationId TEXT NOT NULL PRIMARY KEY,
                        completedAtEpoch INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS vocabulary_rotation_history (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        entryId INTEGER NOT NULL,
                        historyType TEXT NOT NULL,
                        FOREIGN KEY(entryId) REFERENCES vocabulary_entries(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS
                    index_vocabulary_rotation_history_entryId_historyType
                    ON vocabulary_rotation_history(entryId, historyType)
                    """.trimIndent(),
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS curated_vocabulary_candidates (
                        normalizedWord TEXT NOT NULL PRIMARY KEY,
                        word TEXT NOT NULL,
                        frequencyRank INTEGER NOT NULL,
                        practicalityScore REAL NOT NULL,
                        curationVersion TEXT NOT NULL,
                        curatedAtEpoch INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS
                    index_curated_vocabulary_candidates_frequencyRank
                    ON curated_vocabulary_candidates(frequencyRank)
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS
                    index_curated_vocabulary_candidates_practicalityScore
                    ON curated_vocabulary_candidates(practicalityScore)
                    """.trimIndent(),
                )
            }
        }

        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE vocabulary_entries ADD COLUMN audioUrl TEXT DEFAULT NULL")
                db.execSQL(
                    "ALTER TABLE vocabulary_entries ADD COLUMN apiCacheStatus TEXT NOT NULL DEFAULT 'none'",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS vocabulary_definitions (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        entryId INTEGER NOT NULL,
                        displayOrder INTEGER NOT NULL,
                        partOfSpeech TEXT,
                        definition TEXT NOT NULL,
                        exampleSentence TEXT,
                        FOREIGN KEY(entryId) REFERENCES vocabulary_entries(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS
                    index_vocabulary_definitions_entryId_displayOrder
                    ON vocabulary_definitions(entryId, displayOrder)
                    """.trimIndent(),
                )
            }
        }

        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notification_records ADD COLUMN dedupeKey TEXT")
                db.execSQL("ALTER TABLE notification_records ADD COLUMN taskId TEXT")
                db.execSQL("ALTER TABLE notification_records ADD COLUMN category TEXT")
                db.execSQL(
                    "ALTER TABLE notification_records ADD COLUMN isRead INTEGER NOT NULL DEFAULT 0",
                )
                db.execSQL("ALTER TABLE notification_records ADD COLUMN readAtEpoch INTEGER")
                db.execSQL(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS
                    index_notification_records_dedupeKey
                    ON notification_records(dedupeKey)
                    """.trimIndent(),
                )
            }
        }

        internal val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS vocabulary_visit_days (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        visitDate TEXT NOT NULL,
                        visitedAtEpoch INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS
                    index_vocabulary_visit_days_visitDate
                    ON vocabulary_visit_days(visitDate)
                    """.trimIndent(),
                )
            }
        }
    }
}
