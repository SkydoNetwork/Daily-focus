package com.personal.dailyfocus.repository

import com.personal.dailyfocus.data.ActivityTaskEntity
import com.personal.dailyfocus.data.DailyFocusDatabase
import com.personal.dailyfocus.data.DailySelectionWordEntity
import com.personal.dailyfocus.data.DailyVocabularySelectionEntity
import com.personal.dailyfocus.data.CuratedVocabularyCandidateEntity
import com.personal.dailyfocus.data.SavedVocabularyEntity
import com.personal.dailyfocus.data.VocabularyEntryEntity
import com.personal.dailyfocus.data.VocabularyFormEntity
import com.personal.dailyfocus.data.VocabularySynonymEntity
import com.personal.dailyfocus.data.VocabularyAntonymEntity
import com.personal.dailyfocus.data.VocabularyRotationHistoryEntity
import com.personal.dailyfocus.data.VocabularyTestResultEntity
import com.personal.dailyfocus.data.NotificationRecordEntity
import com.personal.dailyfocus.data.ReportRecordEntity
import androidx.room.withTransaction
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class VocabularyWordModel(
    val id: Long = 0,
    val word: String,
    val meaning: String,
    val example: String = "",
    val partOfSpeech: String? = null,
    val pronunciation: String? = null,
    val synonyms: List<String> = emptyList(),
    val antonyms: List<String> = emptyList(),
    val forms: List<VocabularyFormModel> = emptyList(),
    val definitions: List<VocabularyDefinitionModel> = emptyList(),
    val audioUrl: String? = null,
    val dictionaryCacheStatus: String = "none",
    val dictionaryCachedAtEpoch: Long? = null,
) {
    val primaryDefinition: VocabularyDefinitionModel?
        get() = VocabularyDefinitionSelector.select(word, definitions)
}

data class VocabularyDefinitionModel(
    val partOfSpeech: String?,
    val definition: String,
    val example: String?,
)

data class VocabularyFormModel(
    val formWord: String,
    val partOfSpeech: String,
    val meaning: String,
    val exampleSentence: String = "",
)

data class CuratedVocabularyCandidateModel(
    val word: String,
    val frequencyRank: Int,
    val practicalityScore: Double,
)

data class DailyVocabularySelectionResult(
    val words: List<VocabularyWordModel>,
    val created: Boolean,
)

data class VocabularyHistoryDayModel(
    val date: LocalDate,
    val words: List<VocabularyWordModel>,
)

data class SavedVocabularyWordModel(
    val word: VocabularyWordModel,
    val savedAtEpoch: Long,
)

data class VocabularyTestResultModel(
    val id: Long,
    val testDate: LocalDate,
    val questionCount: Int,
    val correctAnswers: Int,
    val incorrectAnswers: Int,
    val score: Int,
    val createdAtEpoch: Long,
)

data class ActivityTaskModel(
    val id: String,
    val title: String,
    val description: String = "",
    val category: String,
    val createdAtEpoch: Long,
    val dueDate: LocalDate? = null,
    val completed: Boolean = false,
    val completedAtEpoch: Long? = null,
    val deleted: Boolean = false,
    val deletedAtEpoch: Long? = null,
    val displayOrder: Int = 0,
)

data class ActivityPerformanceModel(
    val completedTasks: Int,
    val incompleteTasks: Int,
    val eligibleTasks: Int,
    val percentage: Int?,
)

data class VocabularyConsistencyModel(
    val visitedDays: Int,
    val totalDays: Int,
    val percentage: Int,
)

enum class ActivityCategory(val databaseValue: String) {
    READING("reading"),
    TRADING("trading"),
    CODING("coding"),
    DESIGNING("designing");

    companion object {
        fun fromDatabaseValue(value: String): ActivityCategory =
            entries.firstOrNull { it.databaseValue == value }
                ?: error("Unknown activity category stored in database: $value")
    }
}

class VocabularyRepository(
    private val database: DailyFocusDatabase,
) {
    private val vocabularyDao = database.vocabularyEntryDao()
    private val savedVocabularyDao = database.savedVocabularyDao()
    private val selectionDao = database.dailyVocabularySelectionDao()

    suspend fun getAllWords(): List<VocabularyWordModel> =
        vocabularyDao.getAll().map { toUiModel(it) }

    suspend fun findByWord(word: String): VocabularyWordModel? =
        vocabularyDao.findByNormalizedWord(word.trim().uppercase())?.let { toUiModel(it) }

    suspend fun upsertEntry(
        word: String,
        meaning: String,
        example: String,
        partOfSpeech: String? = null,
        pronunciation: String? = null,
        source: String = "local",
    ): Long {
        val normalized = word.trim()
        require(normalized.isNotEmpty()) { "A vocabulary word cannot be blank." }
        val normalizedWord = normalized.uppercase()
        val existing = vocabularyDao.findByNormalizedWord(normalizedWord)
        if (existing != null) {
            vocabularyDao.updateDefinition(
                normalizedWord = normalizedWord,
                word = normalized,
                meaning = meaning,
                exampleSentence = example,
                partOfSpeech = partOfSpeech,
                pronunciation = pronunciation,
                source = source,
                updatedAtEpoch = System.currentTimeMillis(),
            )
            return existing.id
        }

        val insertedId = vocabularyDao.insert(
            VocabularyEntryEntity(
                word = normalized,
                normalizedWord = normalizedWord,
                meaning = meaning,
                exampleSentence = example,
                partOfSpeech = partOfSpeech,
                pronunciation = pronunciation,
                source = source,
            ),
        )
        return if (insertedId != -1L) {
            insertedId
        } else {
            vocabularyDao.findByNormalizedWord(normalizedWord)?.id
                ?: error("Could not retrieve vocabulary entry after insert.")
        }
    }

    internal suspend fun importEntryIfAbsent(
        word: String,
        meaning: String,
        example: String,
        source: String,
    ): Long {
        val normalized = word.trim()
        require(normalized.isNotEmpty()) { "A vocabulary word cannot be blank." }
        val normalizedWord = normalized.uppercase()
        vocabularyDao.insert(
            VocabularyEntryEntity(
                word = normalized,
                normalizedWord = normalizedWord,
                meaning = meaning,
                exampleSentence = example,
                source = source,
            ),
        )
        return vocabularyDao.findByNormalizedWord(normalizedWord)?.id
            ?: error("Could not retrieve imported vocabulary entry '$normalized'.")
    }

    suspend fun addSynonyms(entryId: Long, synonyms: List<String>) {
        if (synonyms.isEmpty()) return
        vocabularyDao.insertSynonyms(
            synonyms.map { synonym ->
                VocabularySynonymEntity(entryId = entryId, synonym = synonym)
            },
        )
    }

    suspend fun addAntonyms(entryId: Long, antonyms: List<String>) {
        if (antonyms.isEmpty()) return
        vocabularyDao.insertAntonyms(
            antonyms.map { antonym ->
                VocabularyAntonymEntity(entryId = entryId, antonym = antonym)
            },
        )
    }

    suspend fun addForms(entryId: Long, forms: List<VocabularyFormModel>) {
        if (forms.isEmpty()) return
        vocabularyDao.insertForms(
            forms.map { form ->
                VocabularyFormEntity(
                    entryId = entryId,
                    formWord = form.formWord,
                    partOfSpeech = form.partOfSpeech,
                    meaning = form.meaning,
                    exampleSentence = form.exampleSentence,
                )
            },
        )
    }

    suspend fun getSavedWords(): List<VocabularyWordModel> {
        val savedEntryIds = savedVocabularyDao.getSavedEntryIds()
        if (savedEntryIds.isEmpty()) return emptyList()
        return vocabularyDao.getByIds(savedEntryIds).map { toUiModel(it) }
    }

    suspend fun getSavedWordsWithDates(): List<SavedVocabularyWordModel> {
        val savedEntries = savedVocabularyDao.getAll()
        if (savedEntries.isEmpty()) return emptyList()
        val wordsById = vocabularyDao.getByIds(savedEntries.map { it.entryId })
            .associateBy { it.id }
        check(wordsById.size == savedEntries.size) {
            "Saved vocabulary contains an entry that no longer exists."
        }
        return savedEntries.map { saved ->
            SavedVocabularyWordModel(
                word = toUiModel(wordsById.getValue(saved.entryId)),
                savedAtEpoch = saved.savedAtEpoch,
            )
        }
    }

    suspend fun isWordSaved(wordId: Long): Boolean = savedVocabularyDao.isSaved(wordId)

    suspend fun saveWord(entryId: Long) {
        savedVocabularyDao.save(SavedVocabularyEntity(entryId = entryId))
    }

    suspend fun removeSavedWord(entryId: Long) {
        savedVocabularyDao.remove(entryId)
    }

    suspend fun saveDailySelection(date: LocalDate, words: List<VocabularyWordModel>) {
        require(words.size == WORDS_PER_DAY) {
            "A daily vocabulary selection must contain exactly $WORDS_PER_DAY words."
        }
        require(words.all { it.id > 0 } && words.map { it.id }.distinct().size == WORDS_PER_DAY) {
            "A daily vocabulary selection must contain three distinct persisted words."
        }
        database.withTransaction {
            selectionDao.insertSelection(DailyVocabularySelectionEntity(selectedDate = date.toString()))
            val selectionId = selectionDao.getSelectionId(date.toString())
                ?: error("Could not create the daily selection for $date.")
            selectionDao.clearWordsForSelection(selectionId)
            selectionDao.insertWords(
                words.mapIndexed { index, word ->
                    DailySelectionWordEntity(
                        selectionId = selectionId,
                        wordId = word.id,
                        displayOrder = index,
                    )
                },
            )
        }
    }

    suspend fun getDailySelection(date: LocalDate): List<VocabularyWordModel>? =
        database.withTransaction {
            val selection = selectionDao.getSelection(date.toString()) ?: return@withTransaction null
            val orderedIds = selection.words.sortedBy { it.displayOrder }.map { it.wordId }
            check(
                orderedIds.size == WORDS_PER_DAY &&
                    orderedIds.distinct().size == WORDS_PER_DAY &&
                    selection.words.map { it.displayOrder }.distinct().size == WORDS_PER_DAY,
            ) {
                "The daily vocabulary selection for $date is incomplete or invalid."
            }
            val entriesById = vocabularyDao.getByIds(orderedIds).associateBy { it.id }
            check(entriesById.size == WORDS_PER_DAY) {
                "The daily vocabulary selection for $date references missing words."
            }
            orderedIds.map { id -> toUiModel(entriesById.getValue(id)) }
        }

    suspend fun getVocabularyHistory(): List<VocabularyHistoryDayModel> =
        database.withTransaction {
            selectionDao.getAllSelectionHistory().map { selection ->
                val orderedWords = selection.words.sortedBy { it.displayOrder }
                check(
                    orderedWords.size == WORDS_PER_DAY &&
                        orderedWords.map { it.wordId }.distinct().size == WORDS_PER_DAY &&
                        orderedWords.map { it.displayOrder } == (0 until WORDS_PER_DAY).toList(),
                ) {
                    "The vocabulary history selection for ${selection.selection.selectedDate} is incomplete or invalid."
                }
                val entriesById = vocabularyDao.getByIds(orderedWords.map { it.wordId }).associateBy { it.id }
                check(entriesById.size == WORDS_PER_DAY) {
                    "The vocabulary history selection for ${selection.selection.selectedDate} references missing words."
                }
                VocabularyHistoryDayModel(
                    date = LocalDate.parse(selection.selection.selectedDate),
                    words = orderedWords.map { word -> toUiModel(entriesById.getValue(word.wordId)) },
                )
            }
        }

    suspend fun getOrCreateDailySelection(date: LocalDate): DailyVocabularySelectionResult =
        database.withTransaction {
            val dateKey = date.toString()
            val existing = selectionDao.getSelection(dateKey)
            if (existing != null) {
                val orderedWords = existing.words.sortedBy { it.displayOrder }
                val orderedIds = orderedWords.map { it.wordId }
                val entriesById = if (
                    orderedIds.size == WORDS_PER_DAY &&
                    orderedIds.distinct().size == WORDS_PER_DAY &&
                    orderedWords.map { it.displayOrder } == (0 until WORDS_PER_DAY).toList()
                ) {
                    vocabularyDao.getByIds(orderedIds).associateBy { it.id }
                } else {
                    emptyMap()
                }
                if (entriesById.size == WORDS_PER_DAY) {
                    return@withTransaction DailyVocabularySelectionResult(
                        words = orderedIds.map { id -> toUiModel(entriesById.getValue(id)) },
                        created = false,
                    )
                }
                selectionDao.deleteSelectionByDate(dateKey)
            }

            val allEntries = vocabularyDao.getAll()
            val historyDao = database.vocabularyRotationHistoryDao()
            val previousHistory = historyDao.getEntryIds(RECENT_HISTORY_TYPE).toSet()
            val curatedCandidates = database.curatedVocabularyDao().getRankedCandidates()
            val selected: List<VocabularyEntryEntity>
            val unusedCount: Int
            if (curatedCandidates.size >= WORDS_PER_DAY) {
                val entriesByWord = allEntries.associateBy { it.normalizedWord }.toMutableMap()
                val unusedCandidates = curatedCandidates.filter { candidate ->
                    entriesByWord[candidate.normalizedWord]?.id?.let { it !in previousHistory } ?: true
                }
                val selectedCandidates = unusedCandidates.take(WORDS_PER_DAY).toMutableList()
                val selectedWords = selectedCandidates.mapTo(HashSet()) { it.normalizedWord }
                if (selectedCandidates.size < WORDS_PER_DAY) {
                    selectedCandidates += curatedCandidates.asSequence()
                        .filterNot { it.normalizedWord in selectedWords }
                        .take(WORDS_PER_DAY - selectedCandidates.size)
                        .toList()
                }
                check(selectedCandidates.size == WORDS_PER_DAY) {
                    "The curated vocabulary pool cannot provide three distinct daily words."
                }
                selected = selectedCandidates.map { candidate ->
                    entriesByWord[candidate.normalizedWord] ?: run {
                        vocabularyDao.insert(
                            VocabularyEntryEntity(
                                word = candidate.word,
                                normalizedWord = candidate.normalizedWord,
                                meaning = "",
                                source = SOURCE_CURATED_VOCABULARY,
                            ),
                        )
                        vocabularyDao.findByNormalizedWord(candidate.normalizedWord)
                            ?.also { entriesByWord[candidate.normalizedWord] = it }
                            ?: error("Could not create curated vocabulary entry '${candidate.word}'.")
                    }
                }
                unusedCount = unusedCandidates.size
            } else {
                check(allEntries.size >= WORDS_PER_DAY) {
                    "At least $WORDS_PER_DAY vocabulary entries or curated candidates are required."
                }
                val unused = allEntries.filterNot { it.id in previousHistory }
                val selectedEntries = unused.shuffled().take(WORDS_PER_DAY).toMutableList()
                if (selectedEntries.size < WORDS_PER_DAY) {
                    val selectedIds = selectedEntries.mapTo(HashSet()) { it.id }
                    selectedEntries += allEntries.asSequence()
                        .filterNot { it.id in selectedIds }
                        .shuffled()
                        .take(WORDS_PER_DAY - selectedEntries.size)
                        .toList()
                }
                selected = selectedEntries
                unusedCount = unused.size
            }
            check(selected.size == WORDS_PER_DAY && selected.map { it.id }.distinct().size == WORDS_PER_DAY) {
                "Could not create three distinct vocabulary words for $date."
            }

            val selectionId = selectionDao.insertSelection(
                DailyVocabularySelectionEntity(selectedDate = dateKey),
            )
            val actualSelectionId = if (selectionId > 0) {
                selectionId
            } else {
                selectionDao.getSelectionId(dateKey)
                    ?: error("Could not create the daily selection for $date.")
            }
            selectionDao.insertWords(
                selected.mapIndexed { index, entry ->
                    DailySelectionWordEntity(
                        selectionId = actualSelectionId,
                        wordId = entry.id,
                        displayOrder = index,
                    )
                },
            )

            val nextHistory = if (unusedCount >= WORDS_PER_DAY) {
                previousHistory + selected.map { it.id }
            } else {
                selected.mapTo(HashSet()) { it.id }
            }
            listOf(GENERAL_HISTORY_TYPE, RECENT_HISTORY_TYPE).forEach { historyType ->
                historyDao.deleteByHistoryType(historyType)
                historyDao.insertAll(
                    nextHistory.map { entryId ->
                        VocabularyRotationHistoryEntity(
                            entryId = entryId,
                            historyType = historyType,
                        )
                    },
                )
            }

            DailyVocabularySelectionResult(
                words = selected.map { entry ->
                    toUiModel(entry)
                },
                created = true,
            )
        }

    suspend fun addRotationHistory(words: List<VocabularyWordModel>, historyType: String) {
        require(historyType in ROTATION_HISTORY_TYPES)
        database.vocabularyRotationHistoryDao().insertAll(
            words.map { word ->
                VocabularyRotationHistoryEntity(entryId = word.id, historyType = historyType)
            },
        )
    }

    suspend fun getRotationHistory(historyType: String): List<VocabularyWordModel> {
        require(historyType in ROTATION_HISTORY_TYPES)
        val ids = database.vocabularyRotationHistoryDao().getEntryIds(historyType)
        if (ids.isEmpty()) return emptyList()
        val byId = vocabularyDao.getByIds(ids).associateBy { it.id }
        return ids.mapNotNull { byId[it] }.map { toUiModel(it) }
    }

    suspend fun isCuratedPoolInitialized(curationVersion: String): Boolean =
        database.migrationStateDao().isComplete(curationVersion)

    suspend fun storeCuratedPool(
        curationVersion: String,
        candidates: List<CuratedVocabularyCandidateModel>,
    ): Int {
        require(curationVersion.isNotBlank())
        require(candidates.isNotEmpty()) { "A curated vocabulary pool cannot be empty." }
        require(candidates.map { it.word.uppercase() }.distinct().size == candidates.size) {
            "A curated vocabulary pool cannot contain duplicate words."
        }

        return database.withTransaction {
            val stateDao = database.migrationStateDao()
            val curationDao = database.curatedVocabularyDao()
            if (stateDao.isComplete(curationVersion)) return@withTransaction 0
            if (curationDao.count() > 0 && curationDao.getCurationVersion() == curationVersion) {
                stateDao.markComplete(com.personal.dailyfocus.data.MigrationStateEntity(curationVersion))
                return@withTransaction 0
            }

            curationDao.deleteAll()
            curationDao.insertAll(
                candidates.map { candidate ->
                    CuratedVocabularyCandidateEntity(
                        normalizedWord = candidate.word.uppercase(),
                        word = candidate.word,
                        frequencyRank = candidate.frequencyRank,
                        practicalityScore = candidate.practicalityScore,
                        curationVersion = curationVersion,
                    )
                },
            )
            check(curationDao.count() == candidates.size) {
                "The complete curated vocabulary pool was not stored."
            }
            stateDao.markComplete(com.personal.dailyfocus.data.MigrationStateEntity(curationVersion))
            candidates.size
        }
    }

    suspend fun getCuratedPool(limit: Int? = null): List<CuratedVocabularyCandidateModel> {
        val dao = database.curatedVocabularyDao()
        val entities = if (limit == null) dao.getRankedCandidates() else {
            require(limit > 0)
            dao.getRankedCandidates(limit)
        }
        return entities.map {
            CuratedVocabularyCandidateModel(it.word, it.frequencyRank, it.practicalityScore)
        }
    }

    private suspend fun toUiModel(entity: VocabularyEntryEntity): VocabularyWordModel {
        val synonyms = vocabularyDao.getSynonyms(entity.id).map { it.synonym }
        val antonyms = vocabularyDao.getAntonyms(entity.id).map { it.antonym }
        val definitions = vocabularyDao.getDefinitions(entity.id).map { definition ->
            VocabularyDefinitionModel(
                partOfSpeech = definition.partOfSpeech,
                definition = definition.definition,
                example = definition.exampleSentence,
            )
        }
        val forms = vocabularyDao.getForms(entity.id).map { form ->
            VocabularyFormModel(
                formWord = form.formWord,
                partOfSpeech = form.partOfSpeech,
                meaning = form.meaning,
                exampleSentence = form.exampleSentence,
            )
        }
        return VocabularyWordModel(
            id = entity.id,
            word = entity.word,
            meaning = entity.meaning,
            example = entity.exampleSentence,
            partOfSpeech = entity.partOfSpeech,
            pronunciation = entity.pronunciation,
            synonyms = synonyms,
            antonyms = antonyms,
            forms = forms,
            definitions = definitions,
            audioUrl = entity.audioUrl,
            dictionaryCacheStatus = entity.apiCacheStatus,
            dictionaryCachedAtEpoch = entity.apiLastFetchedAtEpoch,
        )
    }

    private companion object {
        const val WORDS_PER_DAY = 3
        const val SOURCE_CURATED_VOCABULARY = "curated_vocabulary"
        const val GENERAL_HISTORY_TYPE = "general"
        const val RECENT_HISTORY_TYPE = "recent"
        val ROTATION_HISTORY_TYPES = setOf(GENERAL_HISTORY_TYPE, RECENT_HISTORY_TYPE)
    }
}

class ActivitiesRepository(
    private val database: DailyFocusDatabase,
) {
    private val dao = database.activityTaskDao()

    suspend fun getAllTasks(): List<ActivityTaskModel> = dao.getAllTasks().map { it.toModel() }

    suspend fun getPendingTasks(): List<ActivityTaskModel> = dao.getPendingTasks().map { it.toModel() }

    suspend fun getCompletedTasks(): List<ActivityTaskModel> = dao.getCompletedTasks().map { it.toModel() }

    suspend fun getDeletedTasks(): List<ActivityTaskModel> = dao.getDeletedTasks().map { it.toModel() }

    suspend fun getTasksForCategory(category: ActivityCategory): List<ActivityTaskModel> =
        dao.getTasksForCategory(category.databaseValue).map { it.toModel() }

    suspend fun getNextPendingTask(category: ActivityCategory): ActivityTaskModel? =
        dao.getNextPendingTask(category.databaseValue)?.toModel()

    suspend fun getTasksGroupedByCategory(): Map<ActivityCategory, List<ActivityTaskModel>> =
        getAllTasks().groupBy { ActivityCategory.fromDatabaseValue(it.category) }

    suspend fun createTask(
        title: String,
        description: String,
        category: ActivityCategory,
        dueDate: LocalDate? = null,
        displayOrder: Int = 0,
    ): String {
        val trimmedTitle = title.trim()
        require(trimmedTitle.isNotEmpty()) { "An activity task title cannot be blank." }
        return database.withTransaction {
            val id = UUID.randomUUID().toString()
            val latestCreatedAt = dao.getLatestCreatedAtEpoch(category.databaseValue) ?: 0L
            val createdAtEpoch = maxOf(System.currentTimeMillis(), latestCreatedAt + 1)
            check(
                dao.insert(
                    ActivityTaskEntity(
                        id = id,
                        title = trimmedTitle,
                        description = description.trim(),
                        category = category.databaseValue,
                        createdAtEpoch = createdAtEpoch,
                        dueDate = dueDate,
                        displayOrder = displayOrder,
                    ),
                ) != -1L,
            ) {
                "Could not create an activity task."
            }
            id
        }
    }

    suspend fun updateTask(
        taskId: String,
        title: String,
        description: String,
        dueDate: LocalDate?,
    ) {
        val trimmedTitle = title.trim()
        require(trimmedTitle.isNotEmpty()) { "An activity task title cannot be blank." }
        database.withTransaction {
            val existing = dao.getTaskById(taskId)
                ?: error("Activity task '$taskId' does not exist.")
            check(!existing.deleted) { "A deleted activity task cannot be edited." }
            dao.update(
                existing.copy(
                    title = trimmedTitle,
                    description = description.trim(),
                    dueDate = dueDate,
                ),
            )
        }
    }

    internal suspend fun importLegacyTask(
        taskId: String,
        title: String,
        description: String,
        category: ActivityCategory,
        displayOrder: Int,
    ): Boolean {
        return dao.insert(
            ActivityTaskEntity(
                id = taskId,
                title = title,
                description = description,
                category = category.databaseValue,
                displayOrder = displayOrder,
            ),
        ) != -1L
    }

    suspend fun completeTask(taskId: String) = database.withTransaction {
        val task = dao.getTaskById(taskId)
            ?: error("Activity task '$taskId' does not exist.")
        check(!task.deleted) { "A deleted activity task cannot be completed." }
        if (!task.completed) dao.markCompleted(taskId, System.currentTimeMillis())
    }

    suspend fun deleteTask(taskId: String) = database.withTransaction {
        val task = dao.getTaskById(taskId)
            ?: error("Activity task '$taskId' does not exist.")
        if (!task.deleted) dao.markDeleted(taskId, System.currentTimeMillis())
    }

    private fun ActivityTaskEntity.toModel(): ActivityTaskModel =
        ActivityTaskModel(
            id = id,
            title = title,
            description = description,
            category = category,
            createdAtEpoch = createdAtEpoch,
            dueDate = dueDate,
            completed = completed,
            completedAtEpoch = completedAtEpoch,
            deleted = deleted,
            deletedAtEpoch = deletedAtEpoch,
            displayOrder = displayOrder,
        )
}

class AnalyticsRepository(
    private val database: DailyFocusDatabase,
) {
    private val testDao = database.vocabularyTestResultDao()
    private val taskDao = database.activityTaskDao()
    private val visitDao = database.vocabularyVisitDao()

    suspend fun recordVocabularyVisit(date: LocalDate) {
        visitDao.insertIfAbsent(
            com.personal.dailyfocus.data.VocabularyVisitDayEntity(
                visitDate = date.toString(),
                visitedAtEpoch = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun getVocabularyConsistency(start: LocalDate, end: LocalDate): VocabularyConsistencyModel {
        val visited = visitDao.getVisitDates(start.toString(), end.toString()).distinct().size
        val totalDays = java.time.temporal.ChronoUnit.DAYS.between(start, end).toInt() + 1
        return VocabularyConsistencyModel(
            visitedDays = visited,
            totalDays = totalDays,
            percentage = if (totalDays <= 0) 0 else ((visited * 100) / totalDays),
        )
    }

    suspend fun getActivityPerformance(start: LocalDate, end: LocalDate): ActivityPerformanceModel {
        val today = LocalDate.now()
        val effectiveEnd = if (end.isAfter(today)) today else end
        val zone = ZoneId.systemDefault()
        val periodEndEpoch = effectiveEnd.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val eligible = taskDao.getAllTasks().filter { task ->
            !task.deleted &&
                task.dueDate != null &&
                !task.dueDate.isBefore(start) &&
                !task.dueDate.isAfter(effectiveEnd)
        }
        val completed = eligible.count { task ->
            task.completed &&
                task.completedAtEpoch != null &&
                task.completedAtEpoch < periodEndEpoch
        }
        val incomplete = eligible.size - completed
        val percentage = if (eligible.isEmpty()) null else ((completed * 100) / eligible.size)
        return ActivityPerformanceModel(completed, incomplete, eligible.size, percentage)
    }

    suspend fun recordVocabularyTest(
        testDate: LocalDate,
        questionCount: Int,
        correctAnswers: Int,
        incorrectAnswers: Int,
    ) {
        val score = if (questionCount <= 0) 0 else ((correctAnswers.toDouble() / questionCount.toDouble()) * 100).toInt()
        testDao.insert(
            VocabularyTestResultEntity(
                testDate = testDate.toString(),
                questionCount = questionCount,
                correctAnswers = correctAnswers,
                incorrectAnswers = incorrectAnswers,
                score = score,
            ),
        )
    }

    suspend fun getAllResults(): List<VocabularyTestResultEntity> = testDao.getAll()

    suspend fun getVocabularyTestResults(): List<VocabularyTestResultModel> =
        testDao.getAll().map { result ->
            VocabularyTestResultModel(
                id = result.id,
                testDate = LocalDate.parse(result.testDate),
                questionCount = result.questionCount,
                correctAnswers = result.correctAnswers,
                incorrectAnswers = result.incorrectAnswers,
                score = result.score,
                createdAtEpoch = result.createdAtEpoch,
            )
        }

    suspend fun getAllActivityTaskRecords(): List<ActivityTaskModel> =
        taskDao.getAllTasks().map { task ->
            ActivityTaskModel(
                id = task.id,
                title = task.title,
                description = task.description,
                category = task.category,
                createdAtEpoch = task.createdAtEpoch,
                dueDate = task.dueDate,
                completed = task.completed,
                completedAtEpoch = task.completedAtEpoch,
                deleted = task.deleted,
                deletedAtEpoch = task.deletedAtEpoch,
                displayOrder = task.displayOrder,
            )
        }

    suspend fun getCompletedActivityTaskRecords(): List<ActivityTaskModel> =
        taskDao.getCompletedTasks().map { it.toAnalyticsModel() }

    suspend fun getPendingActivityTaskRecords(): List<ActivityTaskModel> =
        taskDao.getPendingTasks().map { it.toAnalyticsModel() }

    suspend fun getActivityTaskRecordsByCategory(): Map<ActivityCategory, List<ActivityTaskModel>> =
        getAllActivityTaskRecords().groupBy { ActivityCategory.fromDatabaseValue(it.category) }

    private fun ActivityTaskEntity.toAnalyticsModel() = ActivityTaskModel(
        id = id,
        title = title,
        description = description,
        category = category,
        createdAtEpoch = createdAtEpoch,
        dueDate = dueDate,
        completed = completed,
        completedAtEpoch = completedAtEpoch,
        deleted = deleted,
        deletedAtEpoch = deletedAtEpoch,
        displayOrder = displayOrder,
    )
}

class NotificationsRepository(
    private val database: DailyFocusDatabase,
) {
    private val dao = database.notificationRecordDao()
    private val taskDao = database.activityTaskDao()

    suspend fun recordNotification(
        type: String,
        title: String,
        message: String,
        dedupeKey: String,
        taskId: String? = null,
        category: String? = null,
        scheduledAtEpoch: Long? = null,
        sentAtEpoch: Long? = null,
        status: String = "created",
    ): NotificationRecordEntity {
        val insertedId = dao.insert(
            NotificationRecordEntity(
                type = type,
                title = title,
                message = message,
                dedupeKey = dedupeKey,
                taskId = taskId,
                category = category,
                scheduledAtEpoch = scheduledAtEpoch,
                sentAtEpoch = sentAtEpoch,
                status = status,
            ),
        )
        return if (insertedId == -1L) {
            dao.getByDedupeKey(dedupeKey)
                ?: error("Notification deduplication record '$dedupeKey' was not found.")
        } else {
            dao.getById(insertedId)
                ?: error("Could not retrieve notification record '$insertedId'.")
        }
    }

    suspend fun getAll(): List<NotificationRecordEntity> = dao.getAll()

    suspend fun getUnreadCount(): Int = dao.getUnreadCount()

    suspend fun markRead(id: Long) = dao.markRead(id, System.currentTimeMillis())

    suspend fun updateDeliveryStatus(id: Long, status: String, sentAtEpoch: Long? = null) =
        dao.updateDeliveryStatus(id, status, sentAtEpoch)

    suspend fun recordTaskCompletion(taskId: String): NotificationRecordEntity? {
        val task = taskDao.getTaskById(taskId) ?: return null
        if (!task.completed || task.deleted) return null
        return recordNotification(
            type = "productivity_update",
            title = "Task completed",
            message = "You completed ${task.title}.",
            dedupeKey = "task-completed:$taskId:${task.completedAtEpoch}",
            taskId = task.id,
            category = task.category,
            sentAtEpoch = null,
        )
    }

    suspend fun createDailyNotifications(
        date: LocalDate,
        scheduledAtEpoch: Long,
    ): List<NotificationRecordEntity> {
        val pending = ActivitiesRepository(database).getPendingTasks()
        if (pending.isEmpty()) return emptyList()

        val notifications = mutableListOf<NotificationRecordEntity>()
        notifications += recordNotification(
            type = "daily_task_reminder",
            title = "Your daily activities",
            message = "You have ${pending.size} pending ${if (pending.size == 1) "task" else "tasks"}.",
            dedupeKey = "daily-reminder:$date",
            scheduledAtEpoch = scheduledAtEpoch,
        )

        val upcoming = pending.filter {
            it.dueDate == date || it.dueDate == date.plusDays(1)
        }
        if (upcoming.isNotEmpty()) {
            notifications += recordNotification(
                type = "upcoming_task",
                title = "Upcoming tasks",
                message = upcoming.joinToString(limit = 3, truncated = "…") {
                    "${it.title} (due ${it.dueDate})"
                },
                dedupeKey = "upcoming-tasks:$date",
                taskId = upcoming.singleOrNull()?.id,
                category = upcoming.singleOrNull()?.category,
                scheduledAtEpoch = scheduledAtEpoch,
            )
        }

        val unfinished = pending.filter {
            Instant.ofEpochMilli(it.createdAtEpoch).atZone(ZoneId.systemDefault()).toLocalDate().isBefore(date)
        }
        if (unfinished.isNotEmpty()) {
            notifications += recordNotification(
                type = "unfinished_task",
                title = "Unfinished tasks",
                message = "${unfinished.size} task(s) from earlier days are still pending.",
                dedupeKey = "unfinished-tasks:$date",
                taskId = unfinished.singleOrNull()?.id,
                category = unfinished.singleOrNull()?.category,
                scheduledAtEpoch = scheduledAtEpoch,
            )
        }

        val missed = pending.filter { it.dueDate?.isBefore(date) == true }
        if (missed.isNotEmpty()) {
            notifications += recordNotification(
                type = "missed_task",
                title = "Past-due tasks",
                message = "${missed.size} unfinished task(s) passed their due date.",
                dedupeKey = "missed-tasks:$date",
                taskId = missed.singleOrNull()?.id,
                category = missed.singleOrNull()?.category,
                scheduledAtEpoch = scheduledAtEpoch,
            )
        }
        return notifications
    }
}

class ReportsRepository(
    private val database: DailyFocusDatabase,
) {
    private val dao = database.reportRecordDao()
    private val taskDao = database.activityTaskDao()

    suspend fun createReport(
        title: String,
        reportType: String,
        payloadJson: String,
        rangeStart: String? = null,
        rangeEnd: String? = null,
    ) {
        dao.insert(
            ReportRecordEntity(
                title = title,
                reportType = reportType,
                payloadJson = payloadJson,
                rangeStart = rangeStart,
                rangeEnd = rangeEnd,
            ),
        )
    }

    suspend fun getAll(): List<ReportRecordEntity> = dao.getAll()

    suspend fun clearHistory(currentDate: LocalDate = LocalDate.now()) {
        dao.clearHistoryExceptCurrent(DAILY_TASK_REPORT_TYPE, currentDate.toString())
    }

    suspend fun generateDailyTaskReport(date: LocalDate): ReportRecordEntity =
        database.withTransaction {
            val activeTasks = taskDao.getAllTasks()
                .filterNot { it.deleted }
            val categories = JSONArray()
            ActivityCategory.entries.forEach { category ->
                val categoryTasks = JSONArray()
                activeTasks
                    .filter { it.category == category.databaseValue }
                    .sortedWith(compareBy<ActivityTaskEntity> { it.createdAtEpoch }.thenBy { it.displayOrder })
                    .forEach { task ->
                        categoryTasks.put(
                            JSONObject()
                                .put("id", task.id)
                                .put("title", task.title)
                                .put("description", task.description)
                                .put("status", if (task.completed) "completed" else "pending")
                                .put("dueDate", task.dueDate?.toString())
                                .put("completedAtEpoch", task.completedAtEpoch),
                        )
                    }
                categories.put(
                    JSONObject()
                        .put("category", category.databaseValue)
                        .put("tasks", categoryTasks),
                )
            }
            val generatedAt = System.currentTimeMillis()
            val payload = JSONObject()
                .put("date", date.toString())
                .put("generatedAtEpoch", generatedAt)
                .put("categories", categories)
                .toString()
            val existing = dao.getDailyReport(DAILY_TASK_REPORT_TYPE, date.toString())
            if (existing == null) {
                val id = dao.insert(
                    ReportRecordEntity(
                        title = "Daily task report",
                        reportType = DAILY_TASK_REPORT_TYPE,
                        generatedAtEpoch = generatedAt,
                        payloadJson = payload,
                        rangeStart = date.toString(),
                        rangeEnd = date.toString(),
                    ),
                )
                ReportRecordEntity(
                    id = id,
                    title = "Daily task report",
                    reportType = DAILY_TASK_REPORT_TYPE,
                    generatedAtEpoch = generatedAt,
                    payloadJson = payload,
                    rangeStart = date.toString(),
                    rangeEnd = date.toString(),
                )
            } else {
                existing.copy(generatedAtEpoch = generatedAt, payloadJson = payload).also {
                    dao.update(it)
                }
            }
        }

    private companion object {
        const val DAILY_TASK_REPORT_TYPE = "daily_tasks"
    }
}
