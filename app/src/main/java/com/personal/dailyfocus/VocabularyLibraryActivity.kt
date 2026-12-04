package com.personal.dailyfocus

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.personal.dailyfocus.repository.DictionaryDataState
import com.personal.dailyfocus.repository.DictionaryRepository
import com.personal.dailyfocus.repository.VocabularyRepository
import com.personal.dailyfocus.vocabulary.VocabularyQuizBuilder
import com.personal.dailyfocus.vocabulary.VocabularyQuizQuestion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class VocabularyLibraryActivity : AppCompatActivity() {
    private lateinit var repository: FocusRepository
    private lateinit var content: LinearLayout
    private var reviewQuestions: List<VocabularyQuizQuestion> = emptyList()
    private var reviewQuestionIndex = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = FocusRepository(applicationContext)
        setContentView(R.layout.activity_vocabulary_library)
        content = findViewById(R.id.libraryContent)
        render()
    }

    override fun onResume() {
        super.onResume()
        if (::content.isInitialized) render()
    }

    private fun render() {
        content.removeAllViews()
        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_SAVED
        val title = findViewById<TextView>(R.id.libraryTitle)
        val description = findViewById<TextView>(R.id.libraryDescription)
        when (mode) {
            MODE_HISTORY -> {
                title.setText(R.string.vocabulary_history_title)
                description.setText(R.string.vocabulary_history_description)
                renderHistory()
            }
            MODE_REVIEW -> {
                title.setText(R.string.word_review_title)
                description.setText(R.string.word_review_description)
                renderReview()
            }
            else -> {
                title.setText(R.string.saved_words_title)
                description.setText(R.string.saved_words_description)
                renderWordList(repository.getSavedWords(), R.string.no_saved_words)
            }
        }
    }

    private fun renderHistory() {
        val history = repository.getVocabularyHistory()
        if (history.isEmpty()) {
            content.addView(bodyText(R.string.no_vocabulary_history))
            return
        }
        history.forEach { day ->
            content.addView(sectionTitle(day.date))
            renderWordList(day.words, null)
        }
    }

    private fun renderWordList(words: List<VocabularyWord>, emptyMessage: Int?) {
        if (words.isEmpty()) {
            emptyMessage?.let { content.addView(bodyText(it)) }
            return
        }
        words.forEach { word ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.rounded_card)
                setPadding(14, 11, 14, 11)
                isClickable = true
                isFocusable = true
                setOnClickListener { openWord(word) }
                addView(TextView(this@VocabularyLibraryActivity).apply {
                    text = word.word
                    setTextColor(getColor(R.color.accent))
                    textSize = 16f
                    setTypeface(typeface, Typeface.BOLD)
                })
            }
            content.addView(row, cardLayoutParams())
        }
    }

    private fun renderReview() {
        content.addView(bodyText(R.string.vocabulary_loading))
        lifecycleScope.launch {
            try {
                val app = application as DailyFocusApplication
                val vocabularyRepository = VocabularyRepository(app.awaitRoomDatabase())
                val dictionaryRepository = app.awaitDictionaryRepository()
                val words = app.withDictionaryRefreshBatch {
                    vocabularyRepository.getSavedWords().map { word ->
                        var latest = word
                        dictionaryRepository.getDictionaryData(word.word).collect { state ->
                            when (state) {
                                is DictionaryDataState.Available -> latest = state.word
                                is DictionaryDataState.Fetching -> state.cached
                                    ?.takeIf { it.dictionaryCacheStatus == DictionaryRepository.CACHE_SUCCESS }
                                    ?.let { latest = it }
                                is DictionaryDataState.Unavailable -> state.cached
                                    ?.takeIf { it.dictionaryCacheStatus == DictionaryRepository.CACHE_SUCCESS }
                                    ?.let { latest = it }
                                DictionaryDataState.Loading -> Unit
                            }
                        }
                        latest
                    }
                }
                reviewQuestions = VocabularyQuizBuilder.buildQuestions(words, maximumQuestions = 20)
                reviewQuestionIndex = 0
                renderReviewQuestion()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                content.removeAllViews()
                content.addView(bodyText(R.string.vocabulary_load_failed))
            }
        }
    }

    private fun renderReviewQuestion() {
        content.removeAllViews()
        val question = reviewQuestions.getOrNull(reviewQuestionIndex)
        if (question == null) {
            content.addView(bodyText(R.string.vocabulary_test_no_questions))
            return
        }
        content.addView(sectionTitle(question.prompt))
        val choices = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            setPadding(4, 8, 4, 8)
        }
        question.options.forEachIndexed { index, option ->
            choices.addView(RadioButton(this).apply {
                id = View.generateViewId()
                text = option
                tag = index
                textSize = 15f
                setTextColor(getColor(R.color.text_primary))
            })
        }
        val typedAnswer = if (question.options.isEmpty()) {
            EditText(this).apply {
                hint = getString(R.string.vocabulary_test_enter_word)
                inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            }.also(content::addView)
        } else {
            content.addView(choices)
            null
        }

        val feedback = bodyText("")
        content.addView(feedback)
        val checkButton = Button(this).apply { setText(R.string.vocabulary_test_check_answer) }
        content.addView(checkButton, cardLayoutParams())
        val nextButton = Button(this).apply {
            setText(R.string.vocabulary_test_next_question)
            visibility = View.GONE
        }
        content.addView(nextButton, cardLayoutParams())
        checkButton.setOnClickListener {
            val selectedAnswer = if (typedAnswer != null) {
                typedAnswer.text.toString().trim().takeIf(String::isNotEmpty)
            } else {
                choices.checkedRadioButtonId
                    .takeIf { it != -1 }
                    ?.let { choices.findViewById<RadioButton>(it).text.toString() }
            }
            if (selectedAnswer == null) {
                feedback.setText(R.string.vocabulary_test_choose_answer)
            } else {
                val correct = selectedAnswer.equals(question.answer, ignoreCase = true)
                feedback.setText(
                    if (correct) R.string.review_correct else R.string.review_try_again,
                )
                if (!correct) {
                    feedback.append(" ${question.answer}")
                }
                checkButton.visibility = View.GONE
                nextButton.visibility = View.VISIBLE
            }
        }
        nextButton.setOnClickListener {
            reviewQuestionIndex = (reviewQuestionIndex + 1) % reviewQuestions.size
            renderReviewQuestion()
        }
    }

    private fun openWord(word: VocabularyWord) {
        startActivity(
            Intent(this, WordDetailsActivity::class.java)
                .putExtra(WordDetailsActivity.EXTRA_WORD, word.word),
        )
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(getColor(R.color.text_primary))
        textSize = 17f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, 10, 0, 7)
    }

    private fun bodyText(stringId: Int): TextView = bodyText(getString(stringId))

    private fun bodyText(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(getColor(R.color.text_secondary))
        textSize = 14f
        setPadding(0, 8, 0, 8)
    }

    private fun cardLayoutParams() =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            bottomMargin = 8
        }

    companion object {
        const val EXTRA_MODE = "com.personal.dailyfocus.extra.VOCABULARY_MODE"
        const val MODE_SAVED = "saved"
        const val MODE_HISTORY = "history"
        const val MODE_REVIEW = "review"
    }
}
