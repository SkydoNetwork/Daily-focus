package com.personal.dailyfocus.dictionary

data class DictionaryApiEntry(
    val word: String,
    val phonetic: String?,
    val audioUrl: String?,
    val meanings: List<DictionaryApiMeaning>,
    val synonyms: List<String>,
    val antonyms: List<String>,
)

data class DictionaryApiMeaning(
    val partOfSpeech: String?,
    val definitions: List<DictionaryApiDefinition>,
    val synonyms: List<String>,
    val antonyms: List<String>,
)

data class DictionaryApiDefinition(
    val definition: String,
    val example: String?,
    val synonyms: List<String>,
    val antonyms: List<String>,
)

sealed interface DictionaryApiResult {
    data class Success(val entry: DictionaryApiEntry, val rawPayload: String) : DictionaryApiResult
    data class Failure(val reason: DictionaryApiFailure) : DictionaryApiResult
}

enum class DictionaryApiFailure {
    NOT_FOUND,
    OFFLINE,
    TIMEOUT,
    RATE_LIMITED,
    HTTP_ERROR,
    INVALID_RESPONSE,
}

interface DictionaryApiService {
    suspend fun lookup(word: String): DictionaryApiResult
}
