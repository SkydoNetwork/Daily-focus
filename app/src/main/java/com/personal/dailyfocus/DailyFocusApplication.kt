package com.personal.dailyfocus

import android.app.Application
import android.util.Log
import com.personal.dailyfocus.data.DailyFocusDatabase
import com.personal.dailyfocus.curation.VocabularyCurationService
import com.personal.dailyfocus.migration.LegacyPreferenceMigrator
import com.personal.dailyfocus.repository.VocabularyRepository
import com.personal.dailyfocus.repository.DictionaryRepository
import com.personal.dailyfocus.repository.VocabularyWordModel
import com.personal.dailyfocus.dictionary.FreeDictionaryApiClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlinx.coroutines.flow.collect

class DailyFocusApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var databaseReadiness = CompletableDeferred<DailyFocusDatabase>()
    @Volatile
    private var initializationFailed = false
    @Volatile
    private var dictionaryRepository: DictionaryRepository? = null

    override fun onCreate() {
        super.onCreate()
        startInitialMigration()
    }

    suspend fun awaitRoomDatabase(): DailyFocusDatabase = databaseReadiness.await()

    suspend fun awaitDictionaryRepository(): DictionaryRepository {
        awaitRoomDatabase()
        return dictionaryRepository ?: error("Dictionary repository is not initialized.")
    }

    suspend fun retryInitialMigration(): DailyFocusDatabase {
        val deferred = synchronized(this) {
            if (!initializationFailed) {
                databaseReadiness
            } else {
                initializationFailed = false
                CompletableDeferred<DailyFocusDatabase>().also { databaseReadiness = it }
            }
        }
        if (!deferred.isCompleted) launchInitialMigration(deferred)
        return deferred.await()
    }

    private fun startInitialMigration() {
        launchInitialMigration(databaseReadiness)
    }

    private fun launchInitialMigration(result: CompletableDeferred<DailyFocusDatabase>) {
        applicationScope.launch {
            try {
                val database = DailyFocusDatabase.getInstance(this@DailyFocusApplication)
                val migration = LegacyPreferenceMigrator.migrate(this@DailyFocusApplication, database)
                val curatedPool = VocabularyCurationService(
                    this@DailyFocusApplication,
                    VocabularyRepository(database),
                ).preparePool()
                val selection = VocabularyRepository(database)
                    .getOrCreateDailySelection(LocalDate.now())
                val dictionaryRepository = DictionaryRepository(
                    database = database,
                    apiService = FreeDictionaryApiClient(),
                    onDictionaryUpdated = ::onDictionaryUpdated,
                )
                this@DailyFocusApplication.dictionaryRepository = dictionaryRepository
                Log.i(TAG, "Legacy data migration completed: $migration")
                Log.i(TAG, "Curated vocabulary pool prepared: $curatedPool")
                Log.i(TAG, "Today's vocabulary selection is ready: ${selection.words.map { it.word }}")
                result.complete(database)
                NotificationScheduler.scheduleDailyReminder(this@DailyFocusApplication)
                DailyVocabularyWidget.requestRefresh(this@DailyFocusApplication)
                requestDictionaryRefresh(selection.words)
            } catch (exception: Exception) {
                initializationFailed = true
                Log.e(TAG, "Room initialization is blocked because legacy data migration failed.", exception)
                result.completeExceptionally(exception)
            }
        }
    }

    fun requestDictionaryRefresh(words: List<VocabularyWordModel>) {
        val repository = dictionaryRepository ?: return
        applicationScope.launch {
            withDictionaryRefreshBatch {
                words.forEach { word ->
                    try {
                        repository.getDictionaryData(word.word).collect { }
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (exception: Exception) {
                        Log.e(TAG, "Could not retrieve dictionary data for ${word.word}.", exception)
                    }
                }
            }
        }
    }

    suspend fun <T> withDictionaryRefreshBatch(block: suspend () -> T): T {
        synchronized(dictionaryUpdateLock) {
            dictionaryUpdateBatchDepth++
        }
        try {
            return block()
        } finally {
            val shouldRefresh = synchronized(dictionaryUpdateLock) {
                dictionaryUpdateBatchDepth--
                check(dictionaryUpdateBatchDepth >= 0)
                if (dictionaryUpdateBatchDepth == 0 && dictionaryWidgetRefreshPending) {
                    dictionaryWidgetRefreshPending = false
                    true
                } else {
                    false
                }
            }
            if (shouldRefresh) DailyVocabularyWidget.requestRefresh(this)
        }
    }

    private fun onDictionaryUpdated() {
        val shouldRefresh = synchronized(dictionaryUpdateLock) {
            if (dictionaryUpdateBatchDepth > 0) {
                dictionaryWidgetRefreshPending = true
                false
            } else {
                true
            }
        }
        if (shouldRefresh) DailyVocabularyWidget.requestRefresh(this)
    }

    private companion object {
        const val TAG = "DailyFocusApplication"
    }

    private val dictionaryUpdateLock = Any()
    private var dictionaryUpdateBatchDepth = 0
    private var dictionaryWidgetRefreshPending = false
}
