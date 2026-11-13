package com.personal.dailyfocus.dictionary

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.net.URL

class FreeDictionaryApiClient internal constructor(
    private val endpoint: String = ENDPOINT,
) : DictionaryApiService {
    override suspend fun lookup(word: String): DictionaryApiResult = withContext(Dispatchers.IO) {
        val normalized = word.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) {
            return@withContext DictionaryApiResult.Failure(DictionaryApiFailure.INVALID_RESPONSE)
        }

        var connection: HttpURLConnection? = null
        try {
            val encodedWord = Uri.encode(normalized)
            connection = URL("$endpoint$encodedWord").openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", USER_AGENT)

            val statusCode = connection.responseCode
            if (statusCode == HttpURLConnection.HTTP_NOT_FOUND) {
                return@withContext DictionaryApiResult.Failure(DictionaryApiFailure.NOT_FOUND)
            }
            if (statusCode == HTTP_TOO_MANY_REQUESTS) {
                return@withContext DictionaryApiResult.Failure(DictionaryApiFailure.RATE_LIMITED)
            }
            if (statusCode == HTTP_REQUEST_TIMEOUT) {
                return@withContext DictionaryApiResult.Failure(DictionaryApiFailure.TIMEOUT)
            }
            if (statusCode !in 200..299) {
                return@withContext DictionaryApiResult.Failure(DictionaryApiFailure.HTTP_ERROR)
            }

            val payload = connection.inputStream.bufferedReader().use { it.readText() }
            val entry = DictionaryApiResponseParser.parse(payload, normalized)
                ?: return@withContext DictionaryApiResult.Failure(DictionaryApiFailure.INVALID_RESPONSE)
            DictionaryApiResult.Success(entry, payload)
        } catch (_: SocketTimeoutException) {
            DictionaryApiResult.Failure(DictionaryApiFailure.TIMEOUT)
        } catch (_: UnknownHostException) {
            DictionaryApiResult.Failure(DictionaryApiFailure.OFFLINE)
        } catch (_: IOException) {
            DictionaryApiResult.Failure(DictionaryApiFailure.OFFLINE)
        } catch (_: JSONException) {
            DictionaryApiResult.Failure(DictionaryApiFailure.INVALID_RESPONSE)
        } finally {
            connection?.disconnect()
        }
    }

    private companion object {
        const val ENDPOINT = "https://api.dictionaryapi.dev/api/v2/entries/en/"
        const val CONNECT_TIMEOUT_MS = 5_000
        const val READ_TIMEOUT_MS = 5_000
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val HTTP_REQUEST_TIMEOUT = 408
        const val USER_AGENT = "DailyFocus Android app"
    }
}

internal object DictionaryApiResponseParser {
    fun parse(payload: String, requestedWord: String): DictionaryApiEntry? {
        val entries = JSONArray(payload)
        if (entries.length() == 0) return null

        val words = mutableListOf<String>()
        val phonetics = mutableListOf<Pair<String?, String?>>()
        val meanings = mutableListOf<DictionaryApiMeaning>()

        for (entryIndex in 0 until entries.length()) {
            val entry = entries.optJSONObject(entryIndex) ?: continue
            entry.optString("word").takeIf(String::isNotBlank)?.let(words::add)
            entry.optString("phonetic").takeIf(String::isNotBlank)?.let { phonetics += it to null }

            val phoneticItems = entry.optJSONArray("phonetics") ?: JSONArray()
            for (index in 0 until phoneticItems.length()) {
                val phonetic = phoneticItems.optJSONObject(index) ?: continue
                phonetics +=
                    phonetic.optString("text").takeIf(String::isNotBlank) to
                        phonetic.optString("audio").takeIf(String::isNotBlank)
            }

            val meaningItems = entry.optJSONArray("meanings") ?: JSONArray()
            for (meaningIndex in 0 until meaningItems.length()) {
                val meaning = meaningItems.optJSONObject(meaningIndex) ?: continue
                val definitions = mutableListOf<DictionaryApiDefinition>()
                val definitionItems = meaning.optJSONArray("definitions") ?: JSONArray()
                for (definitionIndex in 0 until definitionItems.length()) {
                    val definition = definitionItems.optJSONObject(definitionIndex) ?: continue
                    val text = definition.optString("definition").takeIf(String::isNotBlank) ?: continue
                    definitions += DictionaryApiDefinition(
                        definition = text,
                        example = definition.optString("example").takeIf(String::isNotBlank),
                        synonyms = stringArray(definition.optJSONArray("synonyms")),
                        antonyms = stringArray(definition.optJSONArray("antonyms")),
                    )
                }
                meanings += DictionaryApiMeaning(
                    partOfSpeech = meaning.optString("partOfSpeech").takeIf(String::isNotBlank),
                    definitions = definitions,
                    synonyms = stringArray(meaning.optJSONArray("synonyms")),
                    antonyms = stringArray(meaning.optJSONArray("antonyms")),
                )
            }
        }

        val word = words.firstOrNull() ?: requestedWord
        val phonetic = phonetics.firstNotNullOfOrNull { it.first }
        val audioUrl = phonetics.firstNotNullOfOrNull { it.second }
        val distinctMeanings = meanings.map { meaning ->
            meaning.copy(
                definitions = meaning.definitions.distinctBy {
                    listOf(it.definition, it.example.orEmpty())
                },
                synonyms = meaning.synonyms.distinct(),
                antonyms = meaning.antonyms.distinct(),
            )
        }
        if (phonetic == null && audioUrl == null && distinctMeanings.none { it.definitions.isNotEmpty() }) {
            return null
        }

        return DictionaryApiEntry(
            word = word,
            phonetic = phonetic,
            audioUrl = audioUrl,
            meanings = distinctMeanings,
            synonyms = distinctMeanings.flatMap { meaning ->
                meaning.synonyms + meaning.definitions.flatMap(DictionaryApiDefinition::synonyms)
            }.distinct(),
            antonyms = distinctMeanings.flatMap { meaning ->
                meaning.antonyms + meaning.definitions.flatMap(DictionaryApiDefinition::antonyms)
            }.distinct(),
        )
    }

    private fun stringArray(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                array.optString(index).takeIf(String::isNotBlank)?.let(::add)
            }
        }
    }
}
