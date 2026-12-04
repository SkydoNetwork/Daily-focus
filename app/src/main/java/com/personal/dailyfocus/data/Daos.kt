package com.personal.dailyfocus.data

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update

@Dao
interface VocabularyEntryDao {
    @Query("SELECT * FROM vocabulary_entries ORDER BY word ASC")
    suspend fun getAll(): List<VocabularyEntryEntity>

    @Query("SELECT * FROM vocabulary_entries WHERE normalizedWord = :normalizedWord LIMIT 1")
    suspend fun findByNormalizedWord(normalizedWord: String): VocabularyEntryEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entry: VocabularyEntryEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(entries: List<VocabularyEntryEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSynonyms(entries: List<VocabularySynonymEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAntonyms(entries: List<VocabularyAntonymEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertForms(entries: List<VocabularyFormEntity>)

    @Query(
        """
        UPDATE vocabulary_entries
        SET word = :word,
            meaning = :meaning,
            exampleSentence = :exampleSentence,
            partOfSpeech = COALESCE(:partOfSpeech, partOfSpeech),
            pronunciation = COALESCE(:pronunciation, pronunciation),
            source = :source,
            updatedAtEpoch = :updatedAtEpoch
        WHERE normalizedWord = :normalizedWord
        """,
    )
    suspend fun updateDefinition(
        normalizedWord: String,
        word: String,
        meaning: String,
        exampleSentence: String,
        partOfSpeech: String?,
        pronunciation: String?,
        source: String,
        updatedAtEpoch: Long,
    )

    @Query(
        """
        UPDATE vocabulary_entries
        SET meaning = :meaning,
            exampleSentence = :exampleSentence,
            partOfSpeech = :partOfSpeech,
            pronunciation = :pronunciation,
            audioUrl = :audioUrl,
            apiPayloadJson = :apiPayloadJson,
            apiLastFetchedAtEpoch = :fetchedAtEpoch,
            apiCacheStatus = 'success',
            source = 'free_dictionary_api',
            updatedAtEpoch = :fetchedAtEpoch
        WHERE id = :entryId
        """,
    )
    suspend fun updateDictionaryCache(
        entryId: Long,
        meaning: String,
        exampleSentence: String,
        partOfSpeech: String?,
        pronunciation: String?,
        audioUrl: String?,
        apiPayloadJson: String,
        fetchedAtEpoch: Long,
    )

    @Query(
        """
        UPDATE vocabulary_entries
        SET apiCacheStatus = 'not_found',
            apiLastFetchedAtEpoch = :fetchedAtEpoch
        WHERE id = :entryId AND apiCacheStatus = 'none'
        """,
    )
    suspend fun markDictionaryNotFound(entryId: Long, fetchedAtEpoch: Long)

    @Query("SELECT * FROM vocabulary_definitions WHERE entryId = :entryId ORDER BY displayOrder ASC")
    suspend fun getDefinitions(entryId: Long): List<VocabularyDefinitionEntity>

    @Query("DELETE FROM vocabulary_definitions WHERE entryId = :entryId")
    suspend fun clearDefinitions(entryId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDefinitions(entries: List<VocabularyDefinitionEntity>)

    @Query("SELECT * FROM vocabulary_entries WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<VocabularyEntryEntity>

    @Query("SELECT * FROM vocabulary_synonyms WHERE entryId = :entryId ORDER BY synonym ASC")
    suspend fun getSynonyms(entryId: Long): List<VocabularySynonymEntity>

    @Query("DELETE FROM vocabulary_synonyms WHERE entryId = :entryId")
    suspend fun clearSynonyms(entryId: Long)

    @Query("SELECT * FROM vocabulary_antonyms WHERE entryId = :entryId ORDER BY antonym ASC")
    suspend fun getAntonyms(entryId: Long): List<VocabularyAntonymEntity>

    @Query("DELETE FROM vocabulary_antonyms WHERE entryId = :entryId")
    suspend fun clearAntonyms(entryId: Long)

    @Query("SELECT * FROM vocabulary_forms WHERE entryId = :entryId ORDER BY formWord ASC")
    suspend fun getForms(entryId: Long): List<VocabularyFormEntity>
}

@Dao
interface SavedVocabularyDao {
    @Query("SELECT entryId FROM saved_vocabulary ORDER BY savedAtEpoch DESC")
    suspend fun getSavedEntryIds(): List<Long>

    @Query("SELECT * FROM saved_vocabulary ORDER BY savedAtEpoch DESC")
    suspend fun getAll(): List<SavedVocabularyEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun save(entry: SavedVocabularyEntity)

    @Query("DELETE FROM saved_vocabulary WHERE entryId = :entryId")
    suspend fun remove(entryId: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM saved_vocabulary WHERE entryId = :entryId)")
    suspend fun isSaved(entryId: Long): Boolean
}

@Dao
interface DailyVocabularySelectionDao {
    @Transaction
    @Query("SELECT * FROM daily_vocabulary_selections WHERE selectedDate = :selectedDate LIMIT 1")
    suspend fun getSelection(selectedDate: String): DailyVocabularySelectionWithWords?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSelection(selection: DailyVocabularySelectionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWords(entries: List<DailySelectionWordEntity>)

    @Query("DELETE FROM daily_selection_words WHERE selectionId = :selectionId")
    suspend fun clearWordsForSelection(selectionId: Long)

    @Query("SELECT * FROM daily_vocabulary_selections ORDER BY selectedDate DESC")
    suspend fun getAllSelections(): List<DailyVocabularySelectionEntity>

    @Transaction
    @Query("SELECT * FROM daily_vocabulary_selections ORDER BY selectedDate DESC")
    suspend fun getAllSelectionHistory(): List<DailyVocabularySelectionWithWords>

    @Query("DELETE FROM daily_vocabulary_selections WHERE selectedDate = :selectedDate")
    suspend fun deleteSelectionByDate(selectedDate: String)

    @Query("SELECT id FROM daily_vocabulary_selections WHERE selectedDate = :selectedDate LIMIT 1")
    suspend fun getSelectionId(selectedDate: String): Long?
}

data class DailyVocabularySelectionWithWords(
    @Embedded val selection: DailyVocabularySelectionEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "selectionId",
    )
    val words: List<DailySelectionWordEntity>,
)

@Dao
interface ActivityTaskDao {
    @Query("SELECT * FROM activity_tasks WHERE id = :taskId LIMIT 1")
    suspend fun getTaskById(taskId: String): ActivityTaskEntity?

    @Query("SELECT MAX(createdAtEpoch) FROM activity_tasks WHERE category = :category")
    suspend fun getLatestCreatedAtEpoch(category: String): Long?

    @Query("SELECT * FROM activity_tasks ORDER BY category ASC, createdAtEpoch ASC, displayOrder ASC")
    suspend fun getAllTasks(): List<ActivityTaskEntity>

    @Query("SELECT * FROM activity_tasks WHERE category = :category AND deleted = 0 AND completed = 0 ORDER BY createdAtEpoch ASC, displayOrder ASC")
    suspend fun getTasksForCategory(category: String): List<ActivityTaskEntity>

    @Query("SELECT * FROM activity_tasks WHERE deleted = 0 AND completed = 0 ORDER BY category ASC, createdAtEpoch ASC, displayOrder ASC")
    suspend fun getPendingTasks(): List<ActivityTaskEntity>

    @Query("SELECT * FROM activity_tasks WHERE deleted = 0 AND completed = 1 ORDER BY category ASC, completedAtEpoch DESC")
    suspend fun getCompletedTasks(): List<ActivityTaskEntity>

    @Query("SELECT * FROM activity_tasks WHERE deleted = 1 ORDER BY category ASC, deletedAtEpoch DESC")
    suspend fun getDeletedTasks(): List<ActivityTaskEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(task: ActivityTaskEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(tasks: List<ActivityTaskEntity>)

    @Update
    suspend fun update(task: ActivityTaskEntity)

    @Query("UPDATE activity_tasks SET deleted = 1, deletedAtEpoch = :deletedAtEpoch WHERE id = :taskId")
    suspend fun markDeleted(taskId: String, deletedAtEpoch: Long)

    @Query("UPDATE activity_tasks SET completed = 1, completedAtEpoch = :completedAtEpoch WHERE id = :taskId")
    suspend fun markCompleted(taskId: String, completedAtEpoch: Long)

    @Query("SELECT * FROM activity_tasks WHERE deleted = 0 AND completed = 0 AND category = :category ORDER BY createdAtEpoch ASC, displayOrder ASC LIMIT 1")
    suspend fun getNextPendingTask(category: String): ActivityTaskEntity?
}

@Dao
interface MigrationStateDao {
    @Query("SELECT EXISTS(SELECT 1 FROM migration_state WHERE migrationId = :migrationId)")
    suspend fun isComplete(migrationId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun markComplete(state: MigrationStateEntity)
}

@Dao
interface VocabularyRotationHistoryDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(entries: List<VocabularyRotationHistoryEntity>)

    @Query("SELECT entryId FROM vocabulary_rotation_history WHERE historyType = :historyType")
    suspend fun getEntryIds(historyType: String): List<Long>

    @Query("DELETE FROM vocabulary_rotation_history WHERE historyType = :historyType")
    suspend fun deleteByHistoryType(historyType: String)
}

@Dao
interface CuratedVocabularyDao {
    @Query("SELECT COUNT(*) FROM curated_vocabulary_candidates")
    suspend fun count(): Int

    @Query("SELECT curationVersion FROM curated_vocabulary_candidates LIMIT 1")
    suspend fun getCurationVersion(): String?

    @Query(
        """
        SELECT * FROM curated_vocabulary_candidates
        ORDER BY practicalityScore DESC, frequencyRank ASC, normalizedWord ASC
        """,
    )
    suspend fun getRankedCandidates(): List<CuratedVocabularyCandidateEntity>

    @Query(
        """
        SELECT * FROM curated_vocabulary_candidates
        ORDER BY practicalityScore DESC, frequencyRank ASC, normalizedWord ASC
        LIMIT :limit
        """,
    )
    suspend fun getRankedCandidates(limit: Int): List<CuratedVocabularyCandidateEntity>

    @Query("DELETE FROM curated_vocabulary_candidates")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(entries: List<CuratedVocabularyCandidateEntity>)
}

@Dao
interface VocabularyTestResultDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(result: VocabularyTestResultEntity): Long

    @Query("SELECT * FROM vocabulary_test_results ORDER BY createdAtEpoch DESC")
    suspend fun getAll(): List<VocabularyTestResultEntity>
}

@Dao
interface NotificationRecordDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(record: NotificationRecordEntity): Long

    @Query("SELECT * FROM notification_records ORDER BY createdAtEpoch DESC")
    suspend fun getAll(): List<NotificationRecordEntity>

    @Query("SELECT COUNT(*) FROM notification_records WHERE isRead = 0")
    suspend fun getUnreadCount(): Int

    @Query("SELECT * FROM notification_records WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): NotificationRecordEntity?

    @Query("SELECT * FROM notification_records WHERE dedupeKey = :dedupeKey LIMIT 1")
    suspend fun getByDedupeKey(dedupeKey: String): NotificationRecordEntity?

    @Query("UPDATE notification_records SET status = :status, sentAtEpoch = :sentAtEpoch WHERE id = :id")
    suspend fun updateDeliveryStatus(id: Long, status: String, sentAtEpoch: Long?)

    @Query("UPDATE notification_records SET isRead = 1, readAtEpoch = :readAtEpoch WHERE id = :id")
    suspend fun markRead(id: Long, readAtEpoch: Long)
}

@Dao
interface ReportRecordDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: ReportRecordEntity): Long

    @androidx.room.Update
    suspend fun update(record: ReportRecordEntity)

    @Query("SELECT * FROM report_records ORDER BY generatedAtEpoch DESC")
    suspend fun getAll(): List<ReportRecordEntity>

    @Query(
        """
        SELECT * FROM report_records
        WHERE reportType = :reportType AND rangeStart = :date AND rangeEnd = :date
        ORDER BY generatedAtEpoch DESC LIMIT 1
        """,
    )
    suspend fun getDailyReport(reportType: String, date: String): ReportRecordEntity?

    @Query(
        """
        DELETE FROM report_records
        WHERE reportType != :dailyReportType
            OR rangeStart IS NULL
            OR rangeStart != :currentDate
            OR rangeEnd IS NULL
            OR rangeEnd != :currentDate
        """,
    )
    suspend fun clearHistoryExceptCurrent(dailyReportType: String, currentDate: String)
}

@Dao
interface VocabularyVisitDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(visit: VocabularyVisitDayEntity): Long

    @Query("SELECT visitDate FROM vocabulary_visit_days WHERE visitDate >= :startDate AND visitDate <= :endDate")
    suspend fun getVisitDates(startDate: String, endDate: String): List<String>
}
