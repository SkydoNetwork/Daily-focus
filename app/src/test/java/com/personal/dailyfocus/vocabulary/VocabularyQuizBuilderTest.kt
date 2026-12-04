package com.personal.dailyfocus.vocabulary

import com.personal.dailyfocus.repository.VocabularyDefinitionModel
import com.personal.dailyfocus.repository.VocabularyWordModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VocabularyQuizBuilderTest {
    @Test
    fun questionsAndChoicesAreDerivedOnlyFromSavedWords() {
        val saved = listOf(
            word(
                "BRIGHT",
                meaning = "Giving out or reflecting much light.",
                example = "The bright room was easy to read in.",
                synonyms = listOf("luminous"),
            ),
            word(
                "LUMINOUS",
                meaning = "Full of or shedding light.",
                synonyms = listOf("bright"),
                antonyms = listOf("dull"),
            ),
            word("DULL", meaning = "Lacking brightness or interest."),
        )

        val questions = VocabularyQuizBuilder.buildQuestions(saved, maximumQuestions = 20)
        val savedNames = saved.map { it.word }.toSet()
        val savedMeanings = saved.map { it.meaning }.toSet()

        assertTrue(questions.isNotEmpty())
        assertTrue(
            questions.filter { it.type == VocabularyQuestionType.MEANING }
                .all { it.answer in savedMeanings && it.options.all(savedMeanings::contains) },
        )
        assertTrue(
            questions.filter { it.type != VocabularyQuestionType.MEANING }
                .all { it.answer in savedNames && it.options.all(savedNames::contains) },
        )
        assertTrue(questions.any { it.type == VocabularyQuestionType.MEANING })
        assertTrue(questions.any { it.type == VocabularyQuestionType.SYNONYM && it.answer == "BRIGHT" })
        assertTrue(questions.any { it.type == VocabularyQuestionType.ANTONYM && it.answer == "DULL" })
        assertTrue(questions.any { it.type == VocabularyQuestionType.EXAMPLE })
    }

    @Test
    fun exampleQuestionsUseStoredExamplesAndMissingExamplesAreNotInvented() {
        val withExample = word(
            "RESILIENT",
            meaning = "Able to recover quickly.",
            definitions = listOf(
                VocabularyDefinitionModel(
                    partOfSpeech = "adjective",
                    definition = "Able to recover quickly.",
                    example = "The resilient team recovered after the setback.",
                ),
            ),
        )
        val withoutExample = word("PATIENT", meaning = "Able to wait calmly.")

        val questions = VocabularyQuizBuilder.buildQuestions(
            listOf(withExample, withoutExample),
            maximumQuestions = 20,
        )
        val exampleQuestions = questions.filter { it.type == VocabularyQuestionType.EXAMPLE }

        assertEquals(1, exampleQuestions.size)
        assertTrue(exampleQuestions.single().prompt.contains("_____"))
        assertFalse(exampleQuestions.single().prompt.contains("resilient", ignoreCase = true))
    }

    @Test
    fun emptySavedListProducesNoQuestionsAndSingleWordUsesTypedAnswer() {
        assertTrue(VocabularyQuizBuilder.buildQuestions(emptyList()).isEmpty())

        val questions = VocabularyQuizBuilder.buildQuestions(
            listOf(word("FOCUS", meaning = "A center of attention.")),
            maximumQuestions = 10,
        )

        assertEquals(1, questions.size)
        assertEquals("FOCUS", questions.single().answer)
        assertTrue(questions.single().options.isEmpty())
    }

    @Test
    fun localUnverifiedDescriptionsDoNotCreateQuestions() {
        val localWord = word("LOCAL", meaning = "Bundled definition.", example = "Bundled example.")
            .copy(dictionaryCacheStatus = "none", definitions = emptyList())

        assertTrue(VocabularyQuizBuilder.buildQuestions(listOf(localWord)).isEmpty())
    }

    private fun word(
        word: String,
        meaning: String,
        example: String = "",
        synonyms: List<String> = emptyList(),
        antonyms: List<String> = emptyList(),
        definitions: List<VocabularyDefinitionModel> = emptyList(),
    ) = VocabularyWordModel(
        id = word.hashCode().toLong(),
        word = word,
        meaning = meaning,
        example = example,
        synonyms = synonyms,
        antonyms = antonyms,
        definitions = definitions.ifEmpty {
            listOfNotNull(
                meaning.takeIf(String::isNotBlank)?.let {
                    VocabularyDefinitionModel(
                        partOfSpeech = null,
                        definition = it,
                        example = example.takeIf(String::isNotBlank),
                    )
                },
            )
        },
        dictionaryCacheStatus = "success",
    )
}
