package com.personal.dailyfocus.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.ColumnInfo
import java.time.LocalDate

@Entity(
    tableName = "vocabulary_entries",
    indices = [Index(value = ["normalizedWord"], unique = true)],
)
data class VocabularyEntryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val word: String,
    val normalizedWord: String,
    val meaning: String,
    val exampleSentence: String = "",
    val partOfSpeech: String? = null,
    val pronunciation: String? = null,
    @ColumnInfo(defaultValue = "NULL")
    val audioUrl: String? = null,
    val source: String = "local",
    val apiPayloadJson: String? = null,
    val apiLastFetchedAtEpoch: Long? = null,
    @ColumnInfo(defaultValue = "'none'")
    val apiCacheStatus: String = "none",
    val createdAtEpoch: Long = System.currentTimeMillis(),
    val updatedAtEpoch: Long = createdAtEpoch,
)

@Entity(
    tableName = "vocabulary_definitions",
    foreignKeys = [
        ForeignKey(
            entity = VocabularyEntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entryId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["entryId", "displayOrder"], unique = true)],
)
data class VocabularyDefinitionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val entryId: Long,
    val displayOrder: Int,
    val partOfSpeech: String?,
    val definition: String,
    val exampleSentence: String?,
)

@Entity(
    tableName = "vocabulary_synonyms",
    foreignKeys = [
        ForeignKey(
            entity = VocabularyEntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entryId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["entryId", "synonym"], unique = true)],
)
data class VocabularySynonymEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val entryId: Long,
    val synonym: String,
    val explanation: String = "",
)

@Entity(
    tableName = "vocabulary_antonyms",
    foreignKeys = [
        ForeignKey(
            entity = VocabularyEntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entryId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["entryId", "antonym"], unique = true)],
)
data class VocabularyAntonymEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val entryId: Long,
    val antonym: String,
    val explanation: String = "",
)

@Entity(
    tableName = "vocabulary_forms",
    foreignKeys = [
        ForeignKey(
            entity = VocabularyEntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entryId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["entryId", "formWord"], unique = true)],
)
data class VocabularyFormEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val entryId: Long,
    val formWord: String,
    val partOfSpeech: String,
    val meaning: String,
    val exampleSentence: String = "",
)

@Entity(
    tableName = "saved_vocabulary",
    foreignKeys = [
        ForeignKey(
            entity = VocabularyEntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entryId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["entryId"], unique = true)],
)
data class SavedVocabularyEntity(
    @PrimaryKey
    val entryId: Long,
    val savedAtEpoch: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "daily_vocabulary_selections",
    indices = [Index(value = ["selectedDate"], unique = true)],
)
data class DailyVocabularySelectionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val selectedDate: String,
    val selectedAtEpoch: Long = System.currentTimeMillis(),
    val createdAtEpoch: Long = selectedAtEpoch,
)

@Entity(
    tableName = "daily_selection_words",
    foreignKeys = [
        ForeignKey(
            entity = DailyVocabularySelectionEntity::class,
            parentColumns = ["id"],
            childColumns = ["selectionId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = VocabularyEntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["wordId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["selectionId", "wordId"], unique = true),
        Index(value = ["wordId"]),
    ],
)
data class DailySelectionWordEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val selectionId: Long,
    val wordId: Long,
    val displayOrder: Int,
)

@Entity(
    tableName = "activity_tasks",
    indices = [Index(value = ["category", "displayOrder"])],
)
data class ActivityTaskEntity(
    @PrimaryKey
    val id: String,
    val title: String,
    val description: String = "",
    val category: String,
    val createdAtEpoch: Long = System.currentTimeMillis(),
    val dueDate: LocalDate? = null,
    val completed: Boolean = false,
    val completedAtEpoch: Long? = null,
    val deleted: Boolean = false,
    val deletedAtEpoch: Long? = null,
    val displayOrder: Int = 0,
)

@Entity(
    tableName = "vocabulary_test_results",
)
data class VocabularyTestResultEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val testDate: String,
    val questionCount: Int,
    val correctAnswers: Int,
    val incorrectAnswers: Int,
    val score: Int,
    val createdAtEpoch: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "notification_records",
    indices = [Index(value = ["dedupeKey"], unique = true)],
)
data class NotificationRecordEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val type: String,
    val title: String,
    val message: String,
    val scheduledAtEpoch: Long? = null,
    val sentAtEpoch: Long? = null,
    val status: String = "created",
    val createdAtEpoch: Long = System.currentTimeMillis(),
    val dedupeKey: String? = null,
    val taskId: String? = null,
    val category: String? = null,
    @ColumnInfo(defaultValue = "0")
    val isRead: Boolean = false,
    val readAtEpoch: Long? = null,
)

@Entity(
    tableName = "report_records",
)
data class ReportRecordEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val reportType: String,
    val generatedAtEpoch: Long = System.currentTimeMillis(),
    val payloadJson: String = "{}",
    val rangeStart: String? = null,
    val rangeEnd: String? = null,
)

@Entity(tableName = "migration_state")
data class MigrationStateEntity(
    @PrimaryKey
    val migrationId: String,
    val completedAtEpoch: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "vocabulary_rotation_history",
    foreignKeys = [
        ForeignKey(
            entity = VocabularyEntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entryId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["entryId", "historyType"], unique = true)],
)
data class VocabularyRotationHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val entryId: Long,
    val historyType: String,
)

@Entity(
    tableName = "curated_vocabulary_candidates",
    indices = [
        Index(value = ["frequencyRank"]),
        Index(value = ["practicalityScore"]),
    ],
)
data class CuratedVocabularyCandidateEntity(
    @PrimaryKey
    val normalizedWord: String,
    val word: String,
    val frequencyRank: Int,
    val practicalityScore: Double,
    val curationVersion: String,
    val curatedAtEpoch: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "vocabulary_visit_days",
    indices = [Index(value = ["visitDate"], unique = true)],
)
data class VocabularyVisitDayEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val visitDate: String,
    val visitedAtEpoch: Long = System.currentTimeMillis(),
)
