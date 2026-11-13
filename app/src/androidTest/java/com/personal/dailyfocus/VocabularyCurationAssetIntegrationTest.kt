package com.personal.dailyfocus

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.dailyfocus.curation.VocabularyCurationService
import com.personal.dailyfocus.repository.VocabularyRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class VocabularyCurationAssetIntegrationTest {
    @Test
    fun packagedAssetsInitializeAndPersistCuratedPoolIdempotently() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue(context.assets.open("alpha.txt").use { it.read() >= 0 })
        assertTrue(context.assets.open("english_frequency_ranked.txt").use { it.read() >= 0 })

        val application = context.applicationContext as DailyFocusApplication
        val database = application.awaitRoomDatabase()
        val repository = VocabularyRepository(database)
        val initialPool = repository.getCuratedPool()

        assertTrue("Expected the app to initialize a substantial curated pool.", initialPool.size > 1_000)
        assertEquals(initialPool.size, initialPool.map { it.word }.distinct().size)
        val appSelection = repository.getDailySelection(LocalDate.now())
        assertTrue("First-launch initialization should persist today's three words.", appSelection != null)
        assertEquals(3, appSelection!!.size)

        val repeatedInitialization = VocabularyCurationService(context, repository).preparePool()
        assertEquals(initialPool.size, repeatedInitialization.candidateCount)
        assertEquals(0, repeatedInitialization.insertedCount)
        assertEquals(initialPool, repository.getCuratedPool())
        assertEquals(appSelection, repository.getDailySelection(LocalDate.now()))
    }
}
