package com.personal.dailyfocus.repository

import androidx.room.withTransaction
import com.personal.dailyfocus.data.DailyFocusDatabase
import com.personal.dailyfocus.data.VocabularyDefinitionEntity
import com.personal.dailyfocus.data.VocabularyEntryEntity
import com.personal.dailyfocus.data.VocabularySynonymEntity
import com.personal.dailyfocus.data.VocabularyAntonymEntity
import com.personal.dailyfocus.dictionary.DictionaryApiFailure
import com.personal.dailyfocus.dictionary.DictionaryApiService
import com.personal.dailyfocus.dictionary.DictionaryApiResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface DictionaryDataState {
    data object Loading : DictionaryDataState
    data class Fetching(
        val word: String,
        val cached: VocabularyWordModel?,
    ) : DictionaryDataState
    data class Available(
        val word: VocabularyWordModel,
        val fromCache: Boolean,
    ) : DictionaryDataState
    data class Unavailable(
        val word: String,
        val reason: DictionaryApiFailure,
        val cached: VocabularyWordModel?,
        val retryable: Boolean,
    ) : DictionaryDataState
}

class DictionaryRepository(
    private val database: DailyFocusDatabase,
    private val apiService: DictionaryApiService,
    private val onDictionaryUpdated: () -> Unit = {},
    private val nowEpochProvider: () -> Long = System::currentTimeMillis,
) {
    private val vocabularyRepository = VocabularyRepository(database)
    private val entryDao = database.vocabularyEntryDao()
    private val wordLocks = ConcurrentHashMap<String, Mutex>()

    fun getDictionaryData(
        word: String,
        forceRefresh: Boolean = false,
    ): Flow<DictionaryDataState> = flow {
        val normalized = word.trim().uppercase(Locale.ROOT)
        if (normalized.isEmpty()) {
            emit(
                DictionaryDataState.Unavailable(
                    word = word,
                    reason = DictionaryApiFailure.INVALID_RESPONSE,
                    cached = null,
                    retryable = false,
                ),
            )
            return@flow
        }

        emit(DictionaryDataState.Loading)
        val mutex = wordLocks.computeIfAbsent(normalized) { Mutex() }
        mutex.withLock {
            val existingEntry = entryDao.findByNormalizedWord(normalized)
            val storedWord = vocabularyRepository.findByWord(normalized)
            val cached = storedWord?.takeIf { word ->
                word.dictionaryCacheStatus == CACHE_SUCCESS &&
                    word.definitions.any { it.definition.isNotBlank() }
            }
            val now = nowEpochProvider()
            val cacheAge = existingEntry?.apiLastFetchedAtEpoch?.let { now - it }

            if (
                !forceRefresh &&
                existingEntry?.apiCacheStatus == CACHE_SUCCESS &&
                existingEntry.apiPayloadJson != null &&
                cached != null &&
                cacheAge != null &&
                cacheAge in 0..CACHE_TTL_MS
            ) {
                emit(DictionaryDataState.Available(cached, true))
                return@withLock
            }
            if (
                !forceRefresh &&
                existingEntry?.apiCacheStatus == CACHE_NOT_FOUND &&
                cacheAge != null &&
                cacheAge in 0..NEGATIVE_CACHE_TTL_MS
            ) {
                emit(
                    DictionaryDataState.Unavailable(
                        word = word,
                        reason = DictionaryApiFailure.NOT_FOUND,
                        cached = cached,
                        retryable = true,
                    ),
                )
                return@withLock
            }

            emit(DictionaryDataState.Fetching(word, cached))
            when (val response = apiService.lookup(word)) {
                is DictionaryApiResult.Success -> {
                    if (
                        !response.entry.word.equals(word.trim(), ignoreCase = true) ||
                        response.entry.meanings.none { meaning ->
                            meaning.definitions.any { it.definition.isNotBlank() }
                        }
                    ) {
                        emit(
                            DictionaryDataState.Unavailable(
                                word,
                                DictionaryApiFailure.INVALID_RESPONSE,
                                cached,
                                true,
                            ),
                        )
                    } else {
                        cacheResponse(response.entry, response.rawPayload)
                        onDictionaryUpdated()
                        val updated = vocabularyRepository.findByWord(response.entry.word)
                            ?: error("Cached dictionary entry '${response.entry.word}' could not be read.")
                        emit(DictionaryDataState.Available(updated, false))
                    }
                }
                is DictionaryApiResult.Failure -> {
                    if (response.reason == DictionaryApiFailure.NOT_FOUND && existingEntry != null) {
                        entryDao.markDictionaryNotFound(existingEntry.id, nowEpochProvider())
                    }
                    emit(
                        DictionaryDataState.Unavailable(
                            word = word,
                            reason = response.reason,
                            cached = cached,
                            retryable = response.reason != DictionaryApiFailure.NOT_FOUND ||
                                existingEntry == null,
                        ),
                    )
                }
            }
        }
    }

    private suspend fun cacheResponse(
        response: com.personal.dailyfocus.dictionary.DictionaryApiEntry,
        rawPayload: String,
    ) {
        val normalized = response.word.trim().uppercase(Locale.ROOT)
        val fetchedAt = nowEpochProvider()
        database.withTransaction {
            val existing = entryDao.findByNormalizedWord(normalized)
            val definitions = response.meanings.flatMap { meaning ->
                meaning.definitions.map { definition ->
                    VocabularyDefinitionModel(
                        partOfSpeech = meaning.partOfSpeech,
                        definition = definition.definition,
                        example = definition.example?.takeIf(String::isNotBlank),
                    )
                }
            }
            val primaryDefinition = VocabularyDefinitionSelector.select(response.word, definitions)
                ?: error("A successful dictionary response must contain a definition.")
            val entryId = existing?.id ?: entryDao.insert(
                VocabularyEntryEntity(
                    word = response.word,
                    normalizedWord = normalized,
                    meaning = primaryDefinition.definition,
                    exampleSentence = primaryDefinition.example.orEmpty(),
                    source = SOURCE_DICTIONARY_API,
                ),
            ).takeIf { it > 0 } ?: entryDao.findByNormalizedWord(normalized)?.id
                ?: error("Could not create vocabulary entry for '${response.word}'.")

            entryDao.updateDictionaryCache(
                entryId = entryId,
                meaning = primaryDefinition.definition,
                exampleSentence = primaryDefinition.example.orEmpty(),
                partOfSpeech = primaryDefinition.partOfSpeech,
                pronunciation = response.phonetic,
                audioUrl = response.audioUrl,
                apiPayloadJson = rawPayload,
                fetchedAtEpoch = fetchedAt,
            )
            entryDao.clearDefinitions(entryId)
            entryDao.insertDefinitions(
                definitions.mapIndexed { index, definition ->
                    VocabularyDefinitionEntity(
                        entryId = entryId,
                        displayOrder = index,
                        partOfSpeech = definition.partOfSpeech,
                        definition = definition.definition,
                        exampleSentence = definition.example,
                    )
                },
            )
            entryDao.clearSynonyms(entryId)
            entryDao.clearAntonyms(entryId)
            entryDao.insertSynonyms(
                response.synonyms.distinct().map { synonym ->
                    VocabularySynonymEntity(entryId = entryId, synonym = synonym)
                },
            )
            entryDao.insertAntonyms(
                response.antonyms.distinct().map { antonym ->
                    VocabularyAntonymEntity(entryId = entryId, antonym = antonym)
                },
            )
        }
    }

    companion object {
        const val CACHE_TTL_MS = 30L * 24 * 60 * 60 * 1_000
        const val NEGATIVE_CACHE_TTL_MS = 24L * 60 * 60 * 1_000
        const val CACHE_SUCCESS = "success"
        const val CACHE_NOT_FOUND = "not_found"
        const val SOURCE_DICTIONARY_API = "free_dictionary_api"
    }
}
