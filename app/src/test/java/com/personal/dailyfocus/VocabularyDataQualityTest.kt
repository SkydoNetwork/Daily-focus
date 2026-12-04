package com.personal.dailyfocus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VocabularyDataQualityTest {
    @Test
    fun curatedVocabularyKeepsWordSelectionWithoutBundledDefinitionsOrExamples() {
        val words = FocusRepository.vocabulary

        assertTrue(words.isNotEmpty())
        assertEquals(words.size, words.map { it.word }.distinct().size)
        assertTrue(words.all { it.meaning.isBlank() && it.example.isBlank() })
    }
}
