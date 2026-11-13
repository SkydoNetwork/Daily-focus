package com.personal.dailyfocus

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.personal.dailyfocus.repository.VocabularyWordModel
import java.io.IOException

internal class VocabularyWordCard(
    context: Context,
    word: VocabularyWordModel,
    saved: Boolean,
    private val onSaveClick: (Long) -> Unit,
    private val onRetryClick: (String) -> Unit,
    private val onPlayAudio: (String) -> Unit,
) {
    val view = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.rounded_card)
        setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
    }

    private val wordTitle = TextView(context).apply {
        setTextColor(context.getColor(R.color.text_primary))
        textSize = 21f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    private val saveButton = Button(context).apply {
        textSize = 12f
        setOnClickListener { onSaveClick(currentWord.id) }
    }
    private val metadata = TextView(context).apply {
        setTextColor(context.getColor(R.color.text_secondary))
        textSize = 13f
    }
    private val definitionHeader = TextView(context).apply {
        setText(R.string.vocabulary_definitions)
        setTextColor(context.getColor(R.color.text_primary))
        textSize = 15f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    private val definitions = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, context.dp(8), 0, 0)
    }
    private val dictionaryStatus = TextView(context).apply {
        setTextColor(context.getColor(R.color.text_secondary))
        textSize = 13f
        visibility = View.GONE
    }
    private val retryButton = Button(context).apply {
        setText(R.string.vocabulary_retry)
        visibility = View.GONE
        setOnClickListener { onRetryClick(currentWord.word) }
    }
    private val audioButton = Button(context).apply {
        setText(R.string.vocabulary_play_audio)
        visibility = View.GONE
    }
    private val detailsButton = Button(context).apply {
        setText(R.string.vocabulary_expand_details)
        setOnClickListener {
            val expanded = additionalDetails.visibility != View.VISIBLE
            additionalDetails.visibility = if (expanded) View.VISIBLE else View.GONE
            setText(if (expanded) R.string.vocabulary_collapse_details else R.string.vocabulary_expand_details)
        }
    }
    private val additionalDetails = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
    }

    private var currentWord = word
    val wordName: String
        get() = currentWord.word

    init {
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }
        header.addView(
            wordTitle,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        header.addView(saveButton)
        view.addView(header)
        view.addView(metadata, spacedParams(context, top = 3))
        view.addView(definitionHeader, spacedParams(context, top = 6))
        view.addView(definitions, spacedParams(context, top = 2))
        view.addView(dictionaryStatus, spacedParams(context, top = 7))
        view.addView(retryButton, spacedParams(context, top = 2))
        view.addView(audioButton, spacedParams(context, top = 3))
        view.addView(detailsButton, spacedParams(context, top = 3))
        view.addView(additionalDetails, spacedParams(context, top = 5))
        bind(word)
        updateSaved(saved)
    }

    fun bind(word: VocabularyWordModel) {
        currentWord = word
        wordTitle.text = word.word
        metadata.text = listOfNotNull(
            word.pronunciation?.takeIf(String::isNotBlank)?.let {
                view.context.getString(R.string.vocabulary_pronunciation_value, it)
            },
            word.partOfSpeech?.takeIf(String::isNotBlank)?.let {
                view.context.getString(R.string.vocabulary_part_of_speech_value, it)
            },
        ).joinToString(" · ")
        metadata.visibility = if (metadata.text.isNullOrBlank()) View.GONE else View.VISIBLE
        renderDefinitions(word)
        renderAdditionalDetails(word)
        val audioUrl = word.audioUrl?.takeIf(String::isNotBlank)
        audioButton.visibility = if (audioUrl == null) View.GONE else View.VISIBLE
        audioButton.setOnClickListener { audioUrl?.let(onPlayAudio) }
        setDictionaryStatus(null)
        detailsButton.visibility =
            if (word.forms.isEmpty() && word.synonyms.isEmpty() && word.antonyms.isEmpty()) {
                View.GONE
            } else {
                View.VISIBLE
            }
    }

    fun setSaved(saved: Boolean) {
        updateSaved(saved)
    }

    fun setDictionaryStatus(message: String?, retryable: Boolean = false) {
        dictionaryStatus.text = message.orEmpty()
        dictionaryStatus.visibility = if (message.isNullOrBlank()) View.GONE else View.VISIBLE
        retryButton.visibility = if (retryable) View.VISIBLE else View.GONE
    }

    private fun updateSaved(saved: Boolean) {
        saveButton.setText(if (saved) R.string.remove_saved_word else R.string.save_word)
    }

    private fun renderDefinitions(word: VocabularyWordModel) {
        definitions.removeAllViews()
        if (word.definitions.isEmpty()) {
            if (word.meaning.isBlank()) {
                definitions.addView(body(view.context.getString(R.string.vocabulary_no_dictionary_data)))
            } else {
                addDefinition(definition = word.meaning, example = word.example)
            }
            return
        }

        word.definitions.forEachIndexed { index, definition ->
            if (definition.partOfSpeech?.isNotBlank() == true) {
                definitions.addView(label(definition.partOfSpeech))
            }
            addDefinition(
                definition = definition.definition,
                example = definition.example.orEmpty(),
                number = index + 1,
            )
        }
    }

    private fun renderAdditionalDetails(word: VocabularyWordModel) {
        additionalDetails.removeAllViews()
        if (word.forms.isNotEmpty()) {
            additionalDetails.addView(sectionTitle(R.string.vocabulary_forms))
            word.forms.forEach { form ->
                additionalDetails.addView(label("${form.formWord} · ${form.partOfSpeech}"))
                additionalDetails.addView(body(form.meaning))
                form.exampleSentence.takeIf(String::isNotBlank)?.let {
                    additionalDetails.addView(example(it))
                }
            }
        }
        addRelatedSection(additionalDetails, R.string.synonyms_title, word.synonyms)
        addRelatedSection(additionalDetails, R.string.antonyms_title, word.antonyms)
    }

    private fun addRelatedSection(container: LinearLayout, title: Int, words: List<String>) {
        if (words.isEmpty()) return
        container.addView(sectionTitle(title))
        container.addView(body(words.joinToString(", ")))
    }

    private fun addDefinition(
        definition: String,
        example: String,
        number: Int? = null,
    ) {
        if (definition.isBlank()) return
        definitions.addView(body(if (number == null) definition else "$number. $definition"))
        example.takeIf(String::isNotBlank)?.let { definitions.addView(example(it)) }
    }

    private fun sectionTitle(title: Int) = TextView(view.context).apply {
        setText(title)
        setTextColor(view.context.getColor(R.color.text_primary))
        textSize = 14f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, view.context.dp(8), 0, view.context.dp(2))
    }

    private fun label(text: String) = TextView(view.context).apply {
        this.text = text
        setTextColor(view.context.getColor(R.color.accent))
        textSize = 13f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, view.context.dp(4), 0, 0)
    }

    private fun body(text: String) = TextView(view.context).apply {
        this.text = text
        setTextColor(view.context.getColor(R.color.text_primary))
        textSize = 14f
        setPadding(0, view.context.dp(4), 0, 0)
    }

    private fun example(text: String) = TextView(view.context).apply {
        this.text = text
        setTextColor(view.context.getColor(R.color.text_secondary))
        textSize = 13f
        setTypeface(typeface, android.graphics.Typeface.ITALIC)
        setPadding(0, view.context.dp(3), 0, 0)
    }

    private fun spacedParams(context: Context, top: Int) =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = context.dp(top)
        }
}

internal class VocabularyAudioPlayer(context: Context) {
    private val appContext = context.applicationContext
    private var mediaPlayer: MediaPlayer? = null

    fun play(url: String) {
        release()
        try {
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                setDataSource(appContext, Uri.parse(url))
                setOnPreparedListener { it.start() }
                setOnCompletionListener { release(it) }
                setOnErrorListener { player, _, _ ->
                    release(player)
                    Toast.makeText(appContext, R.string.vocabulary_audio_error, Toast.LENGTH_LONG).show()
                    true
                }
                prepareAsync()
            }
        } catch (_: IOException) {
            release()
            Toast.makeText(appContext, R.string.vocabulary_audio_error, Toast.LENGTH_LONG).show()
        } catch (_: IllegalArgumentException) {
            release()
            Toast.makeText(appContext, R.string.vocabulary_audio_error, Toast.LENGTH_LONG).show()
        } catch (_: IllegalStateException) {
            release()
            Toast.makeText(appContext, R.string.vocabulary_audio_error, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            release()
            Toast.makeText(appContext, R.string.vocabulary_audio_error, Toast.LENGTH_LONG).show()
        }
    }

    fun release() {
        mediaPlayer?.let(::release)
    }

    private fun release(player: MediaPlayer) {
        player.setOnCompletionListener(null)
        player.setOnErrorListener(null)
        player.release()
        if (mediaPlayer === player) mediaPlayer = null
    }
}

private fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
