package com.personal.dailyfocus

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.personal.dailyfocus.dictionary.DictionaryApiFailure
import com.personal.dailyfocus.repository.VocabularyRepository
import com.personal.dailyfocus.repository.VocabularyWordModel
import com.personal.dailyfocus.repository.DictionaryDataState
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var repository: FocusRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = FocusRepository(applicationContext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        setContentView(R.layout.activity_main)
    }

    override fun onResume() {
        super.onResume()
        if (::repository.isInitialized) {
            loadTodaysFocus()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        loadTodaysFocus()
    }

    private fun loadTodaysFocus() {
        if (!repository.markTodayShown()) {
            Log.e(TAG, "Could not persist the date for today's display.")
        }
        lifecycleScope.launch {
            try {
                val database = (application as DailyFocusApplication).awaitRoomDatabase()
                val vocabularyRepository = VocabularyRepository(database)
                val selection = vocabularyRepository
                    .getOrCreateDailySelection(LocalDate.now())
                if (selection.created) {
                    DailyVocabularyWidget.requestRefresh(this@MainActivity)
                }
                refreshFocusContent(selection.words)
                val app = application as DailyFocusApplication
                val dictionaryRepository = app.awaitDictionaryRepository()
                app.withDictionaryRefreshBatch {
                    selection.words.forEach { selectedWord ->
                        dictionaryRepository.getDictionaryData(selectedWord.word).collect { state ->
                            if (isFinishing || isDestroyed) return@collect
                            when (state) {
                                is DictionaryDataState.Available -> {
                                    val updated = vocabularyRepository.getDailySelection(LocalDate.now())
                                    if (updated != null) refreshFocusContent(updated)
                                }
                                is DictionaryDataState.Unavailable -> {
                                    if (state.cached == null) {
                                        showDictionaryError(selection.words, selectedWord, state.reason)
                                    }
                                }
                                DictionaryDataState.Loading,
                                is DictionaryDataState.Fetching,
                                -> Unit
                            }
                        }
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Log.e(TAG, "Could not load today's vocabulary from Room.", exception)
            }
        }
    }

    private fun refreshFocusContent(words: List<VocabularyWordModel>) {
        bindWord(R.id.wordOne, R.id.meaningOne, R.id.exampleOne, words.getOrNull(0))
        bindWord(R.id.wordTwo, R.id.meaningTwo, R.id.exampleTwo, words.getOrNull(1))
        bindWord(R.id.wordThree, R.id.meaningThree, R.id.exampleThree, words.getOrNull(2))
        listOf(R.id.wordOne, R.id.wordTwo, R.id.wordThree).forEachIndexed { index, viewId ->
            val word = words.getOrNull(index) ?: return@forEachIndexed
            findViewById<TextView>(viewId).setOnClickListener {
                startActivity(
                    Intent(this, WordDetailsActivity::class.java)
                        .putExtra(WordDetailsActivity.EXTRA_WORD, word.word),
                )
            }
        }

        findViewById<TextView>(R.id.priorityReading).text = repository.getPriorityDescription("reading")
        findViewById<TextView>(R.id.priorityTrading).text = repository.getPriorityDescription("trading")
        findViewById<TextView>(R.id.priorityCoding).text = repository.getPriorityDescription("coding")
        findViewById<TextView>(R.id.priorityDesigning).text = repository.getPriorityDescription("designing")
    }

    private fun bindWord(wordId: Int, meaningId: Int, exampleId: Int, word: VocabularyWordModel?) {
        val wordView = findViewById<TextView>(wordId)
        val meaningView = findViewById<TextView>(meaningId)
        val exampleView = findViewById<TextView>(exampleId)

        if (word == null) {
            wordView.text = ""
            meaningView.text = ""
            exampleView.text = ""
            return
        }

        wordView.text = word.word
        val primaryDefinition = word.primaryDefinition
        val hasDictionaryData = word.dictionaryCacheStatus == "success" && primaryDefinition != null
        meaningView.text = if (hasDictionaryData) {
            primaryDefinition?.definition.orEmpty()
        } else {
            ""
        }
        exampleView.text = if (hasDictionaryData) {
            primaryDefinition?.example.orEmpty()
        } else {
            ""
        }
        meaningView.visibility = if (meaningView.text.isNullOrBlank()) android.view.View.GONE else android.view.View.VISIBLE
        exampleView.visibility = if (exampleView.text.isNullOrBlank()) android.view.View.GONE else android.view.View.VISIBLE
    }

    private fun showDictionaryError(
        words: List<VocabularyWordModel>,
        word: VocabularyWordModel,
        reason: DictionaryApiFailure,
    ) {
        val index = words.indexOfFirst { it.id == word.id }
        val viewIds = listOf(
            Triple(R.id.wordOne, R.id.meaningOne, R.id.exampleOne),
            Triple(R.id.wordTwo, R.id.meaningTwo, R.id.exampleTwo),
            Triple(R.id.wordThree, R.id.meaningThree, R.id.exampleThree),
        ).getOrNull(index) ?: return
        findViewById<TextView>(viewIds.second).setText(
            when (reason) {
                DictionaryApiFailure.NOT_FOUND -> R.string.vocabulary_dictionary_not_found
                DictionaryApiFailure.OFFLINE -> R.string.vocabulary_dictionary_unavailable
                else -> R.string.vocabulary_dictionary_error
            },
        )
        findViewById<TextView>(viewIds.second).visibility = android.view.View.VISIBLE
        findViewById<TextView>(viewIds.third).visibility = android.view.View.GONE
    }

    private companion object {
        const val TAG = "DailyFocus"
    }
}
