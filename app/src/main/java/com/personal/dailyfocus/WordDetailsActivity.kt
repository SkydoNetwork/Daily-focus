package com.personal.dailyfocus

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.personal.dailyfocus.dictionary.DictionaryApiFailure
import com.personal.dailyfocus.repository.DictionaryDataState
import com.personal.dailyfocus.repository.DictionaryRepository
import com.personal.dailyfocus.repository.VocabularyDefinitionModel
import com.personal.dailyfocus.repository.VocabularyRepository
import com.personal.dailyfocus.repository.VocabularyWordModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class WordDetailsActivity : AppCompatActivity() {
    private lateinit var selectedWord: String
    private var vocabularyWord: VocabularyWordModel? = null
    private lateinit var audioPlayer: VocabularyAudioPlayer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedWord = intent.getStringExtra(EXTRA_WORD).orEmpty()
        if (selectedWord.isBlank()) {
            finish()
            return
        }

        setContentView(R.layout.activity_word_details)
        audioPlayer = VocabularyAudioPlayer(this)
        findViewById<TextView>(R.id.detailWord).text = selectedWord
        findViewById<ImageButton>(R.id.saveWordButton).setOnClickListener { toggleSaved() }
        findViewById<Button>(R.id.detailRetryButton).setOnClickListener { loadDictionary(forceRefresh = true) }
        findViewById<ImageButton>(R.id.detailAudioButton).setOnClickListener { playAudio() }
        loadDictionary(forceRefresh = false)
    }

    override fun onDestroy() {
        if (::audioPlayer.isInitialized) audioPlayer.release()
        super.onDestroy()
    }

    private fun loadDictionary(forceRefresh: Boolean) {
        val status = findViewById<TextView>(R.id.detailStatus)
        status.setText(R.string.vocabulary_dictionary_loading)
        findViewById<Button>(R.id.detailRetryButton).visibility = View.GONE
        lifecycleScope.launch {
            try {
                val app = application as DailyFocusApplication
                val database = app.awaitRoomDatabase()
                val vocabularyRepository = VocabularyRepository(database)
                val dictionaryRepository = app.awaitDictionaryRepository()
                dictionaryRepository.getDictionaryData(selectedWord, forceRefresh).collect { state ->
                    when (state) {
                        DictionaryDataState.Loading -> status.setText(R.string.vocabulary_dictionary_loading)
                        is DictionaryDataState.Fetching -> state.cached?.let(::bindWord)
                            ?: status.setText(R.string.vocabulary_dictionary_loading)
                        is DictionaryDataState.Available -> {
                            bindWord(state.word)
                            vocabularyWord = vocabularyRepository.findByWord(selectedWord)
                            status.visibility = View.GONE
                            refreshBookmarkButton(vocabularyRepository)
                        }
                        is DictionaryDataState.Unavailable -> {
                            state.cached?.takeIf { it.dictionaryCacheStatus == "success" }?.let(::bindWord)
                            status.text = getString(
                                when (state.reason) {
                                    DictionaryApiFailure.NOT_FOUND -> R.string.vocabulary_dictionary_not_found
                                    DictionaryApiFailure.OFFLINE -> R.string.vocabulary_dictionary_unavailable
                                    else -> R.string.vocabulary_dictionary_error
                                },
                            )
                            status.visibility = View.VISIBLE
                            findViewById<Button>(R.id.detailRetryButton).visibility =
                                if (state.retryable) View.VISIBLE else View.GONE
                            vocabularyWord = vocabularyRepository.findByWord(selectedWord)
                            refreshBookmarkButton(vocabularyRepository)
                        }
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                status.setText(R.string.vocabulary_dictionary_error)
                status.visibility = View.VISIBLE
                findViewById<Button>(R.id.detailRetryButton).visibility = View.VISIBLE
            }
        }
    }

    private fun bindWord(word: VocabularyWordModel) {
        vocabularyWord = word
        findViewById<TextView>(R.id.detailWord).text = word.word
        val hasDictionaryData = word.dictionaryCacheStatus == DictionaryRepository.CACHE_SUCCESS
        val primaryDefinition = word.primaryDefinition.takeIf { hasDictionaryData }
        val definitions = if (hasDictionaryData) {
            word.definitions.filter { it.definition.isNotBlank() }
        } else {
            emptyList()
        }
        val pronunciation = word.pronunciation?.takeIf { hasDictionaryData && it.isNotBlank() }
        findViewById<TextView>(R.id.detailPronunciation).apply {
            text = pronunciation?.let { getString(R.string.vocabulary_pronunciation_value, it) }.orEmpty()
            visibility = if (pronunciation == null) View.GONE else View.VISIBLE
        }
        findViewById<TextView>(R.id.detailPartOfSpeech).apply {
            text = primaryDefinition?.partOfSpeech.orEmpty()
            visibility = if (text.isBlank()) View.GONE else View.VISIBLE
        }
        val meaningView = findViewById<TextView>(R.id.detailMeaning)
        meaningView.text = primaryDefinition?.definition
            ?: getString(R.string.vocabulary_no_dictionary_data)
        val exampleView = findViewById<TextView>(R.id.detailExample)
        exampleView.text = primaryDefinition?.example.orEmpty()
        val hasExample = !exampleView.text.isNullOrBlank()
        findViewById<TextView>(R.id.detailExampleHeading).visibility =
            if (hasExample) View.VISIBLE else View.GONE
        exampleView.visibility = if (hasExample) View.VISIBLE else View.GONE

        renderOtherDefinitions(definitions, primaryDefinition)
        bindRelatedWords(R.id.detailSynonymsHeading, R.id.detailSynonyms, word.synonyms, hasDictionaryData)
        bindRelatedWords(R.id.detailAntonymsHeading, R.id.detailAntonyms, word.antonyms, hasDictionaryData)
        findViewById<ImageButton>(R.id.detailAudioButton).visibility =
            if (definitions.isEmpty() || word.audioUrl.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    private fun renderOtherDefinitions(
        definitions: List<VocabularyDefinitionModel>,
        primaryDefinition: VocabularyDefinitionModel?,
    ) {
        val container = findViewById<LinearLayout>(R.id.detailOtherDefinitions)
        container.removeAllViews()
        val primaryIndex = definitions.indexOf(primaryDefinition)
        val otherDefinitions = definitions.filterIndexed { index, _ -> index != primaryIndex }
        val heading = findViewById<TextView>(R.id.detailOtherDefinitionsHeading)
        heading.visibility = if (otherDefinitions.isEmpty()) View.GONE else View.VISIBLE
        container.visibility = if (otherDefinitions.isEmpty()) View.GONE else View.VISIBLE
        otherDefinitions.forEach { definition ->
            definition.partOfSpeech?.takeIf(String::isNotBlank)?.let { partOfSpeech ->
                container.addView(detailLabel(partOfSpeech))
            }
            container.addView(detailBody(definition.definition))
            definition.example?.takeIf(String::isNotBlank)?.let { example ->
                container.addView(detailExample(example))
            }
        }
    }

    private fun bindRelatedWords(
        headingId: Int,
        valueId: Int,
        words: List<String>,
        hasDictionaryData: Boolean,
    ) {
        val relatedWords = words.filter(String::isNotBlank).distinct()
        val visible = hasDictionaryData && relatedWords.isNotEmpty()
        findViewById<TextView>(headingId).visibility = if (visible) View.VISIBLE else View.GONE
        findViewById<TextView>(valueId).apply {
            text = relatedWords.joinToString(", ")
            visibility = if (visible) View.VISIBLE else View.GONE
        }
    }

    private fun detailLabel(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(getColor(R.color.accent))
        textSize = 13f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, 12, 0, 2)
    }

    private fun detailBody(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(getColor(R.color.text_secondary))
        textSize = 14f
        setPadding(0, 4, 0, 0)
    }

    private fun detailExample(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(getColor(R.color.text_secondary))
        textSize = 14f
        setTypeface(typeface, android.graphics.Typeface.ITALIC)
        setPadding(0, 4, 0, 0)
    }

    private fun toggleSaved() {
        lifecycleScope.launch {
            try {
                val word = vocabularyWord ?: return@launch
                val repository = VocabularyRepository((application as DailyFocusApplication).awaitRoomDatabase())
                if (repository.isWordSaved(word.id)) repository.removeSavedWord(word.id)
                else repository.saveWord(word.id)
                refreshBookmarkButton(repository)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Toast.makeText(this@WordDetailsActivity, R.string.vocabulary_save_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    private suspend fun refreshBookmarkButton(repository: VocabularyRepository) {
        val word = vocabularyWord ?: return
        val saved = repository.isWordSaved(word.id)
        findViewById<ImageButton>(R.id.saveWordButton).apply {
            setImageResource(if (saved) R.drawable.ic_bookmark else R.drawable.ic_bookmark_border)
            contentDescription = getString(
                if (saved) R.string.remove_saved_word else R.string.save_word,
            )
            imageTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.accent))
        }
    }

    private fun playAudio() {
        vocabularyWord?.audioUrl?.let { url ->
            audioPlayer.play(url) { playing ->
                findViewById<ImageButton>(R.id.detailAudioButton).apply {
                    setImageResource(
                        if (playing) R.drawable.ic_volume_up_active else R.drawable.ic_volume_up,
                    )
                    contentDescription = getString(
                        if (playing) {
                            R.string.vocabulary_pronunciation_playing
                        } else {
                            R.string.vocabulary_play_audio
                        },
                    )
                    imageTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.accent))
                }
            }
        }
    }

    companion object {
        const val EXTRA_WORD = "com.personal.dailyfocus.extra.WORD"
    }
}
