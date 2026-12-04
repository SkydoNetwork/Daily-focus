package com.personal.dailyfocus

import com.personal.dailyfocus.repository.VocabularyDefinitionModel
import com.personal.dailyfocus.repository.VocabularyDefinitionSelector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VocabularyDefinitionSelectorTest {
    @Test
    fun prefersMeaningfulDefinitionOverSelfReferentialDefinition() {
        val circular = VocabularyDefinitionModel(
            partOfSpeech = "noun",
            definition = "Something that is flexible.",
            example = "This is flexible.",
        )
        val meaningful = VocabularyDefinitionModel(
            partOfSpeech = "adjective",
            definition = "Capable of bending without breaking.",
            example = null,
        )

        assertEquals(
            meaningful,
            VocabularyDefinitionSelector.select("flexible", listOf(circular, meaningful)),
        )
    }

    @Test
    fun prefersAnExampleWhenDefinitionQualityIsOtherwiseComparable() {
        val withoutExample = VocabularyDefinitionModel(
            partOfSpeech = "adjective",
            definition = "Able to adjust plans for changing circumstances.",
            example = null,
        )
        val withExample = VocabularyDefinitionModel(
            partOfSpeech = "adjective",
            definition = "Able to adjust quickly to changing circumstances.",
            example = "She remained adaptable during the move.",
        )

        assertEquals(
            withExample,
            VocabularyDefinitionSelector.select("adaptable", listOf(withoutExample, withExample)),
        )
    }

    @Test
    fun doesNotBorrowAnExampleFromAnotherDefinition() {
        val usefulWithoutExample = VocabularyDefinitionModel(
            partOfSpeech = "adjective",
            definition = "Firmly loyal or constant; unswerving.",
            example = null,
        )
        val circularWithExample = VocabularyDefinitionModel(
            partOfSpeech = "adjective",
            definition = "Something that is steadfast.",
            example = "The example belongs only to the circular sense.",
        )

        val selected = VocabularyDefinitionSelector.select(
            "steadfast",
            listOf(circularWithExample, usefulWithoutExample),
        )

        assertEquals(usefulWithoutExample, selected)
        assertNull(selected?.example)
    }
}
