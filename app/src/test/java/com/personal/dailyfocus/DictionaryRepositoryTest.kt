package com.personal.dailyfocus

import android.content.Context
import androidx.room.Room
import com.personal.dailyfocus.data.DailyFocusDatabase
import com.personal.dailyfocus.dictionary.DictionaryApiEntry
import com.personal.dailyfocus.dictionary.DictionaryApiFailure
import com.personal.dailyfocus.dictionary.DictionaryApiMeaning
import com.personal.dailyfocus.dictionary.DictionaryApiDefinition
import com.personal.dailyfocus.dictionary.DictionaryApiResult
import com.personal.dailyfocus.dictionary.DictionaryApiService
import com.personal.dailyfocus.dictionary.DictionaryApiResponseParser
import com.personal.dailyfocus.dictionary.FreeDictionaryApiClient
import com.personal.dailyfocus.repository.DictionaryDataState
import com.personal.dailyfocus.repository.DictionaryRepository
import com.personal.dailyfocus.repository.VocabularyRepository
import com.personal.dailyfocus.repository.VocabularyWordModel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DictionaryRepositoryTest {
    private lateinit var context: Context
    private lateinit var database: DailyFocusDatabase
    private lateinit var vocabularyRepository: VocabularyRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(
            context,
            DailyFocusDatabase::class.java,
        ).allowMainThreadQueries().build()
        vocabularyRepository = VocabularyRepository(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun successfulLookupCachesMultipleMeaningsAndPreventsRepeatedRequest() = runBlocking {
        val api = FakeDictionaryApi(successResult("bright"))
        val repository = DictionaryRepository(database, api) { NOW }

        val first = repository.getDictionaryData("bright").toList()
        val second = repository.getDictionaryData("BRIGHT").toList()

        assertEquals(1, api.requestCount)
        val firstResult = first.filterIsInstance<DictionaryDataState.Available>().single()
        val cachedResult = second.filterIsInstance<DictionaryDataState.Available>().single()
        assertFalse(firstResult.fromCache)
        assertTrue(cachedResult.fromCache)
        assertEquals(3, cachedResult.word.definitions.size)
        assertEquals(listOf("adjective", "adjective", "verb"), cachedResult.word.definitions.map { it.partOfSpeech })
        assertEquals("https://audio.example/bright.mp3", cachedResult.word.audioUrl)
        assertEquals(listOf("luminous"), cachedResult.word.synonyms)
        assertEquals(listOf("dark"), cachedResult.word.antonyms)
    }

    @Test
    fun validCacheIsAccessibleOfflineAndUncachedOfflineReturnsRetryState() = runBlocking {
        val onlineRepository = DictionaryRepository(
            database,
            FakeDictionaryApi(successResult("steady")),
        ) { NOW }
        val wordId = vocabularyRepository.upsertEntry("steady", "Local meaning", "Local example")
        val savedWord = VocabularyWordModel(id = wordId, word = "steady", meaning = "Local meaning")
        val otherWords = listOf("FIRST", "SECOND").map { word ->
            val id = vocabularyRepository.upsertEntry(word, "Meaning of $word", "Example of $word")
            VocabularyWordModel(id = id, word = word, meaning = "Meaning of $word")
        }
        vocabularyRepository.saveWord(wordId)
        vocabularyRepository.saveDailySelection(LocalDate.of(2026, 11, 12), listOf(savedWord) + otherWords)
        vocabularyRepository.addRotationHistory(listOf(savedWord), "general")
        onlineRepository.getDictionaryData("steady").toList()

        val offlineApi = FakeDictionaryApi(
            DictionaryApiResult.Failure(DictionaryApiFailure.OFFLINE),
        )
        val offlineRepository = DictionaryRepository(database, offlineApi) { NOW }
        val cachedStates = offlineRepository.getDictionaryData("steady").toList()
        assertEquals(0, offlineApi.requestCount)
        assertTrue(cachedStates.last() is DictionaryDataState.Available)
        assertEquals(3, vocabularyRepository.getDailySelection(LocalDate.of(2026, 11, 12))!!.size)
        assertTrue(vocabularyRepository.isWordSaved(wordId))
        assertEquals(
            listOf("steady"),
            vocabularyRepository.getRotationHistory("general").map { it.word },
        )

        val uncachedStates = offlineRepository.getDictionaryData("missing").toList()
        val unavailable = uncachedStates.last() as DictionaryDataState.Unavailable
        assertEquals(DictionaryApiFailure.OFFLINE, unavailable.reason)
        assertTrue(unavailable.retryable)
        assertEquals(null, unavailable.cached)
        assertEquals(1, offlineApi.requestCount)
    }

    @Test
    fun notFoundIsReportedWithoutOverwritingExistingVocabulary() = runBlocking {
        val id = vocabularyRepository.upsertEntry("notaword", "Existing local meaning", "Existing example")
        val api = FakeDictionaryApi(DictionaryApiResult.Failure(DictionaryApiFailure.NOT_FOUND))
        val states = DictionaryRepository(database, api) { NOW }
            .getDictionaryData("notaword").toList()

        val unavailable = states.last() as DictionaryDataState.Unavailable
        assertEquals(DictionaryApiFailure.NOT_FOUND, unavailable.reason)
        assertEquals("Existing local meaning", vocabularyRepository.findByWord("notaword")!!.meaning)
        assertEquals(id, vocabularyRepository.findByWord("notaword")!!.id)
    }

    @Test
    fun parserReadsMultiplePartsOfSpeechAndAllowsMissingOptionalFields() {
        val payload = """
            [
              {
                "word": "bright",
                "phonetics": [{"text": "/braɪt/", "audio": ""}],
                "meanings": [
                  {
                    "partOfSpeech": "adjective",
                    "definitions": [
                      {"definition": "Giving out or reflecting much light.", "example": "A bright room.", "synonyms": ["luminous"]},
                      {"definition": "Intelligent or quick-witted."}
                    ],
                    "antonyms": ["dark"]
                  },
                  {
                    "partOfSpeech": "verb",
                    "definitions": [{"definition": "To make or become bright."}]
                  }
                ]
              }
            ]
        """.trimIndent()

        val parsed = DictionaryApiResponseParser.parse(payload, "bright")

        assertNotNull(parsed)
        assertEquals("/braɪt/", parsed!!.phonetic)
        assertEquals(null, parsed.audioUrl)
        assertEquals(listOf("adjective", "verb"), parsed.meanings.map { it.partOfSpeech })
        assertEquals(3, parsed.meanings.sumOf { it.definitions.size })
        assertEquals("luminous", parsed.synonyms.single())
        assertEquals("dark", parsed.antonyms.single())
        assertEquals(null, parsed.meanings[0].definitions[1].example)
    }

    @Test
    fun apiClientReadsSuccessfulHttpResponseAndMapsNotFoundAndRateLimits() = runBlocking {
        val server = ServerSocket(0)
        val serverThread = Thread {
            repeat(5) {
                server.accept().use { socket ->
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                    val path = reader.readLine().orEmpty().split(' ').getOrNull(1).orEmpty()
                    while (reader.readLine()?.isNotEmpty() == true) {
                        Unit
                    }
                    val (status, body) = when (path) {
                        "/entries/en/bright" -> 200 to
                            """[{"word":"bright","meanings":[{"partOfSpeech":"adjective","definitions":[{"definition":"Giving out light."}]}]}]"""
                        "/entries/en/notfound" -> 404 to ""
                        "/entries/en/limited" -> 429 to ""
                        "/entries/en/timeout" -> 408 to ""
                        else -> 200 to "[]"
                    }
                    val bodyBytes = body.toByteArray(StandardCharsets.UTF_8)
                    val reason = when (status) {
                        200 -> "OK"
                        404 -> "Not Found"
                        408 -> "Request Timeout"
                        else -> "Too Many Requests"
                    }
                    val headers = "HTTP/1.1 $status $reason\r\n" +
                        "Content-Length: ${bodyBytes.size}\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().apply {
                        write(headers.toByteArray(StandardCharsets.UTF_8))
                        write(bodyBytes)
                        flush()
                    }
                }
            }
        }.apply { isDaemon = true }
        serverThread.start()

        try {
            val client = FreeDictionaryApiClient(
                "http://127.0.0.1:${server.localPort}/entries/en/",
            )
            val success = client.lookup("bright") as DictionaryApiResult.Success
            assertEquals("bright", success.entry.word)
            assertEquals("Giving out light.", success.entry.meanings.single().definitions.single().definition)
            assertEquals(
                DictionaryApiFailure.NOT_FOUND,
                (client.lookup("notfound") as DictionaryApiResult.Failure).reason,
            )
            assertEquals(
                DictionaryApiFailure.RATE_LIMITED,
                (client.lookup("limited") as DictionaryApiResult.Failure).reason,
            )
            assertEquals(
                DictionaryApiFailure.INVALID_RESPONSE,
                (client.lookup("invalid") as DictionaryApiResult.Failure).reason,
            )
            assertEquals(
                DictionaryApiFailure.TIMEOUT,
                (client.lookup("timeout") as DictionaryApiResult.Failure).reason,
            )
        } finally {
            server.close()
            serverThread.join(1_000)
        }

        val closedPort = ServerSocket(0).use { it.localPort }
        val offlineResult = FreeDictionaryApiClient(
            "http://127.0.0.1:$closedPort/entries/en/",
        ).lookup("offline")
        assertEquals(
            DictionaryApiFailure.OFFLINE,
            (offlineResult as DictionaryApiResult.Failure).reason,
        )
    }

    private fun successResult(word: String) = DictionaryApiResult.Success(
        entry = DictionaryApiEntry(
            word = word,
            phonetic = "/bɹaɪt/",
            audioUrl = "https://audio.example/bright.mp3",
            meanings = listOf(
                DictionaryApiMeaning(
                    partOfSpeech = "adjective",
                    definitions = listOf(
                        DictionaryApiDefinition("Giving out or reflecting much light.", "A bright room.", listOf("luminous"), listOf("dark")),
                        DictionaryApiDefinition("Intelligent or quick-witted.", null, emptyList(), emptyList()),
                    ),
                    synonyms = emptyList(),
                    antonyms = emptyList(),
                ),
                DictionaryApiMeaning(
                    partOfSpeech = "verb",
                    definitions = listOf(
                        DictionaryApiDefinition("To make or become bright.", null, emptyList(), emptyList()),
                    ),
                    synonyms = emptyList(),
                    antonyms = emptyList(),
                ),
            ),
            synonyms = listOf("luminous"),
            antonyms = listOf("dark"),
        ),
        rawPayload = """[{"word":"$word"}]""",
    )

    private class FakeDictionaryApi(
        private val result: DictionaryApiResult,
    ) : DictionaryApiService {
        var requestCount = 0
            private set

        override suspend fun lookup(word: String): DictionaryApiResult {
            requestCount++
            return result
        }
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
