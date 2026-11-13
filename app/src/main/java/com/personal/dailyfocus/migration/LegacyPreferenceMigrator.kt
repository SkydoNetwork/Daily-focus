package com.personal.dailyfocus.migration

import android.content.Context
import androidx.room.withTransaction
import com.personal.dailyfocus.FocusRepository
import com.personal.dailyfocus.data.DailyFocusDatabase
import com.personal.dailyfocus.data.DailySelectionWordEntity
import com.personal.dailyfocus.data.DailyVocabularySelectionEntity
import com.personal.dailyfocus.data.MigrationStateEntity
import com.personal.dailyfocus.data.VocabularyRotationHistoryEntity
import com.personal.dailyfocus.repository.ActivitiesRepository
import com.personal.dailyfocus.repository.ActivityCategory
import com.personal.dailyfocus.repository.VocabularyRepository
import com.personal.dailyfocus.repository.VocabularyWordModel
import org.json.JSONArray
import org.json.JSONException
import java.time.LocalDate

data class MigrationIssue(
    val preferenceKey: String,
    val record: String,
    val reason: String,
)

data class LegacyMigrationResult(
    val alreadyComplete: Boolean,
    val vocabularyEntriesImported: Int,
    val savedWordsImported: Int,
    val dailySelectionsImported: Int,
    val activityTasksImported: Int,
    val rotationHistoryWordsImported: Int,
    val issues: List<MigrationIssue> = emptyList(),
)

class LegacyMigrationException(
    val issues: List<MigrationIssue>,
) : IllegalStateException(
    issues.joinToString(
        prefix = "Legacy preferences could not be fully migrated: ",
        separator = "; ",
    ) { "${it.preferenceKey} [${it.record}]: ${it.reason}" },
)

object LegacyPreferenceMigrator {
    private const val PREFS_NAME = "daily_focus_prefs"
    private const val KEY_SAVED_WORDS = "saved_vocabulary_words"
    private const val KEY_WORDS = "daily_words"
    private const val KEY_WORDS_DATE = "daily_words_date"
    private const val KEY_DAILY_HISTORY = "daily_vocabulary_history"
    private const val KEY_HISTORY = "vocabulary_history"
    private const val KEY_RECENT_WORDS = "recent_words"
    private const val MIGRATION_ID = "legacy_shared_preferences_v1"

    suspend fun migrate(context: Context, database: DailyFocusDatabase): LegacyMigrationResult {
        val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val snapshot = LegacySnapshot.read(preferences)
        val issues = snapshot.validate()
        if (issues.isNotEmpty()) throw LegacyMigrationException(issues)

        return database.withTransaction {
            if (database.migrationStateDao().isComplete(MIGRATION_ID)) {
                return@withTransaction LegacyMigrationResult(
                    alreadyComplete = true,
                    vocabularyEntriesImported = 0,
                    savedWordsImported = 0,
                    dailySelectionsImported = 0,
                    activityTasksImported = 0,
                    rotationHistoryWordsImported = 0,
                )
            }

            val vocabularyRepository = VocabularyRepository(database)
            val activitiesRepository = ActivitiesRepository(database)
            val entries = linkedMapOf<String, Long>()
            val allLegacyWords = snapshot.allWords()
            val bundledWords = FocusRepository.vocabulary.associateBy { it.word.uppercase() }
            var importedEntryCount = 0

            allLegacyWords.forEach { legacyWord ->
                val bundled = bundledWords[legacyWord.word.uppercase()]
                val existedBeforeMigration = vocabularyRepository.findByWord(legacyWord.word) != null
                val entryId = vocabularyRepository.importEntryIfAbsent(
                    word = legacyWord.word,
                    meaning = legacyWord.meaning.ifBlank { bundled?.meaning.orEmpty() },
                    example = legacyWord.example.ifBlank { bundled?.example.orEmpty() },
                    source = "legacy_shared_preferences",
                )
                if (!existedBeforeMigration) importedEntryCount++
                entries[legacyWord.word.uppercase()] = entryId
            }

            var savedCount = 0
            snapshot.savedWords.forEach { word ->
                val id = entries.getValue(word.word.uppercase())
                val alreadySaved = database.savedVocabularyDao().isSaved(id)
                database.savedVocabularyDao().save(
                    com.personal.dailyfocus.data.SavedVocabularyEntity(entryId = id),
                )
                if (!alreadySaved) savedCount++
            }

            var selectionCount = 0
            val dailySelections = buildList {
                snapshot.dailyHistory.forEach { add(it) }
                snapshot.currentSelection?.let { add(it) }
            }.distinctBy { it.date }

            dailySelections.forEach { selection ->
                val existingSelection = database.dailyVocabularySelectionDao()
                    .getSelection(selection.date.toString())
                if (existingSelection != null) {
                    val existingWordIds = existingSelection.words.map { it.wordId }
                    val existingEntries = database.vocabularyEntryDao().getByIds(existingWordIds)
                    if (
                        existingWordIds.size != WORDS_PER_DAY ||
                        existingWordIds.distinct().size != WORDS_PER_DAY ||
                        existingSelection.words.map { it.displayOrder }.distinct().size != WORDS_PER_DAY ||
                        existingEntries.size != WORDS_PER_DAY
                    ) {
                        throw LegacyMigrationException(
                            listOf(
                                MigrationIssue(
                                    KEY_DAILY_HISTORY,
                                    selection.date.toString(),
                                    "An existing Room selection is incomplete or references words missing from the migration source.",
                                ),
                            ),
                        )
                    }
                } else {
                    val selectionId = database.dailyVocabularySelectionDao().insertSelection(
                        DailyVocabularySelectionEntity(selectedDate = selection.date.toString()),
                    )
                    val actualId = if (selectionId > 0) selectionId else {
                        database.dailyVocabularySelectionDao().getSelectionId(selection.date.toString())
                            ?: error("Could not import selection dated ${selection.date}.")
                    }
                    database.dailyVocabularySelectionDao().insertWords(
                        selection.words.mapIndexed { index, word ->
                            DailySelectionWordEntity(
                                selectionId = actualId,
                                wordId = entries.getValue(word.word.uppercase()),
                                displayOrder = index,
                            )
                        },
                    )
                    selectionCount++
                }
            }

            val activityNames = listOf(
                ActivityCategory.READING,
                ActivityCategory.TRADING,
                ActivityCategory.CODING,
                ActivityCategory.DESIGNING,
            )
            var taskCount = 0
            activityNames.forEachIndexed { index, category ->
                val description = snapshot.activityDescriptions[category]
                if (!description.isNullOrBlank()) {
                    val imported = activitiesRepository.importLegacyTask(
                        taskId = "legacy-priority-${category.databaseValue}",
                        title = category.name.lowercase().replaceFirstChar(Char::uppercase),
                        description = description,
                        category = category,
                        displayOrder = index,
                    )
                    if (imported) taskCount++
                }
            }

            val historyRows = buildList {
                snapshot.generalHistory.forEach { word ->
                    add(
                        VocabularyRotationHistoryEntity(
                            entryId = entries.getValue(word.uppercase()),
                            historyType = "general",
                        ),
                    )
                }
                snapshot.recentWords.forEach { word ->
                    add(
                        VocabularyRotationHistoryEntity(
                            entryId = entries.getValue(word.uppercase()),
                            historyType = "recent",
                        ),
                    )
                }
            }.distinctBy { it.entryId to it.historyType }
            database.vocabularyRotationHistoryDao().insertAll(historyRows)

            database.migrationStateDao().markComplete(MigrationStateEntity(MIGRATION_ID))
            LegacyMigrationResult(
                alreadyComplete = false,
                vocabularyEntriesImported = importedEntryCount,
                savedWordsImported = savedCount,
                dailySelectionsImported = selectionCount,
                activityTasksImported = taskCount,
                rotationHistoryWordsImported = historyRows.size,
            )
        }
    }

    private data class LegacyWord(
        val word: String,
        val meaning: String,
        val example: String,
    )

    private data class LegacySelection(
        val date: LocalDate,
        val words: List<LegacyWord>,
    )

    private data class LegacySnapshot(
        val savedWords: List<LegacyWord>,
        val currentSelection: LegacySelection?,
        val dailyHistory: List<LegacySelection>,
        val generalHistory: List<String>,
        val recentWords: List<String>,
        val activityDescriptions: Map<ActivityCategory, String>,
        val issues: MutableList<MigrationIssue>,
    ) {
        fun allWords(): List<LegacyWord> {
            val words = linkedMapOf<String, LegacyWord>()
            FocusRepository.vocabulary.forEach { word ->
                words[word.word.uppercase()] = LegacyWord(word.word, word.meaning, word.example)
            }
            savedWords.forEach { words[it.word.uppercase()] = it }
            currentSelection?.words?.forEach { words[it.word.uppercase()] = it }
            dailyHistory.flatMap { it.words }.forEach { words[it.word.uppercase()] = it }
            val bundled = FocusRepository.vocabulary.associateBy { it.word.uppercase() }
            (generalHistory + recentWords).forEach { rawWord ->
                val word = rawWord.trim()
                if (word.isNotEmpty()) {
                    val bundledWord = bundled[word.uppercase()]
                    words.putIfAbsent(
                        word.uppercase(),
                        LegacyWord(word, bundledWord?.meaning.orEmpty(), bundledWord?.example.orEmpty()),
                    )
                }
            }
            return words.values.toList()
        }

        fun validate(): List<MigrationIssue> {
            val selectionsByDate = (dailyHistory + listOfNotNull(currentSelection)).groupBy { it.date }
            selectionsByDate.forEach { (date, selections) ->
                if (selections.map { it.words.map(LegacyWord::word) }.distinct().size > 1) {
                    issues += MigrationIssue(
                        KEY_DAILY_HISTORY,
                        date.toString(),
                        "Conflicting daily selections exist for the same date.",
                    )
                }
            }
            return issues.toList()
        }

        companion object {
            fun read(preferences: android.content.SharedPreferences): LegacySnapshot {
                val issues = mutableListOf<MigrationIssue>()
                val saved = readWordList(
                    preferences.getString(KEY_SAVED_WORDS, null),
                    KEY_SAVED_WORDS,
                    issues,
                )
                val currentWords = readWordList(
                    preferences.getString(KEY_WORDS, null),
                    KEY_WORDS,
                    issues,
                )
                val currentDateRaw = preferences.getString(KEY_WORDS_DATE, null)
                val currentSelection = if (currentDateRaw.isNullOrBlank() && currentWords.isEmpty()) {
                    null
                } else {
                    val date = parseDate(currentDateRaw, KEY_WORDS_DATE, "current", issues)
                    validateSelection(currentWords, KEY_WORDS, "current", issues)
                    if (date != null && currentWords.size == WORDS_PER_DAY) {
                        LegacySelection(date, currentWords)
                    } else {
                        null
                    }
                }

                val history = readDailyHistory(
                    preferences.getString(KEY_DAILY_HISTORY, null),
                    issues,
                )
                val generalHistory = readWordNames(
                    preferences.getString(KEY_HISTORY, null),
                    KEY_HISTORY,
                    issues,
                )
                val recent = readWordNames(
                    preferences.getString(KEY_RECENT_WORDS, null),
                    KEY_RECENT_WORDS,
                    issues,
                )

                val activityDescriptions = mapOf(
                    ActivityCategory.READING to preferences.getString("priority_reading", null)?.trim().orEmpty(),
                    ActivityCategory.TRADING to preferences.getString("priority_trading", null)?.trim().orEmpty(),
                    ActivityCategory.CODING to preferences.getString("priority_coding", null)?.trim().orEmpty(),
                    ActivityCategory.DESIGNING to preferences.getString("priority_designing", null)?.trim().orEmpty(),
                )
                return LegacySnapshot(
                    savedWords = saved,
                    currentSelection = currentSelection,
                    dailyHistory = history,
                    generalHistory = generalHistory,
                    recentWords = recent,
                    activityDescriptions = activityDescriptions,
                    issues = issues,
                )
            }
        }
    }

    private fun readWordList(
        raw: String?,
        key: String,
        issues: MutableList<MigrationIssue>,
    ): List<LegacyWord> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index)
                    val word = item?.optString("word")?.trim().orEmpty()
                    if (item == null || word.isBlank()) {
                        issues += MigrationIssue(key, "item $index", "Missing or invalid word record.")
                    } else {
                        add(
                            LegacyWord(
                                word = word,
                                meaning = item.optString("meaning"),
                                example = item.optString("example"),
                            ),
                        )
                    }
                }
            }
        } catch (_: JSONException) {
            if ("||" !in raw) {
                issues += MigrationIssue(key, "value", "Not valid JSON or legacy word encoding.")
                emptyList()
            } else {
                raw.split("||").mapIndexedNotNull { index, entry ->
                    val parts = entry.split("::", limit = 3)
                    if (parts.size == 3 && parts[0].isNotBlank()) {
                        LegacyWord(parts[0].trim(), parts[1], parts[2])
                    } else {
                        issues += MigrationIssue(key, "item $index", "Malformed legacy word record.")
                        null
                    }
                }
            }
        }
    }

    private fun readDailyHistory(
        raw: String?,
        issues: MutableList<MigrationIssue>,
    ): List<LegacySelection> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = try {
            JSONArray(raw)
        } catch (_: JSONException) {
            issues += MigrationIssue(KEY_DAILY_HISTORY, "value", "Daily history is not valid JSON.")
            return emptyList()
        }
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index)
                val record = "item $index"
                if (item == null) {
                    issues += MigrationIssue(KEY_DAILY_HISTORY, record, "Missing history object.")
                    continue
                }
                val date = parseDate(item.optString("date"), KEY_DAILY_HISTORY, record, issues)
                val wordsRaw = item.optJSONArray("words")?.toString()
                val words = readWordList(wordsRaw, "$KEY_DAILY_HISTORY.$record.words", issues)
                validateSelection(words, KEY_DAILY_HISTORY, record, issues)
                if (date != null && words.size == WORDS_PER_DAY && words.map { it.word.uppercase() }.distinct().size == WORDS_PER_DAY) {
                    add(LegacySelection(date, words))
                }
            }
        }
    }

    private fun readWordNames(
        raw: String?,
        key: String,
        issues: MutableList<MigrationIssue>,
    ): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val words = raw.split('|')
        words.forEachIndexed { index, word ->
            if (word.isBlank()) {
                issues += MigrationIssue(key, "item $index", "Blank history word.")
            }
        }
        return words.map(String::trim).filter(String::isNotEmpty).distinctBy(String::uppercase)
    }

    private fun validateSelection(
        words: List<LegacyWord>,
        key: String,
        record: String,
        issues: MutableList<MigrationIssue>,
    ) {
        val distinctWords = words.map { it.word.uppercase() }.distinct()
        if (words.size != WORDS_PER_DAY || distinctWords.size != WORDS_PER_DAY) {
            issues += MigrationIssue(
                key,
                record,
                "Expected exactly $WORDS_PER_DAY distinct words; found ${words.size} entries and ${distinctWords.size} distinct words.",
            )
        }
    }

    private fun parseDate(
        raw: String?,
        key: String,
        record: String,
        issues: MutableList<MigrationIssue>,
    ): LocalDate? = try {
        raw?.let(LocalDate::parse) ?: throw IllegalArgumentException("Date is missing.")
    } catch (exception: Exception) {
        issues += MigrationIssue(key, record, "Invalid date '${raw.orEmpty()}'.")
        null
    }

    private const val WORDS_PER_DAY = 3
}
