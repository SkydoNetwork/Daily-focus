package com.personal.dailyfocus.vocabulary

import com.personal.dailyfocus.repository.VocabularyWordModel
import java.util.Locale

enum class VocabularyQuestionType {
    DEFINITION,
    MEANING,
    EXAMPLE,
    SYNONYM,
    ANTONYM,
}

data class VocabularyQuizQuestion(
    val type: VocabularyQuestionType,
    val prompt: String,
    val answer: String,
    val options: List<String>,
)

object VocabularyQuizBuilder {
    fun buildQuestions(
        savedWords: List<VocabularyWordModel>,
        maximumQuestions: Int = 10,
    ): List<VocabularyQuizQuestion> {
        require(maximumQuestions > 0) { "A vocabulary test must allow at least one question." }
        val words = savedWords.distinctBy { it.word.normalizedWord() }
        if (words.isEmpty()) return emptyList()

        val questions = mutableListOf<VocabularyQuizQuestion>()
        val savedDefinitions = words.mapNotNull { storedDefinition(it) }.distinct()
        words.forEach { word ->
            val definition = storedDefinition(word)
            if (definition != null) {
                questions += VocabularyQuizQuestion(
                    type = VocabularyQuestionType.DEFINITION,
                    prompt = "Which saved word matches this definition?\n$definition",
                    answer = word.word,
                    options = answerOptions(words, word.word),
                )
                if (savedDefinitions.size >= MINIMUM_CHOICES) {
                    questions += VocabularyQuizQuestion(
                        type = VocabularyQuestionType.MEANING,
                        prompt = "Choose the stored meaning of “${word.word}”.",
                        answer = definition,
                        options = savedDefinitions
                            .filterNot { it == definition }
                            .shuffled()
                            .take(MAXIMUM_DISTRACTORS)
                            .plus(definition)
                            .shuffled(),
                    )
                }
            }

            val example = word.definitions.firstNotNullOfOrNull { item ->
                item.example?.takeIf(String::isNotBlank)
            } ?: word.example.takeIf(String::isNotBlank)
            if (example != null) {
                val target = Regex("\\b${Regex.escape(word.word)}\\b", RegexOption.IGNORE_CASE)
                if (target.containsMatchIn(example)) {
                    questions += VocabularyQuizQuestion(
                        type = VocabularyQuestionType.EXAMPLE,
                        prompt = "Choose the saved word that completes this example:\n${target.replace(example, "_____")}",
                        answer = word.word,
                        options = answerOptions(words, word.word),
                    )
                }
            }

            addRelatedWordQuestions(
                questions = questions,
                words = words,
                relatedWords = word.synonyms,
                type = VocabularyQuestionType.SYNONYM,
                questionText = "Which saved word is a synonym of “${word.word}”?",
            )
            addRelatedWordQuestions(
                questions = questions,
                words = words,
                relatedWords = word.antonyms,
                type = VocabularyQuestionType.ANTONYM,
                questionText = "Which saved word is an antonym of “${word.word}”?",
            )
        }

        return questions.shuffled().take(maximumQuestions)
    }

    private fun addRelatedWordQuestions(
        questions: MutableList<VocabularyQuizQuestion>,
        words: List<VocabularyWordModel>,
        relatedWords: List<String>,
        type: VocabularyQuestionType,
        questionText: String,
    ) {
        val savedWordNames = words.associateBy { it.word.normalizedWord() }
        val savedRelatedWord = relatedWords.firstNotNullOfOrNull { related ->
            savedWordNames[related.normalizedWord()]?.word
        } ?: return
        questions += VocabularyQuizQuestion(
            type = type,
            prompt = questionText,
            answer = savedRelatedWord,
            options = answerOptions(words, savedRelatedWord),
        )
    }

    private fun answerOptions(
        words: List<VocabularyWordModel>,
        answer: String,
    ): List<String> {
        if (words.size < MINIMUM_CHOICES) return emptyList()
        return (words.asSequence()
            .map { it.word }
            .filterNot { it.equals(answer, ignoreCase = true) }
            .shuffled()
            .take(MAXIMUM_DISTRACTORS)
            .toList() + answer)
            .distinctBy { it.normalizedWord() }
            .shuffled()
    }

    private fun storedDefinition(word: VocabularyWordModel): String? =
        word.definitions.firstOrNull { it.definition.isNotBlank() }?.definition
            ?: word.meaning.takeIf(String::isNotBlank)

    private fun String.normalizedWord(): String = trim().uppercase(Locale.ROOT)

    private const val MINIMUM_CHOICES = 2
    private const val MAXIMUM_DISTRACTORS = 3
}
