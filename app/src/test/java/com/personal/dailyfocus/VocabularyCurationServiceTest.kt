package com.personal.dailyfocus

import android.content.Context
import androidx.room.Room
import com.personal.dailyfocus.curation.VocabularyCurationService
import com.personal.dailyfocus.data.DailyFocusDatabase
import com.personal.dailyfocus.repository.CuratedVocabularyCandidateModel
import com.personal.dailyfocus.repository.VocabularyRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class VocabularyCurationServiceTest {
    private lateinit var context: Context
    private lateinit var database: DailyFocusDatabase
    private lateinit var repository: VocabularyRepository
    private lateinit var service: VocabularyCurationService

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(
            context,
            DailyFocusDatabase::class.java,
        ).allowMainThreadQueries().build()
        repository = VocabularyRepository(database)
        service = VocabularyCurationService(context, repository)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun curationNormalizesDeduplicatesAndRanksByFrequencyNotAlphabeticalOrder() {
        val frequencyWords = (1..2_999).map { "filler$it" } + listOf(
            "reliable",
            "business",
            "valuable",
            "valuable",
            "biology",
            "michael",
            "the",
            "not-in-dictionary",
            "invalid-word",
        )
        val alphaWords = listOf(
            "valuable",
            "BUSINESS",
            "reliable",
            "biology",
            "michael",
            "the",
            "valid",
            "valuable",
        )

        val candidates = service.curateCandidates(alphaWords, frequencyWords)

        assertEquals(candidates.map { it.word }.distinct(), candidates.map { it.word })
        assertTrue(candidates.all { it.word in alphaWords.map(String::lowercase) })
        assertFalse(candidates.any { it.word in setOf("biology", "michael", "the", "valid") })
        assertTrue(candidates.any { it.word == "business" })
        assertTrue(candidates.any { it.word == "reliable" })
        assertTrue(candidates.any { it.word == "valuable" })
        assertEquals(3_000, candidates.first { it.word == "reliable" }.frequencyRank)
    }

    @Test
    fun curationPrefersBaseWordWhenAnInflectionSharesItsFamily() {
        val candidates = service.curateCandidates(
            alphabeticalWords = listOf("remedy", "remedies"),
            frequencyWords = listOf("remedy", "remedies"),
        )

        assertTrue(candidates.any { it.word == "remedy" })
        assertFalse(candidates.any { it.word == "remedies" })
    }

    @Test
    fun curationTargetsTheMiddleOfTheCurrentFrequencyList() {
        val frequencyWords = MutableList(3_000) { "placeholder$it" }.apply {
            this[99] = "rarecandidate"
            this[1_499] = "middleword"
            this[2_899] = "commonword"
        }
        val candidates = service.curateCandidates(
            alphabeticalWords = listOf("rarecandidate", "middleword", "commonword"),
            frequencyWords = frequencyWords,
        ).associateBy { it.word }

        assertTrue(candidates.getValue("middleword").practicalityScore >
            candidates.getValue("rarecandidate").practicalityScore)
        assertTrue(candidates.getValue("middleword").practicalityScore >
            candidates.getValue("commonword").practicalityScore)
    }

    @Test
    fun selectionAvoidsPreviouslyShownWordsAndRelatedForms() {
        val pool = listOf(
            candidate("creating", 3_001),
            candidate("creation", 3_002),
            candidate("useful", 3_003),
            candidate("adaptable", 3_004),
            candidate("clear", 3_005),
        )

        val selected = service.selectCandidates(
            pool,
            previouslyDisplayedWords = setOf("CREATING"),
        )

        assertEquals(3, selected.size)
        assertTrue(selected.none { it.word == "creating" || it.word == "creation" })
        assertEquals(3, selected.map { it.word }.distinct().size)
    }

    @Test
    fun selectionPrefersMiddleFrequencyCandidates() {
        val pool = listOf(
            candidate("common", 100),
            candidate("simple", 1_000),
            candidate("perspective", 3_300),
            candidate("remedy", 3_500),
            candidate("tragedy", 3_700),
            candidate("subtle", 9_700),
        )

        val selected = service.selectCandidates(pool, emptySet())

        assertEquals(3, selected.size)
        assertFalse(selected.any { it.word == "common" || it.word == "simple" })
        assertTrue(selected.map { it.word }.containsAll(listOf("perspective", "remedy", "tragedy")))
    }

    @Test
    fun curatedPoolIsStoredInRoomOnceAndAvailableOffline() = runBlocking {
        val pool = listOf(
            candidate("reliable", 3_001),
            candidate("business", 3_002),
            candidate("valuable", 3_003),
        )
        val insertedCount = repository.storeCuratedPool("test-curation-v1", pool)
        val stored = repository.getCuratedPool()

        assertEquals(pool.size, insertedCount)
        assertEquals(pool.size, stored.size)
        assertEquals(stored.sortedWith(
            compareByDescending<CuratedVocabularyCandidateModel> { it.practicalityScore }
                .thenBy { it.frequencyRank }
                .thenBy { it.word },
        ), stored)

        val secondRunInsertedCount = repository.storeCuratedPool("test-curation-v1", pool)
        assertEquals(0, secondRunInsertedCount)
        assertTrue(repository.isCuratedPoolInitialized("test-curation-v1"))
        assertEquals(stored, repository.getCuratedPool())
    }

    @Test
    fun bundledSelectionExcludesBasicRanksAndKeepsIntermediateWords() = runBlocking {
        val result = service.preparePool()
        val pool = repository.getCuratedPool()
        val topCandidates = repository.getCuratedPool(limit = 3)

        assertEquals(result.candidateCount, pool.size)
        assertTrue(pool.all { it.frequencyRank in 1..10_000 })
        assertTrue(pool.none { it.word in setOf("management", "education", "community", "meaning") })
        val expectedIntermediateWords = listOf("remedy", "tragedy", "cognitive", "adjacent")
        val missingIntermediateWords = expectedIntermediateWords - pool.map { it.word }.toSet()
        assertTrue("Missing intermediate words: $missingIntermediateWords", missingIntermediateWords.isEmpty())
        assertFalse(pool.any { it.word == "polyester" })
        assertTrue(topCandidates.all {
            it.frequencyRank in 1..10_000
        })
    }

    private fun candidate(word: String, rank: Int) = CuratedVocabularyCandidateModel(
        word = word,
        frequencyRank = rank,
        practicalityScore = 100.0 - 25.0 * kotlin.math.abs(
            kotlin.math.ln(rank.toDouble()) - kotlin.math.ln(5_500.0),
        ) / kotlin.math.ln(10_000.0) +
            when (word.length) {
                in 6..10 -> 8.0
                5, 11 -> 5.0
                else -> 1.0
            } +
            if (listOf("able", "ation", "ful", "ity", "ive", "ment", "ness", "ship", "tion")
                    .any(word::endsWith)
            ) {
                3.0
            } else {
                0.0
            } -
            if (word.length > 12) 5.0 else 0.0,
    )
}
