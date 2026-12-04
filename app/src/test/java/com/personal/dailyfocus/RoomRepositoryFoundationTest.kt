package com.personal.dailyfocus

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.personal.dailyfocus.data.ActivityTaskEntity
import com.personal.dailyfocus.data.DailyFocusDatabase
import com.personal.dailyfocus.NotificationScheduler
import com.personal.dailyfocus.migration.LegacyPreferenceMigrator
import com.personal.dailyfocus.migration.LegacyMigrationException
import com.personal.dailyfocus.repository.ActivitiesRepository
import com.personal.dailyfocus.repository.ActivityCategory
import com.personal.dailyfocus.repository.AnalyticsRepository
import com.personal.dailyfocus.repository.CuratedVocabularyCandidateModel
import com.personal.dailyfocus.repository.NotificationsRepository
import com.personal.dailyfocus.repository.ReportsRepository
import com.personal.dailyfocus.repository.VocabularyFormModel
import com.personal.dailyfocus.repository.VocabularyRepository
import com.personal.dailyfocus.repository.VocabularyWordModel
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RoomRepositoryFoundationTest {
    private lateinit var context: Context
    private lateinit var database: DailyFocusDatabase
    private lateinit var vocabularyRepository: VocabularyRepository
    private lateinit var activitiesRepository: ActivitiesRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("daily_focus_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        database = Room.inMemoryDatabaseBuilder(
            context,
            DailyFocusDatabase::class.java,
        ).allowMainThreadQueries().build()
        vocabularyRepository = VocabularyRepository(database)
        activitiesRepository = ActivitiesRepository(database)
    }

    @After
    fun tearDown() {
        database.close()
        context.getSharedPreferences("daily_focus_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun vocabularyUpdatePreservesSavedAndRelatedRows() = runBlocking {
        val savedWordId = vocabularyRepository.upsertEntry("ANCHOR", "Old meaning", "Old example")
        val selected = createWords()
        vocabularyRepository.saveWord(savedWordId)
        vocabularyRepository.addSynonyms(savedWordId, listOf("support"))
        vocabularyRepository.addAntonyms(savedWordId, listOf("drift"))
        vocabularyRepository.addForms(
            savedWordId,
            listOf(VocabularyFormModel("anchored", "verb", "Held firmly.")),
        )
        vocabularyRepository.saveDailySelection(LocalDate.of(2026, 11, 1), selected)

        val updatedId = vocabularyRepository.upsertEntry(
            "anchor",
            "Updated meaning",
            "Updated example",
            partOfSpeech = "noun",
        )

        assertEquals(savedWordId, updatedId)
        assertTrue(vocabularyRepository.isWordSaved(savedWordId))
        val updated = vocabularyRepository.findByWord("ANCHOR")!!
        assertEquals("Updated meaning", updated.meaning)
        assertEquals(listOf("support"), updated.synonyms)
        assertEquals(listOf("drift"), updated.antonyms)
        assertEquals(listOf("anchored"), updated.forms.map { it.formWord })
        assertEquals(selected.map { it.word }, vocabularyRepository.getDailySelection(LocalDate.of(2026, 11, 1))!!.map { it.word })
    }

    @Test
    fun dailySelectionRejectsInvalidWordsAndRollsBackMissingEntry() = runBlocking {
        val words = createWords()
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                vocabularyRepository.saveDailySelection(LocalDate.of(2026, 11, 2), words.take(2))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                vocabularyRepository.saveDailySelection(
                    LocalDate.of(2026, 11, 2),
                    listOf(words[0], words[0], words[2]),
                )
            }
        }
        assertThrows(Exception::class.java) {
            runBlocking {
                vocabularyRepository.saveDailySelection(
                    LocalDate.of(2026, 11, 2),
                    words.take(2) + VocabularyWordModel(id = 9999, word = "MISSING", meaning = ""),
                )
            }
        }
        assertNull(vocabularyRepository.getDailySelection(LocalDate.of(2026, 11, 2)))
    }

    @Test
    fun dailySelectionReturnsPersistedDisplayOrder() = runBlocking {
        val words = createWords()
        val date = LocalDate.of(2026, 11, 3)
        vocabularyRepository.saveDailySelection(date, words)

        assertEquals(words.map { it.word }, vocabularyRepository.getDailySelection(date)!!.map { it.word })
    }

    @Test
    fun vocabularyHistoryGroupsByDateAndPreservesEachSelectionOrder() = runBlocking {
        val words = createWords()
        val olderDate = LocalDate.of(2026, 10, 30)
        val newerDate = LocalDate.of(2026, 11, 1)
        vocabularyRepository.saveDailySelection(olderDate, words)
        vocabularyRepository.saveDailySelection(newerDate, words.reversed())

        val history = vocabularyRepository.getVocabularyHistory()

        assertEquals(listOf(newerDate, olderDate), history.map { it.date })
        assertEquals(words.reversed().map { it.word }, history[0].words.map { it.word })
        assertEquals(words.map { it.word }, history[1].words.map { it.word })
    }

    @Test
    fun vocabularyTestResultsAreReadFromRoomRepository() = runBlocking {
        val analytics = AnalyticsRepository(database)
        analytics.recordVocabularyTest(
            testDate = LocalDate.of(2026, 11, 2),
            questionCount = 4,
            correctAnswers = 3,
            incorrectAnswers = 1,
        )

        val result = analytics.getVocabularyTestResults().single()

        assertEquals(LocalDate.of(2026, 11, 2), result.testDate)
        assertEquals(4, result.questionCount)
        assertEquals(3, result.correctAnswers)
        assertEquals(1, result.incorrectAnswers)
        assertEquals(75, result.score)
    }

    @Test
    fun dailySelectionIsCreatedOnceAndRepairsIncompleteRows() = runBlocking {
        val words = listOf("FIRST", "SECOND", "THIRD", "FOURTH").map { word ->
            val id = vocabularyRepository.upsertEntry(word, "Meaning of $word", "Example of $word")
            VocabularyWordModel(id = id, word = word, meaning = "Meaning of $word")
        }
        val date = LocalDate.of(2026, 11, 4)
        val firstResult = vocabularyRepository.getOrCreateDailySelection(date)
        val repeatedResult = vocabularyRepository.getOrCreateDailySelection(date)

        assertTrue(firstResult.created)
        assertFalse(repeatedResult.created)
        assertEquals(firstResult.words, repeatedResult.words)
        assertEquals(firstResult.words.map { it.word }, vocabularyRepository.getDailySelection(date)!!.map { it.word })
        assertEquals(1, database.dailyVocabularySelectionDao().getAllSelections().size)

        val incompleteDate = date.plusDays(1)
        val selectionId = database.dailyVocabularySelectionDao().insertSelection(
            com.personal.dailyfocus.data.DailyVocabularySelectionEntity(
                selectedDate = incompleteDate.toString(),
            ),
        )
        database.dailyVocabularySelectionDao().insertWords(
            words.take(2).mapIndexed { index, word ->
                com.personal.dailyfocus.data.DailySelectionWordEntity(
                    selectionId = selectionId,
                    wordId = word.id,
                    displayOrder = index,
                )
            },
        )

        val repaired = vocabularyRepository.getOrCreateDailySelection(incompleteDate)
        assertTrue(repaired.created)
        assertEquals(3, repaired.words.size)
        assertEquals(3, repaired.words.map { it.id }.distinct().size)
        assertEquals(repaired.words.map { it.word }, vocabularyRepository.getDailySelection(incompleteDate)!!.map { it.word })
    }

    @Test
    fun nextDateUsesNewWordsBeforeRepeatingPreviousSelection() = runBlocking {
        repeat(6) { index ->
            val word = "WORD$index"
            vocabularyRepository.upsertEntry(word, "Meaning of $word", "Example of $word")
        }

        val firstDay = vocabularyRepository.getOrCreateDailySelection(LocalDate.of(2026, 11, 6))
        val secondDay = vocabularyRepository.getOrCreateDailySelection(LocalDate.of(2026, 11, 7))

        assertTrue(
            firstDay.words.map { it.id }.toSet()
                .intersect(secondDay.words.map { it.id }.toSet())
                .isEmpty(),
        )
    }

    @Test
    fun dailySelectionUsesRankedCuratedCandidatesAndPreservesSavedHistory() = runBlocking {
        val legacyWords = listOf("LEGACY_ONE", "LEGACY_TWO", "LEGACY_THREE").map { word ->
            val id = vocabularyRepository.upsertEntry(word, "Meaning of $word", "Example of $word")
            VocabularyWordModel(id = id, word = word, meaning = "Meaning of $word")
        }
        vocabularyRepository.saveWord(legacyWords.first().id)
        val historyDate = LocalDate.of(2026, 11, 5)
        vocabularyRepository.saveDailySelection(historyDate, legacyWords)

        val candidates = (1..6).map { index ->
            CuratedVocabularyCandidateModel(
                word = "rankedword$index",
                frequencyRank = 200 + index,
                practicalityScore = 100.0 - index,
            )
        }
        vocabularyRepository.storeCuratedPool("curated-selection-test", candidates)

        val firstDay = vocabularyRepository.getOrCreateDailySelection(historyDate.plusDays(1))
        val secondDay = vocabularyRepository.getOrCreateDailySelection(historyDate.plusDays(2))

        assertTrue(firstDay.words.all { it.word in candidates.map(CuratedVocabularyCandidateModel::word) })
        assertTrue(secondDay.words.all { it.word in candidates.map(CuratedVocabularyCandidateModel::word) })
        assertTrue(firstDay.words.map { it.id }.toSet().intersect(secondDay.words.map { it.id }.toSet()).isEmpty())
        assertTrue(firstDay.words.all { it.meaning.isBlank() && it.definitions.isEmpty() })
        assertTrue(vocabularyRepository.isWordSaved(legacyWords.first().id))
        assertTrue(vocabularyRepository.getVocabularyHistory().any { it.date == historyDate })
    }

    @Test
    fun tasksAreFifoAndCompletedPendingAndDeletedAreSeparated() = runBlocking {
        val dao = database.activityTaskDao()
        dao.insert(ActivityTaskEntity("later", "Later", category = "reading", createdAtEpoch = 20))
        dao.insert(ActivityTaskEntity("first", "First", category = "reading", createdAtEpoch = 10))
        dao.insert(ActivityTaskEntity("coding", "Coding", category = "coding", createdAtEpoch = 5))

        assertEquals("first", activitiesRepository.getNextPendingTask(ActivityCategory.READING)!!.id)
        activitiesRepository.completeTask("first")
        activitiesRepository.deleteTask("later")

        assertEquals(listOf("coding"), activitiesRepository.getPendingTasks().map { it.id })
        assertEquals(listOf("first"), activitiesRepository.getCompletedTasks().map { it.id })
        assertEquals(listOf("later"), activitiesRepository.getDeletedTasks().map { it.id })
        val deletedTask = activitiesRepository.getAllTasks().single { it.id == "later" }
        assertTrue(deletedTask.deleted)
        assertFalse(deletedTask.completed)
    }

    @Test
    fun repositoryAssignsStrictFifoOrderWithinCategory() = runBlocking {
        activitiesRepository.createTask(
            title = "Created first",
            description = "",
            category = ActivityCategory.READING,
            displayOrder = 20,
        )
        activitiesRepository.createTask(
            title = "Created second",
            description = "",
            category = ActivityCategory.READING,
            displayOrder = 0,
        )

        assertEquals(
            "Created first",
            activitiesRepository.getNextPendingTask(ActivityCategory.READING)?.title,
        )
    }

    @Test
    fun completingCurrentTaskPromotesNextPendingTaskWithoutDeletingRecords() = runBlocking {
        val firstId = activitiesRepository.createTask("First", "", ActivityCategory.CODING)
        val secondId = activitiesRepository.createTask("Second", "", ActivityCategory.CODING)
        val thirdId = activitiesRepository.createTask("Third", "", ActivityCategory.CODING)

        assertEquals(firstId, activitiesRepository.getNextPendingTask(ActivityCategory.CODING)?.id)
        activitiesRepository.completeTask(firstId)
        assertEquals(secondId, activitiesRepository.getNextPendingTask(ActivityCategory.CODING)?.id)
        activitiesRepository.completeTask(secondId)
        assertEquals(thirdId, activitiesRepository.getNextPendingTask(ActivityCategory.CODING)?.id)
        assertEquals(setOf(firstId, secondId), activitiesRepository.getCompletedTasks().map { it.id }.toSet())
        assertEquals(3, activitiesRepository.getAllTasks().size)
    }

    @Test
    fun editingCompletedTaskPreservesItsCompletionAndCreationRecords() = runBlocking {
        val dueDate = LocalDate.of(2026, 12, 1)
        val taskId = activitiesRepository.createTask(
            title = "Read the first chapter",
            description = "Original note",
            category = ActivityCategory.READING,
            dueDate = dueDate,
        )
        activitiesRepository.completeTask(taskId)
        val completedTask = activitiesRepository.getAllTasks().single()

        activitiesRepository.updateTask(
            taskId = taskId,
            title = "Read the revised chapter",
            description = "Updated note",
            dueDate = dueDate.plusDays(2),
        )

        val updatedTask = activitiesRepository.getAllTasks().single()
        assertEquals("Read the revised chapter", updatedTask.title)
        assertEquals("Updated note", updatedTask.description)
        assertEquals(dueDate.plusDays(2), updatedTask.dueDate)
        assertEquals(completedTask.createdAtEpoch, updatedTask.createdAtEpoch)
        assertEquals(completedTask.completedAtEpoch, updatedTask.completedAtEpoch)
        assertTrue(updatedTask.completed)
        assertFalse(updatedTask.deleted)
    }

    @Test
    fun scheduledNotificationsReflectTasksAndDoNotDuplicateOnRetry() = runBlocking {
        val reportDate = LocalDate.now().plusDays(5)
        activitiesRepository.createTask(
            "Due tomorrow",
            "",
            ActivityCategory.READING,
            dueDate = reportDate.plusDays(1),
        )
        activitiesRepository.createTask(
            "Past due",
            "",
            ActivityCategory.TRADING,
            dueDate = reportDate.minusDays(1),
        )
        activitiesRepository.createTask("No due date", "", ActivityCategory.CODING)
        val completedId = activitiesRepository.createTask(
            "Already complete",
            "",
            ActivityCategory.DESIGNING,
            dueDate = reportDate,
        )
        activitiesRepository.completeTask(completedId)

        val repository = NotificationsRepository(database)
        val firstRun = repository.createDailyNotifications(reportDate, 1234L)
        firstRun.forEach { repository.updateDeliveryStatus(it.id, "sent", 1234L) }
        val retry = repository.createDailyNotifications(reportDate, 1234L)

        assertEquals(
            setOf("daily_task_reminder", "upcoming_task", "unfinished_task", "missed_task"),
            firstRun.map { it.type }.toSet(),
        )
        assertEquals(firstRun.map { it.id }.toSet(), retry.map { it.id }.toSet())
        assertTrue(retry.all { it.status == "sent" })
        assertEquals(4, repository.getAll().size)
        assertEquals("Due tomorrow (due ${reportDate.plusDays(1)})", firstRun.single { it.type == "upcoming_task" }.message)
        assertTrue(firstRun.single { it.type == "missed_task" }.message.contains("1 unfinished task"))
        assertTrue(firstRun.all { it.scheduledAtEpoch == 1234L })
    }

    @Test
    fun taskCompletionNotificationIsDeduplicatedAndCanBeMarkedRead() = runBlocking {
        val taskId = activitiesRepository.createTask("Finish chapter", "", ActivityCategory.READING)
        activitiesRepository.completeTask(taskId)
        val notifications = NotificationsRepository(database)

        val first = notifications.recordTaskCompletion(taskId)!!
        val retry = notifications.recordTaskCompletion(taskId)!!
        notifications.markRead(first.id)

        assertEquals(first.id, retry.id)
        assertEquals(1, notifications.getAll().size)
        assertEquals(0, notifications.getUnreadCount())
        val stored = notifications.getAll().single()
        assertTrue(stored.isRead)
        assertEquals(taskId, stored.taskId)
        assertEquals("reading", stored.category)
        assertEquals("productivity_update", stored.type)
    }

    @Test
    fun dailyTaskReportUsesActualTasksAndUpdatesTheSameDateRecord() = runBlocking {
        val taskId = activitiesRepository.createTask(
            "Read a chapter",
            "Review notes",
            ActivityCategory.READING,
            dueDate = LocalDate.now(),
        )
        val repository = ReportsRepository(database)

        val first = repository.generateDailyTaskReport(LocalDate.now())
        activitiesRepository.completeTask(taskId)
        val updated = repository.generateDailyTaskReport(LocalDate.now())
        val tasks = JSONObject(updated.payloadJson)
            .getJSONArray("categories")
            .getJSONObject(0)
            .getJSONArray("tasks")

        assertEquals(first.id, updated.id)
        assertEquals(1, repository.getAll().size)
        assertEquals("Read a chapter", tasks.getJSONObject(0).getString("title"))
        assertEquals("completed", tasks.getJSONObject(0).getString("status"))
        assertEquals("Review notes", tasks.getJSONObject(0).getString("description"))
    }

    @Test
    fun notificationMigrationPreservesLegacyRecordsAndAddsSafeDefaults() {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(4) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            db.execSQL(
                                """
                                CREATE TABLE notification_records (
                                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                    type TEXT NOT NULL,
                                    title TEXT NOT NULL,
                                    message TEXT NOT NULL,
                                    scheduledAtEpoch INTEGER,
                                    sentAtEpoch INTEGER,
                                    status TEXT NOT NULL,
                                    createdAtEpoch INTEGER NOT NULL
                                )
                                """.trimIndent(),
                            )
                            db.execSQL(
                                """
                                INSERT INTO notification_records
                                    (id, type, title, message, scheduledAtEpoch, sentAtEpoch, status, createdAtEpoch)
                                VALUES (7, 'legacy', 'Saved notice', 'Original content', 100, 110, 'sent', 90)
                                """.trimIndent(),
                            )
                        }

                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                    },
                )
                .build(),
        )

        try {
            val migratedDb = helper.writableDatabase
            DailyFocusDatabase.MIGRATION_4_5.migrate(migratedDb)
            val cursor = migratedDb.query(
                """
                SELECT type, title, message, scheduledAtEpoch, sentAtEpoch, status, createdAtEpoch,
                       isRead, dedupeKey, taskId, category, readAtEpoch
                FROM notification_records WHERE id = 7
                """.trimIndent(),
            )
            cursor.use {
                assertTrue(it.moveToFirst())
                assertEquals("legacy", it.getString(0))
                assertEquals("Saved notice", it.getString(1))
                assertEquals("Original content", it.getString(2))
                assertEquals(100L, it.getLong(3))
                assertEquals(110L, it.getLong(4))
                assertEquals("sent", it.getString(5))
                assertEquals(90L, it.getLong(6))
                assertEquals(0, it.getInt(7))
                assertTrue(it.isNull(8))
                assertTrue(it.isNull(9))
                assertTrue(it.isNull(10))
                assertTrue(it.isNull(11))
            }
        } finally {
            helper.close()
        }
    }

    @Test
    fun dailyReminderIsScheduledAtFiveInTheCurrentLocalTimeZone() {
        val date = LocalDate.of(2026, 12, 4)
        val reminder = Instant.ofEpochMilli(NotificationScheduler.reminderTimeMillis(date))
            .atZone(ZoneId.systemDefault())

        assertEquals(date, reminder.toLocalDate())
        assertEquals(5, reminder.hour)
        assertEquals(0, reminder.minute)
    }

    @Test
    fun migrationRetryAfterFailureIsAtomicAndDoesNotDuplicateImports() = runBlocking {
        setValidLegacyPreferences()
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER reject_legacy_trading
            BEFORE INSERT ON activity_tasks
            WHEN NEW.id = 'legacy-priority-trading'
            BEGIN
                SELECT RAISE(ABORT, 'test migration failure');
            END
            """.trimIndent(),
        )

        assertThrows(Exception::class.java) {
            runBlocking { LegacyPreferenceMigrator.migrate(context, database) }
        }
        assertTrue(database.vocabularyEntryDao().getAll().isEmpty())
        assertTrue(database.activityTaskDao().getAllTasks().isEmpty())

        database.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_legacy_trading")
        val result = LegacyPreferenceMigrator.migrate(context, database)
        assertFalse(result.alreadyComplete)
        assertEquals(2, result.dailySelectionsImported)
        assertEquals(4, result.activityTasksImported)

        val retry = LegacyPreferenceMigrator.migrate(context, database)
        assertTrue(retry.alreadyComplete)
        assertEquals(4, database.activityTaskDao().getAllTasks().size)
        assertEquals(2, database.dailyVocabularySelectionDao().getAllSelections().size)
    }

    @Test
    fun migrationDoesNotOverwriteExistingVocabularyAndReportsInvalidSelections() = runBlocking {
        val existingId = vocabularyRepository.upsertEntry("WORD1", "Existing meaning", "Existing example")
        setValidLegacyPreferences()
        val preferences = context.getSharedPreferences("daily_focus_prefs", Context.MODE_PRIVATE)
        preferences.edit().putString("daily_words", jsonWords(listOf("WORD1", "WORD2"))).commit()

        val exception = assertThrows(LegacyMigrationException::class.java) {
            runBlocking { LegacyPreferenceMigrator.migrate(context, database) }
        }
        assertTrue(exception.issues.any { it.preferenceKey == "daily_words" })
        assertEquals("Existing meaning", vocabularyRepository.findByWord("WORD1")!!.meaning)
        assertNull(vocabularyRepository.findByWord("WORD2"))

        preferences.edit().putString("daily_words", jsonWords(listOf("WORD1", "WORD2", "WORD3"))).commit()
        LegacyPreferenceMigrator.migrate(context, database)
        assertEquals(existingId, vocabularyRepository.findByWord("WORD1")!!.id)
        assertEquals("Existing meaning", vocabularyRepository.findByWord("WORD1")!!.meaning)
        assertTrue(vocabularyRepository.findByWord("WORD2") != null)
    }

    private suspend fun createWords(): List<VocabularyWordModel> =
        listOf("ZULU", "ALPHA", "MIKE").map { word ->
            val id = vocabularyRepository.upsertEntry(word, "Meaning of $word", "Example of $word")
            VocabularyWordModel(id = id, word = word, meaning = "Meaning of $word")
        }

    private fun setValidLegacyPreferences() {
        val words = listOf("WORD1", "WORD2", "WORD3")
        val history = JSONArray().put(
            JSONObject()
                .put("date", "2026-11-01")
                .put("words", JSONArray(jsonWords(words))),
        )
        val preferences = context.getSharedPreferences("daily_focus_prefs", Context.MODE_PRIVATE)
        preferences.edit()
            .putString("saved_vocabulary_words", jsonWords(listOf("WORD1")))
            .putString("daily_words", jsonWords(words))
            .putString("daily_words_date", "2026-11-02")
            .putString("daily_vocabulary_history", history.toString())
            .putString("vocabulary_history", "WORD1|WORD2")
            .putString("recent_words", "WORD2|WORD3")
            .putString("priority_reading", "Read daily")
            .putString("priority_trading", "Trade daily")
            .putString("priority_coding", "Code daily")
            .putString("priority_designing", "Design daily")
            .commit()
    }

    private fun jsonWords(words: List<String>): String =
        JSONArray().apply {
            words.forEach { word ->
                put(
                    JSONObject()
                        .put("word", word)
                        .put("meaning", "Meaning of $word")
                        .put("example", "Example of $word"),
                )
            }
        }.toString()
}
