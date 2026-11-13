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
        val frequencyWords = (1..200).map { "filler$it" } + listOf(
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
        assertEquals(201, candidates.first { it.word == "reliable" }.frequencyRank)
    }

    @Test
    fun selectionAvoidsPreviouslyShownWordsAndRelatedForms() {
        val pool = listOf(
            candidate("creating", 201),
            candidate("creation", 202),
            candidate("useful", 203),
            candidate("adaptable", 204),
            candidate("clear", 205),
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
    fun curatedPoolIsStoredInRoomOnceAndAvailableOffline() = runBlocking {
        val pool = listOf(
            candidate("reliable", 201),
            candidate("business", 202),
            candidate("valuable", 203),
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

    private fun candidate(word: String, rank: Int) = CuratedVocabularyCandidateModel(
        word = word,
        frequencyRank = rank,
        practicalityScore = 100.0 - rank,
    )
}
