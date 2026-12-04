package com.personal.dailyfocus.curation

import android.content.Context
import com.personal.dailyfocus.repository.CuratedVocabularyCandidateModel
import com.personal.dailyfocus.repository.VocabularyRepository
import java.util.Locale
import kotlin.math.ln

data class CuratedPoolResult(
    val candidateCount: Int,
    val insertedCount: Int,
    val curationVersion: String,
)

class VocabularyCurationService(
    private val context: Context,
    private val vocabularyRepository: VocabularyRepository,
) {
    suspend fun preparePool(): CuratedPoolResult {
        if (vocabularyRepository.isCuratedPoolInitialized(CURATION_VERSION)) {
            return CuratedPoolResult(
                candidateCount = vocabularyRepository.getCuratedPool().size,
                insertedCount = 0,
                curationVersion = CURATION_VERSION,
            )
        }

        val alphabeticalWords = context.assets.open(ALPHA_ASSET).bufferedReader().useLines { it.toList() }
        val frequencyWords = context.assets.open(FREQUENCY_ASSET).bufferedReader().useLines {
            it.takeWhile(String::isNotBlank).toList()
        }
        val candidates = curateCandidates(alphabeticalWords, frequencyWords)
        val insertedCount = vocabularyRepository.storeCuratedPool(CURATION_VERSION, candidates)
        return CuratedPoolResult(candidates.size, insertedCount, CURATION_VERSION)
    }

    internal fun curateCandidates(
        alphabeticalWords: Iterable<String>,
        frequencyWords: Iterable<String>,
    ): List<CuratedVocabularyCandidateModel> {
        val rankedSource = frequencyWords.toList()
        val targetFrequencyRank = (rankedSource.size / 2).coerceAtLeast(1)
        val dictionaryWords = alphabeticalWords.asSequence()
            .map(::normalize)
            .filter(::isDictionaryCandidate)
            .toHashSet()
        val rankedWords = linkedMapOf<String, Int>()
        rankedSource.forEachIndexed { index, rawWord ->
            val word = normalize(rawWord)
            if (isDictionaryCandidate(word) && word !in rankedWords) {
                rankedWords[word] = index + 1
            }
        }

        val candidates = rankedWords.asSequence()
            .filter { (word, rank) ->
                word in dictionaryWords &&
                    rank in MIN_FREQUENCY_RANK..MAX_FREQUENCY_RANK &&
                    word !in COMMON_FUNCTION_WORDS &&
                    word !in COMMON_PROPER_NOUNS &&
                    SPECIALIST_SUFFIXES.none(word::endsWith)
            }
            .map { (word, rank) ->
                CuratedVocabularyCandidateModel(
                    word = word,
                    frequencyRank = rank,
                    practicalityScore = practicalityScore(word, rank, targetFrequencyRank),
                )
            }
            .sortedWith(
                compareByDescending<CuratedVocabularyCandidateModel> { it.practicalityScore }
                    .thenBy { it.frequencyRank }
                    .thenBy { it.word },
            )
            .toList()

        val familyRepresentatives = candidates
            .groupBy { wordFamily(it.word) }
            .values
            .map { family ->
                family.firstOrNull { it.word == wordFamily(it.word) } ?: family.first()
            }
        return familyRepresentatives.sortedWith(
            compareByDescending<CuratedVocabularyCandidateModel> { it.practicalityScore }
                .thenBy { it.frequencyRank }
                .thenBy { it.word },
        )
    }

    fun selectCandidates(
        rankedPool: List<CuratedVocabularyCandidateModel>,
        previouslyDisplayedWords: Set<String>,
        count: Int = WORDS_PER_DAY,
    ): List<CuratedVocabularyCandidateModel> {
        require(count > 0) { "Selection size must be positive." }
        val intermediatePool = rankedPool
            .filter { it.frequencyRank in MIN_FREQUENCY_RANK..MAX_FREQUENCY_RANK }
            .sortedWith(
                compareByDescending<CuratedVocabularyCandidateModel> { selectionScore(it) }
                    .thenBy { it.word },
            )
        val previousFamilies = previouslyDisplayedWords.mapTo(HashSet(), ::wordFamily)
        val fresh = selectDistinctFamilies(
            intermediatePool.filterNot { wordFamily(it.word) in previousFamilies },
            count,
        )
        if (fresh.size == count) return fresh

        val selected = fresh.toMutableList()
        val selectedFamilies = selected.mapTo(HashSet()) { wordFamily(it.word) }
        intermediatePool.asSequence()
            .filterNot { candidate -> selected.any { it.word.equals(candidate.word, ignoreCase = true) } }
            .filter { selectedFamilies.add(wordFamily(it.word)) }
            .take(count - selected.size)
            .forEach(selected::add)

        check(selected.size == count) {
            "The curated vocabulary pool does not contain $count distinct word families."
        }
        return selected
    }

    private fun selectionScore(candidate: CuratedVocabularyCandidateModel): Double =
        candidate.practicalityScore

    private fun selectDistinctFamilies(
        candidates: List<CuratedVocabularyCandidateModel>,
        count: Int,
    ): List<CuratedVocabularyCandidateModel> {
        val families = HashSet<String>()
        return candidates.filter { families.add(wordFamily(it.word)) }.take(count)
    }

    private fun practicalityScore(
        word: String,
        frequencyRank: Int,
        targetFrequencyRank: Int,
    ): Double {
        val frequencyScore = frequencyBandScore(frequencyRank, targetFrequencyRank)
        val lengthScore = when (word.length) {
            in 6..10 -> 8.0
            5, 11 -> 5.0
            else -> 1.0
        }
        val communicationSuffixBonus = if (PRACTICAL_SUFFIXES.any(word::endsWith)) 3.0 else 0.0
        val conversationLengthPenalty = if (word.length > 12) 5.0 else 0.0
        return frequencyScore + lengthScore + communicationSuffixBonus - conversationLengthPenalty
    }

    private fun frequencyBandScore(frequencyRank: Int, targetFrequencyRank: Int): Double {
        val rankDistance = kotlin.math.abs(
            ln(frequencyRank.toDouble()) - ln(targetFrequencyRank.toDouble()),
        )
        return 100.0 - 25.0 * rankDistance / ln(MAX_FREQUENCY_RANK.toDouble())
    }

    private fun isDictionaryCandidate(word: String): Boolean =
        word.length in MIN_WORD_LENGTH..MAX_WORD_LENGTH && word.all { it in 'a'..'z' }

    private fun normalize(word: String): String = word.trim().lowercase(Locale.ROOT)

    private fun wordFamily(rawWord: String): String {
        val word = normalize(rawWord)
        return when {
            word.length > 6 && word.endsWith("ies") -> word.dropLast(3) + "y"
            word.length > 6 && word.endsWith("ing") -> {
                val stem = word.dropLast(3)
                if (stem.length > 2 && stem.last() == stem[stem.lastIndex - 1]) stem.dropLast(1) else stem
            }
            word.length > 5 && word.endsWith("ed") -> word.dropLast(2).removeSuffix("i") + "y"
            word.length > 6 && word.endsWith("ly") -> word.dropLast(2)
            word.length > 7 && word.endsWith("ness") -> word.dropLast(4)
            word.length > 7 && word.endsWith("ment") -> word.dropLast(4)
            word.length > 6 && word.endsWith("tion") -> word.dropLast(3)
            word.length > 6 && word.endsWith("able") -> word.dropLast(4)
            word.length > 6 && word.endsWith("ible") -> word.dropLast(4)
            word.length > 6 && word.endsWith("ful") -> word.dropLast(3)
            word.length > 6 && word.endsWith("less") -> word.dropLast(4)
            word.length > 5 && word.endsWith("es") -> word.dropLast(2)
            word.length > 4 && word.endsWith("s") -> word.dropLast(1)
            else -> word
        }
    }

    private companion object {
        const val ALPHA_ASSET = "alpha.txt"
        const val FREQUENCY_ASSET = "english_frequency_ranked.txt"
        const val CURATION_VERSION = "curated_vocabulary_google_frequency_v5"
        const val MIN_WORD_LENGTH = 5
        const val MAX_WORD_LENGTH = 14
        const val MIN_FREQUENCY_RANK = 1
        const val MAX_FREQUENCY_RANK = 10_000
        const val WORDS_PER_DAY = 3

        val COMMON_FUNCTION_WORDS = setOf(
            "about", "after", "again", "against", "among", "because", "before", "being",
            "below", "between", "could", "during", "every", "having", "however", "itself",
            "might", "other", "shall", "should", "their", "there", "these", "those",
            "through", "under", "until", "where", "which", "while", "would",
        )

        val COMMON_PROPER_NOUNS = setOf(
            "america", "american", "australia", "australian", "california", "canada",
            "canadian", "china", "chinese", "christian", "england", "english", "europe",
            "european", "facebook", "france", "french", "germany", "german", "google",
            "india", "indian", "israel", "israeli", "japanese", "japan", "london",
            "microsoft", "michael", "paris", "russian", "scotland", "twitter",
            "washington",
        )

        val SPECIALIST_SUFFIXES = listOf(
            "aceae", "ectomy", "itis", "ologist", "ology", "osis", "phyte", "scopic",
        )

        val PRACTICAL_SUFFIXES = listOf(
            "able", "ation", "ful", "ity", "ive", "ment", "ness", "ship", "tion",
        )
    }
}
