package com.personal.dailyfocus.repository

import java.util.Locale

object VocabularyDefinitionSelector {
    fun select(
        word: String,
        definitions: List<VocabularyDefinitionModel>,
    ): VocabularyDefinitionModel? {
        val normalizedWord = word.trim().lowercase(Locale.ROOT)
        if (normalizedWord.isEmpty()) return definitions.firstOrNull { it.definition.isNotBlank() }

        return definitions.asSequence()
            .filter { it.definition.isNotBlank() }
            .maxWithOrNull(
                compareBy<VocabularyDefinitionModel> { score(it, normalizedWord) }
                    .thenByDescending { it.definition.lowercase(Locale.ROOT) },
            )
    }

    private fun score(
        definition: VocabularyDefinitionModel,
        normalizedWord: String,
    ): Int {
        val tokens = WORD_TOKEN.findAll(definition.definition.lowercase(Locale.ROOT))
            .map { it.value }
            .toList()
        var score = tokens.size.coerceAtMost(MAX_DEFINITION_LENGTH_SCORE)
        if (tokens.size < MIN_USEFUL_DEFINITION_LENGTH) score -= SHORT_DEFINITION_PENALTY
        if (normalizedWord in tokens) score -= SELF_REFERENCE_PENALTY
        if (VAGUE_PREFIXES.any { prefix -> definition.definition.trim().startsWith(prefix, ignoreCase = true) }) {
            score -= VAGUE_DEFINITION_PENALTY
        }
        if (!definition.example.isNullOrBlank()) score += EXAMPLE_BONUS
        return score
    }

    private const val MIN_USEFUL_DEFINITION_LENGTH = 3
    private const val MAX_DEFINITION_LENGTH_SCORE = 12
    private const val SHORT_DEFINITION_PENALTY = 8
    private const val SELF_REFERENCE_PENALTY = 100
    private const val VAGUE_DEFINITION_PENALTY = 12
    private const val EXAMPLE_BONUS = 4
    private val WORD_TOKEN = Regex("[\\p{L}\\p{N}]+")
    private val VAGUE_PREFIXES = listOf(
        "something that is ",
        "a thing that is ",
        "a kind of ",
        "a type of ",
    )
}
