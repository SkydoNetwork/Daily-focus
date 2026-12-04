package com.personal.dailyfocus

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.LocalDate

data class VocabularyWord(
    val word: String,
    val meaning: String,
    val example: String,
)

data class VocabularyDay(
    val date: String,
    val words: List<VocabularyWord>,
)

class FocusRepository(
    context: Context,
    private val todayProvider: () -> LocalDate = { LocalDate.now() },
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val activityDescriptions = ActivityDescriptions(
        object : ActivityDescriptionStore {
            override fun read(key: String): String? = prefs.getString("priority_$key", null)

            override fun write(values: Map<String, String>): Boolean {
                val editor = prefs.edit()
                values.forEach { (key, value) ->
                    editor.putString("priority_$key", value)
                }
                return editor.commit()
            }
        },
    )
    fun getWord(word: String): VocabularyWord? =
        vocabulary.firstOrNull { it.word.equals(word, ignoreCase = true) }

    fun getSavedWords(): List<VocabularyWord> =
        prefs.getString(KEY_SAVED_WORDS, null)
            ?.let(VocabularyStorageCodec::decodeWords)
            .orEmpty()
            .sortedBy { it.word }

    fun isWordSaved(word: String): Boolean =
        getSavedWords().any { it.word.equals(word, ignoreCase = true) }

    fun setWordSaved(word: VocabularyWord, saved: Boolean): Boolean {
        val savedWords = getSavedWords().associateBy { it.word }.toMutableMap()
        if (saved) {
            savedWords[word.word] = word
        } else {
            savedWords.remove(word.word)
        }
        return prefs.edit()
            .putString(KEY_SAVED_WORDS, VocabularyStorageCodec.encodeWords(savedWords.values.toList()))
            .commit()
    }

    fun getVocabularyHistory(): List<VocabularyDay> {
        val history = prefs.getString(KEY_DAILY_HISTORY, null)
            ?.let(VocabularyStorageCodec::decodeHistory)
            .orEmpty()
            .toMutableMap()
        val currentDate = todayKey()
        val currentWords = prefs.getString(KEY_WORDS, null)
            ?.let(VocabularyStorageCodec::decodeWords)
            .orEmpty()
        if (currentWords.size == 3) {
            val storedDate = prefs.getString(KEY_WORDS_DATE, currentDate) ?: currentDate
            history[storedDate] = currentWords
        }
        return history.entries
            .sortedByDescending { it.key }
            .map { (date, words) -> VocabularyDay(date, words) }
    }

    fun getReviewWords(): List<VocabularyWord> {
        val unique = linkedMapOf<String, VocabularyWord>()
        getVocabularyHistory().forEach { day -> day.words.forEach { unique[it.word] = it } }
        getSavedWords().forEach { unique[it.word] = it }
        return unique.values.toList()
    }

    fun shouldOpenOnUnlockToday(): Boolean {
        return prefs.getString(KEY_LAST_SHOWN_DATE, null) != todayKey()
    }

    fun markTodayShown(): Boolean =
        prefs.edit().putString(KEY_LAST_SHOWN_DATE, todayKey()).commit()

    fun isScreenOnDisplayEnabled(): Boolean =
        prefs.getBoolean(KEY_SCREEN_ON_DISPLAY_ENABLED, false)

    fun setScreenOnDisplayEnabled(enabled: Boolean): Boolean =
        prefs.edit().putBoolean(KEY_SCREEN_ON_DISPLAY_ENABLED, enabled).commit()

    fun getProfileName(): String = prefs.getString(KEY_PROFILE_NAME, "").orEmpty()

    fun setProfileName(name: String): Boolean =
        prefs.edit().putString(KEY_PROFILE_NAME, name.trim()).commit()

    fun getProfileImagePath(): String? =
        prefs.getString(KEY_PROFILE_IMAGE_PATH, null)?.takeIf { it.isNotBlank() }

    fun setProfileImagePath(path: String?): Boolean =
        prefs.edit().putString(KEY_PROFILE_IMAGE_PATH, path).commit()

    fun hasProfile(): Boolean = getProfileName().isNotBlank()

    fun getPriorityDescription(key: String): String = activityDescriptions.get(key)

    fun savePriorityDescriptions(descriptions: Map<String, String>): Boolean =
        activityDescriptions.save(descriptions)

    private fun todayKey(): String = todayProvider().toString()

    companion object {
        const val PREFS_NAME = "daily_focus_prefs"
        const val KEY_WORDS = "daily_words"
        const val KEY_WORDS_DATE = "daily_words_date"
        const val KEY_LAST_SHOWN_DATE = "last_daily_display_date"
        const val KEY_SCREEN_ON_DISPLAY_ENABLED = "screen_on_display_enabled"
        const val KEY_DAILY_HISTORY = "daily_vocabulary_history"
        const val KEY_SAVED_WORDS = "saved_vocabulary_words"
        const val KEY_PROFILE_NAME = "profile_name"
        const val KEY_PROFILE_IMAGE_PATH = "profile_image_path"

        internal val vocabulary = listOf(
            "METICULOUS", "RESILIENT", "ARTICULATE", "PRAGMATIC", "CURIOUS", "VIGOROUS",
            "PERSUASIVE", "THOUGHTFUL", "CONCISE", "RESOURCEFUL", "ENTHUSIASTIC",
            "STEADFAST", "EMPATHETIC", "COHERENT", "INNOVATIVE", "CANDID", "BALANCED",
            "INSIGHTFUL", "FOCUSED", "ADAPTABLE", "DISCIPLINED", "REFLECTIVE", "VIVID",
            "PRECISION", "TACTFUL", "FLEXIBLE", "ELOQUENT", "PERSISTENT", "ADEPT",
            "STRATEGIC", "SINCERE", "EFFICIENT", "DYNAMIC", "CLARITY",
        ).map { word ->
            VocabularyWord(word, meaning = "", example = "")
        }
    }
}

private object VocabularyStorageCodec {
    fun encodeWords(words: List<VocabularyWord>): String = JSONArray().apply {
        words.forEach { word ->
            put(JSONObject().put("word", word.word).put("meaning", word.meaning).put("example", word.example))
        }
    }.toString()

    fun decodeWords(raw: String): List<VocabularyWord> = try {
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val word = item.optString("word").takeIf(String::isNotBlank) ?: return@mapNotNull null
            VocabularyWord(word, item.optString("meaning"), item.optString("example"))
        }
    } catch (exception: JSONException) {
        raw.split("||").mapNotNull { entry ->
            val parts = entry.split("::")
            if (parts.size == 3) VocabularyWord(parts[0], parts[1], parts[2]) else null
        }
    }

    fun encodeHistory(history: Map<String, List<VocabularyWord>>): String = JSONArray().apply {
        history.forEach { (date, words) ->
            put(JSONObject().put("date", date).put("words", JSONArray(encodeWords(words))))
        }
    }.toString()

    fun decodeHistory(raw: String?): Map<String, List<VocabularyWord>> {
        if (raw.isNullOrBlank()) return emptyMap()
        return try {
            val array = JSONArray(raw)
            buildMap {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val date = item.optString("date").takeIf(String::isNotBlank) ?: continue
                    val words = decodeWords(item.optJSONArray("words")?.toString().orEmpty())
                    if (words.isNotEmpty()) put(date, words)
                }
            }
        } catch (_: JSONException) {
            emptyMap()
        }
    }
}
