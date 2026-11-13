package com.personal.dailyfocus

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.tabs.TabLayout
import com.personal.dailyfocus.dictionary.DictionaryApiFailure
import com.personal.dailyfocus.repository.AnalyticsRepository
import com.personal.dailyfocus.repository.DictionaryDataState
import com.personal.dailyfocus.repository.DictionaryRepository
import com.personal.dailyfocus.repository.VocabularyHistoryDayModel
import com.personal.dailyfocus.repository.VocabularyRepository
import com.personal.dailyfocus.repository.VocabularyTestResultModel
import com.personal.dailyfocus.repository.VocabularyWordModel
import com.personal.dailyfocus.vocabulary.VocabularyQuizBuilder
import com.personal.dailyfocus.vocabulary.VocabularyQuizQuestion
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class VocabularyNavigationFragment : Fragment(R.layout.fragment_vocabulary) {
    private var selectedTab = 0
    private var displayedTab = -1

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val tabs = view.findViewById<TabLayout>(R.id.vocabularyTabLayout)
        listOf(
            R.string.vocabulary_tab_today,
            R.string.vocabulary_tab_saved,
            R.string.vocabulary_tab_history,
            R.string.vocabulary_tab_test,
        ).forEach { title -> tabs.addTab(tabs.newTab().setText(title), false) }

        selectedTab = 0
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                selectedTab = tab.position
                showSection(tab.position)
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        tabs.getTabAt(selectedTab)?.select()
        showSection(selectedTab)
    }

    private fun showSection(position: Int) {
        if (displayedTab == position) return
        val tag = "vocabulary-section-$position"
        val manager = childFragmentManager
        val fragment = manager.findFragmentByTag(tag) ?: when (position) {
            0 -> VocabularyTodayFragment()
            1 -> VocabularySavedFragment()
            2 -> VocabularyHistoryFragment()
            else -> VocabularyTestFragment()
        }
        manager.beginTransaction().apply {
            manager.fragments.forEach { hide(it) }
            if (fragment.isAdded) show(fragment) else add(R.id.vocabularyTabContent, fragment, tag)
        }.commitNow()
        displayedTab = position
        (fragment as? VocabularyContentFragment)?.onVocabularyTabSelected()
    }

}

class VocabularyTodayFragment : VocabularyContentFragment() {
    private var vocabularyRepository: VocabularyRepository? = null
    private var dictionaryRepository: DictionaryRepository? = null
    private val cards = mutableMapOf<Long, VocabularyWordCard>()

    override fun refreshVocabularyContent() = loadToday()

    private fun loadToday() {
        content.removeAllViews()
        addMessage(R.string.vocabulary_loading)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val app = requireContext().applicationContext as DailyFocusApplication
                val database = app.awaitRoomDatabase()
                val repository = VocabularyRepository(database)
                vocabularyRepository = repository
                val today = LocalDate.now()
                val words = repository.getDailySelection(today)
                    ?: repository.getOrCreateDailySelection(today).words
                val savedIds = repository.getSavedWords().mapTo(HashSet()) { it.id }
                cards.clear()
                content.removeAllViews()
                words.forEach { word ->
                    val card = createWordCard(
                        word = word,
                        saved = word.id in savedIds,
                        onSaveClick = ::toggleSaved,
                        onRetry = { retryDictionaryLookup(it) },
                    )
                    card.setDictionaryStatus(getString(R.string.vocabulary_dictionary_loading))
                    cards[word.id] = card
                    content.addView(card.view, cardParams(card.view.context))
                }
                if (words.isEmpty()) {
                    addMessage(R.string.vocabulary_load_failed)
                    return@launch
                }
                dictionaryRepository = app.awaitDictionaryRepository()
                words.forEach { requestDictionaryLookup(it.word, forceRefresh = false) }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                showLoadError(R.string.vocabulary_load_failed) { loadToday() }
            }
        }
    }

    private fun requestDictionaryLookup(word: String, forceRefresh: Boolean) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val repository = dictionaryRepository
                    ?: (requireContext().applicationContext as DailyFocusApplication)
                        .awaitDictionaryRepository()
                dictionaryRepository = repository
                repository.getDictionaryData(word, forceRefresh).collect { state ->
                    val card = cards.values.firstOrNull { it.wordName == word } ?: return@collect
                    when (state) {
                        DictionaryDataState.Loading ->
                            card.setDictionaryStatus(getString(R.string.vocabulary_dictionary_loading))
                        is DictionaryDataState.Fetching -> {
                            state.cached?.let(card::bind)
                            card.setDictionaryStatus(getString(R.string.vocabulary_dictionary_loading))
                        }
                        is DictionaryDataState.Available -> {
                            card.bind(state.word)
                            card.setDictionaryStatus(null)
                        }
                        is DictionaryDataState.Unavailable -> {
                            state.cached?.let(card::bind)
                            card.setDictionaryStatus(
                                dictionaryFailureMessage(state.reason),
                                retryable = state.retryable,
                            )
                        }
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                cards.values.firstOrNull { it.wordName == word }?.setDictionaryStatus(
                    getString(R.string.vocabulary_dictionary_error),
                    retryable = true,
                )
            }
        }
    }

    private fun retryDictionaryLookup(word: String) {
        requestDictionaryLookup(word, forceRefresh = true)
    }

    private fun toggleSaved(wordId: Long) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val repository = vocabularyRepository ?: return@launch
                val currentlySaved = repository.isWordSaved(wordId)
                if (currentlySaved) repository.removeSavedWord(wordId) else repository.saveWord(wordId)
                cards[wordId]?.setSaved(!currentlySaved)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Toast.makeText(requireContext(), R.string.vocabulary_save_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroyView() {
        cards.clear()
        super.onDestroyView()
    }

}

class VocabularySavedFragment : VocabularyContentFragment() {
    private var repository: VocabularyRepository? = null

    override fun refreshVocabularyContent() = loadSavedWords()

    private fun loadSavedWords() {
        content.removeAllViews()
        addMessage(R.string.vocabulary_loading)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val database = (requireContext().applicationContext as DailyFocusApplication).awaitRoomDatabase()
                val vocabularyRepository = VocabularyRepository(database)
                repository = vocabularyRepository
                val words = vocabularyRepository.getSavedWords()
                content.removeAllViews()
                if (words.isEmpty()) {
                    addMessage(R.string.vocabulary_empty_saved)
                    return@launch
                }
                words.forEach { word ->
                    val card = createWordCard(
                        word = word,
                        saved = true,
                        onSaveClick = { removeSavedWord(it) },
                        onRetry = {},
                    )
                    content.addView(card.view, cardParams(card.view.context))
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                showLoadError(R.string.vocabulary_load_failed) { loadSavedWords() }
            }
        }
    }

    private fun removeSavedWord(wordId: Long) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                repository?.removeSavedWord(wordId)
                loadSavedWords()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Toast.makeText(requireContext(), R.string.vocabulary_save_failed, Toast.LENGTH_LONG).show()
            }
        }
    }
}

class VocabularyHistoryFragment : VocabularyContentFragment() {
    private var repository: VocabularyRepository? = null

    override fun refreshVocabularyContent() = loadHistory()

    private fun loadHistory() {
        content.removeAllViews()
        addMessage(R.string.vocabulary_loading)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val database = (requireContext().applicationContext as DailyFocusApplication).awaitRoomDatabase()
                val vocabularyRepository = VocabularyRepository(database)
                repository = vocabularyRepository
                val history = vocabularyRepository.getVocabularyHistory()
                val savedIds = vocabularyRepository.getSavedWords().mapTo(HashSet()) { it.id }
                content.removeAllViews()
                if (history.isEmpty()) {
                    addMessage(R.string.vocabulary_empty_history)
                    return@launch
                }
                history.forEach { day ->
                    content.addView(sectionTitle(formatHistoryDate(day)))
                    day.words.forEach { word ->
                        val card = createWordCard(
                            word = word,
                            saved = word.id in savedIds,
                            onSaveClick = ::toggleSaved,
                            onRetry = {},
                        )
                        content.addView(card.view, cardParams(card.view.context))
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                showLoadError(R.string.vocabulary_load_failed) { loadHistory() }
            }
        }
    }

    private fun formatHistoryDate(day: VocabularyHistoryDayModel): String =
        day.date.format(DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.getDefault()))

    private fun toggleSaved(wordId: Long) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val vocabularyRepository = repository ?: return@launch
                if (vocabularyRepository.isWordSaved(wordId)) {
                    vocabularyRepository.removeSavedWord(wordId)
                } else {
                    vocabularyRepository.saveWord(wordId)
                }
                loadHistory()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Toast.makeText(requireContext(), R.string.vocabulary_save_failed, Toast.LENGTH_LONG).show()
            }
        }
    }
}

class VocabularyTestFragment : VocabularyContentFragment() {
    private var vocabularyRepository: VocabularyRepository? = null
    private var analyticsRepository: AnalyticsRepository? = null
    private var savedWords: List<VocabularyWordModel> = emptyList()
    private var questions: List<VocabularyQuizQuestion> = emptyList()
    private var questionIndex = 0
    private var correctAnswers = 0
    private var testInProgress = false
    private var resultRecorded = false

    override fun refreshVocabularyContent() {
        if (testInProgress) renderQuestion() else loadTestOverview()
    }

    private fun loadTestOverview() {
        content.removeAllViews()
        addMessage(R.string.vocabulary_loading)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val database = (requireContext().applicationContext as DailyFocusApplication).awaitRoomDatabase()
                vocabularyRepository = VocabularyRepository(database)
                analyticsRepository = AnalyticsRepository(database)
                savedWords = vocabularyRepository?.getSavedWords().orEmpty()
                val results = analyticsRepository?.getVocabularyTestResults().orEmpty()
                renderTestOverview(results)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                showLoadError(R.string.vocabulary_load_failed) { loadTestOverview() }
            }
        }
    }

    private fun renderTestOverview(results: List<VocabularyTestResultModel>) {
        content.removeAllViews()
        content.addView(message(getString(R.string.vocabulary_test_saved_count, savedWords.size)))
        if (savedWords.isEmpty()) {
            content.addView(message(getString(R.string.vocabulary_test_empty_saved)))
        }
        content.addView(Button(requireContext()).apply {
            setText(R.string.vocabulary_test_start)
            isEnabled = savedWords.isNotEmpty()
            setOnClickListener { startTest() }
        }, cardParams(requireContext()))

        content.addView(sectionTitle(getString(R.string.vocabulary_test_previous)))
        if (results.isEmpty()) {
            content.addView(message(getString(R.string.vocabulary_test_no_previous)))
        } else {
            results.forEach { result ->
                val date = result.testDate.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault()))
                content.addView(
                    message(
                        getString(
                            R.string.vocabulary_test_result_item,
                            date,
                            result.correctAnswers,
                            result.questionCount,
                            result.score,
                        ),
                    ),
                )
            }
        }
    }

    private fun startTest() {
        questions = VocabularyQuizBuilder.buildQuestions(savedWords)
        if (questions.isEmpty()) {
            content.removeAllViews()
            content.addView(message(getString(R.string.vocabulary_test_no_questions)))
            content.addView(Button(requireContext()).apply {
                setText(R.string.vocabulary_test_start)
                setOnClickListener { loadTestOverview() }
            }, cardParams(requireContext()))
            return
        }
        questionIndex = 0
        correctAnswers = 0
        testInProgress = true
        resultRecorded = false
        renderQuestion()
    }

    private fun renderQuestion() {
        content.removeAllViews()
        val question = questions[questionIndex]
        content.addView(
            sectionTitle(
                getString(
                    R.string.vocabulary_test_question_counter,
                    questionIndex + 1,
                    questions.size,
                ),
            ),
        )
        content.addView(message(question.prompt))

        val radioGroup = if (question.options.isNotEmpty()) {
            RadioGroup(requireContext()).apply {
                orientation = RadioGroup.VERTICAL
                question.options.forEach { option ->
                    addView(RadioButton(requireContext()).apply {
                        id = View.generateViewId()
                        text = option
                        tag = option
                        setTextColor(context.getColor(R.color.text_primary))
                    })
                }
            }.also { content.addView(it) }
        } else {
            null
        }
        val typedAnswer = if (question.options.isEmpty()) {
            EditText(requireContext()).apply {
                hint = getString(R.string.vocabulary_test_enter_word)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                content.addView(this)
            }
        } else {
            null
        }
        val feedback = message("")
        content.addView(feedback)
        val checkButton = Button(requireContext()).apply {
            setText(R.string.vocabulary_test_check_answer)
        }
        content.addView(checkButton, cardParams(requireContext()))
        val nextButton = Button(requireContext()).apply {
            setText(R.string.vocabulary_test_next_question)
            visibility = View.GONE
        }
        content.addView(nextButton, cardParams(requireContext()))

        var answered = false
        checkButton.setOnClickListener {
            val answer = radioGroup?.let { group ->
                group.findViewById<RadioButton>(group.checkedRadioButtonId)?.tag as? String
            }
                ?: typedAnswer?.text?.toString()?.trim().orEmpty()
            if (answer.isBlank()) {
                feedback.text = getString(R.string.vocabulary_test_choose_answer)
                return@setOnClickListener
            }
            answered = true
            val correct = answer.equals(question.answer, ignoreCase = true)
            if (correct) correctAnswers++
            feedback.text = if (correct) {
                getString(R.string.vocabulary_test_correct)
            } else {
                getString(R.string.vocabulary_test_incorrect, question.answer)
            }
            checkButton.visibility = View.GONE
            nextButton.visibility = View.VISIBLE
            radioGroup?.let { group ->
                for (index in 0 until group.childCount) group.getChildAt(index).isEnabled = false
            }
            typedAnswer?.isEnabled = false
        }
        nextButton.setOnClickListener {
            if (!answered) return@setOnClickListener
            if (questionIndex + 1 < questions.size) {
                questionIndex++
                renderQuestion()
            } else {
                finishTest()
            }
        }
    }

    private fun finishTest() {
        testInProgress = false
        val total = questions.size
        val incorrect = total - correctAnswers
        val score = (correctAnswers * 100) / total
        content.removeAllViews()
        content.addView(
            message(
                getString(
                    R.string.vocabulary_test_summary,
                    correctAnswers,
                    incorrect,
                    score,
                ),
            ),
        )
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (!resultRecorded) {
                    analyticsRepository?.recordVocabularyTest(
                        testDate = LocalDate.now(),
                        questionCount = total,
                        correctAnswers = correctAnswers,
                        incorrectAnswers = incorrect,
                    ) ?: error("The vocabulary test repository is not available.")
                    resultRecorded = true
                }
                val results = analyticsRepository?.getVocabularyTestResults().orEmpty()
                content.addView(sectionTitle(getString(R.string.vocabulary_test_previous)))
                renderPreviousResults(results)
                content.addView(Button(requireContext()).apply {
                    setText(R.string.vocabulary_test_start)
                    setOnClickListener { loadTestOverview() }
                }, cardParams(requireContext()))
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Toast.makeText(requireContext(), R.string.vocabulary_load_failed, Toast.LENGTH_LONG).show()
                content.addView(message(getString(R.string.vocabulary_load_failed)))
                content.addView(Button(requireContext()).apply {
                    setText(R.string.vocabulary_retry)
                    setOnClickListener { finishTest() }
                }, cardParams(requireContext()))
            }
        }
    }

    private fun renderPreviousResults(results: List<VocabularyTestResultModel>) {
        if (results.isEmpty()) {
            content.addView(message(getString(R.string.vocabulary_test_no_previous)))
            return
        }
        results.forEach { result ->
            val date = result.testDate.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault()))
            content.addView(
                message(
                    getString(
                        R.string.vocabulary_test_result_item,
                        date,
                        result.correctAnswers,
                        result.questionCount,
                        result.score,
                    ),
                ),
            )
        }
    }
}

abstract class VocabularyContentFragment : Fragment(R.layout.fragment_vocabulary_content) {
    protected lateinit var content: LinearLayout
    private var audioPlayer: VocabularyAudioPlayer? = null
    private var refreshPending = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        content = view.findViewById(R.id.vocabularyContent)
        audioPlayer = VocabularyAudioPlayer(requireContext())
        if (refreshPending) {
            refreshPending = false
            refreshVocabularyContent()
        }
    }

    fun onVocabularyTabSelected() {
        if (!::content.isInitialized) {
            refreshPending = true
            return
        }
        refreshVocabularyContent()
    }

    protected open fun refreshVocabularyContent() = Unit

    internal fun createWordCard(
        word: VocabularyWordModel,
        saved: Boolean,
        onSaveClick: (Long) -> Unit,
        onRetry: (String) -> Unit,
    ) = VocabularyWordCard(
        context = requireContext(),
        word = word,
        saved = saved,
        onSaveClick = onSaveClick,
        onRetryClick = onRetry,
        onPlayAudio = { audioPlayer?.play(it) },
    )

    protected fun addMessage(textId: Int) {
        content.addView(message(getString(textId)))
    }

    protected fun showLoadError(textId: Int, retry: () -> Unit) {
        content.removeAllViews()
        addMessage(textId)
        content.addView(Button(requireContext()).apply {
            setText(R.string.vocabulary_retry)
            setOnClickListener {
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        (requireContext().applicationContext as DailyFocusApplication)
                            .retryInitialMigration()
                        retry()
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (exception: Exception) {
                        showLoadError(textId, retry)
                    }
                }
            }
        }, cardParams(requireContext()))
    }

    protected fun message(text: String) = TextView(requireContext()).apply {
        this.text = text
        setTextColor(requireContext().getColor(R.color.text_secondary))
        textSize = 15f
        setPadding(requireContext().dp(4), requireContext().dp(8), requireContext().dp(4), requireContext().dp(8))
    }

    protected fun sectionTitle(text: String) = TextView(requireContext()).apply {
        this.text = text
        setTextColor(requireContext().getColor(R.color.text_primary))
        textSize = 18f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, requireContext().dp(12), 0, requireContext().dp(8))
    }

    protected fun cardParams(context: android.content.Context) =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            bottomMargin = context.dp(12)
        }

    protected fun dictionaryFailureMessage(reason: DictionaryApiFailure): String =
        getString(
            when (reason) {
                DictionaryApiFailure.NOT_FOUND -> R.string.vocabulary_dictionary_not_found
                DictionaryApiFailure.OFFLINE -> R.string.vocabulary_dictionary_unavailable
                DictionaryApiFailure.TIMEOUT,
                DictionaryApiFailure.RATE_LIMITED,
                DictionaryApiFailure.HTTP_ERROR,
                DictionaryApiFailure.INVALID_RESPONSE,
                -> R.string.vocabulary_dictionary_error
            },
        )

    override fun onDestroyView() {
        audioPlayer?.release()
        audioPlayer = null
        super.onDestroyView()
    }
}

private fun android.content.Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density).toInt()
