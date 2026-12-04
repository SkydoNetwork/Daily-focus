package com.personal.dailyfocus

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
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
    private val onLearnMoreClick: (String) -> Unit,
    private val onPlayAudio: (String, (Boolean) -> Unit) -> Unit,
) {
    val view = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.rounded_card)
        clipToOutline = true
    }

    private val detailsSurface = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(context.getColor(R.color.panel))
        setPadding(context.dp(18), context.dp(12), context.dp(18), context.dp(16))
    }

    private val wordTitle = TextView(context).apply {
        setTextColor(context.getColor(R.color.vocabulary_header_text))
        textSize = 22f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    private val saveButton = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(context.dp(40), context.dp(40))
        val selectableBackground = TypedValue()
        context.theme.resolveAttribute(
            android.R.attr.selectableItemBackgroundBorderless,
            selectableBackground,
            true,
        )
        setBackgroundResource(selectableBackground.resourceId)
        setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
        setOnClickListener { onSaveClick(currentWord.id) }
    }
    private val audioButton = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(context.dp(36), context.dp(36))
        val selectableBackground = TypedValue()
        context.theme.resolveAttribute(
            android.R.attr.selectableItemBackgroundBorderless,
            selectableBackground,
            true,
        )
        setBackgroundResource(selectableBackground.resourceId)
        setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
        imageTintList = android.content.res.ColorStateList.valueOf(
            context.getColor(R.color.accent),
        )
        visibility = View.GONE
    }
    private val metadata = TextView(context).apply {
        setTextColor(context.getColor(R.color.text_secondary))
        textSize = 14f
    }
    private val metadataRow = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        orientation = LinearLayout.HORIZONTAL
    }
    private val metadataDivider = View(context).apply {
        setBackgroundColor(context.getColor(R.color.divider))
    }
    private val definitionHeader = TextView(context).apply {
        setText(R.string.vocabulary_definitions)
        setTextColor(context.getColor(R.color.text_primary))
        textSize = 16f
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
    private val detailsLabel = TextView(context).apply {
        setText(R.string.vocabulary_word_details)
        setTextColor(context.getColor(R.color.text_primary))
        textSize = 14f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    private val detailsIcon = ImageView(context).apply {
        setImageResource(R.drawable.ic_book_open)
        imageTintList = android.content.res.ColorStateList.valueOf(
            context.getColor(R.color.accent),
        )
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val detailsChevron = ImageView(context).apply {
        setImageResource(R.drawable.ic_expand_more)
        imageTintList = android.content.res.ColorStateList.valueOf(
            context.getColor(R.color.text_secondary),
        )
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val detailsRow = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        orientation = LinearLayout.HORIZONTAL
        isClickable = true
        isFocusable = true
        setPadding(context.dp(4), context.dp(10), context.dp(4), context.dp(10))
        val selectableBackground = TypedValue()
        context.theme.resolveAttribute(
            android.R.attr.selectableItemBackground,
            selectableBackground,
            true,
        )
        setBackgroundResource(selectableBackground.resourceId)
        setOnClickListener {
            isDetailsExpanded = !isDetailsExpanded
            TransitionManager.beginDelayedTransition(view, AutoTransition().apply { duration = 180 })
            additionalDetails.visibility = if (isDetailsExpanded) View.VISIBLE else View.GONE
            detailsChevron.animate()
                .rotation(if (isDetailsExpanded) 180f else 0f)
                .setDuration(180)
                .start()
            contentDescription = view.context.getString(
                if (isDetailsExpanded) R.string.vocabulary_collapse_details
                else R.string.vocabulary_expand_details,
            )
        }
    }
    private val learnMoreIcon = ImageView(context).apply {
        setImageResource(R.drawable.ic_open_in_new)
        imageTintList = android.content.res.ColorStateList.valueOf(
            context.getColor(R.color.accent),
        )
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val learnMoreLabel = TextView(context).apply {
        setText(R.string.vocabulary_learn_more)
        setTextColor(context.getColor(R.color.accent))
        textSize = 14f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        isClickable = false
    }
    private val learnMoreAction = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        orientation = LinearLayout.HORIZONTAL
        isClickable = true
        isFocusable = true
        setPadding(context.dp(4), context.dp(10), context.dp(4), context.dp(6))
        val selectableBackground = TypedValue()
        context.theme.resolveAttribute(
            android.R.attr.selectableItemBackground,
            selectableBackground,
            true,
        )
        setBackgroundResource(selectableBackground.resourceId)
        contentDescription = context.getString(R.string.vocabulary_learn_more)
        setOnClickListener { onLearnMoreClick(currentWord.word) }
    }
    private val additionalDetails = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
    }

    private var currentWord = word
    private var isDetailsExpanded = false
    val wordName: String
        get() = currentWord.word

    init {
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
            setBackgroundResource(R.drawable.vocabulary_word_header)
            setPadding(context.dp(18), context.dp(8), context.dp(12), context.dp(8))
        }
        header.addView(
            wordTitle,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        header.addView(saveButton)
        view.addView(header)
        metadataRow.addView(
            metadata,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        metadataRow.addView(audioButton)
        detailsSurface.addView(metadataRow, spacedParams(context, top = 2))
        detailsSurface.addView(metadataDivider, spacedParams(context, top = 10).apply {
            height = context.dp(1)
        })
        detailsSurface.addView(definitionHeader, spacedParams(context, top = 12))
        detailsSurface.addView(definitions, spacedParams(context, top = 3))
        detailsSurface.addView(dictionaryStatus, spacedParams(context, top = 7))
        detailsSurface.addView(retryButton, spacedParams(context, top = 2))
        detailsRow.addView(detailsIcon, LinearLayout.LayoutParams(context.dp(20), context.dp(20)))
        detailsRow.addView(
            detailsLabel,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = context.dp(10)
            },
        )
        detailsRow.addView(detailsChevron, LinearLayout.LayoutParams(context.dp(24), context.dp(24)))
        detailsSurface.addView(detailsRow, spacedParams(context, top = 8))
        additionalDetails.setPadding(context.dp(4), 0, context.dp(4), context.dp(4))
        detailsSurface.addView(additionalDetails)
        learnMoreAction.addView(learnMoreIcon, LinearLayout.LayoutParams(context.dp(18), context.dp(18)))
        learnMoreAction.addView(
            learnMoreLabel,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                leftMargin = context.dp(8)
            },
        )
        detailsSurface.addView(learnMoreAction, spacedParams(context, top = 2))
        view.addView(detailsSurface)
        bind(word)
        updateSaved(saved)
    }

    fun bind(word: VocabularyWordModel) {
        currentWord = word
        wordTitle.text = word.word
        metadata.text = listOfNotNull(
            word.primaryDefinition?.partOfSpeech?.takeIf(String::isNotBlank)?.let {
                view.context.getString(R.string.vocabulary_part_of_speech_value, it)
            },
            word.pronunciation?.takeIf(String::isNotBlank)?.let {
                view.context.getString(R.string.vocabulary_pronunciation_value, it)
            },
        ).joinToString(" · ")
        metadata.visibility = if (metadata.text.isNullOrBlank() && word.audioUrl.isNullOrBlank()) {
            View.GONE
        } else {
            View.VISIBLE
        }
        renderDefinitions(word)
        renderAdditionalDetails(word)
        val audioUrl = word.audioUrl?.takeIf(String::isNotBlank)
        audioButton.visibility = if (audioUrl == null) View.GONE else View.VISIBLE
        metadataRow.visibility = if (metadata.visibility == View.VISIBLE || audioUrl != null) {
            View.VISIBLE
        } else {
            View.GONE
        }
        metadataDivider.visibility = metadataRow.visibility
        audioButton.setOnClickListener {
            audioUrl?.let { url -> onPlayAudio(url, ::setAudioPlaying) }
        }
        setAudioPlaying(false)
        setDictionaryStatus(null)
        val hasExamples = word.primaryDefinition?.example?.isNotBlank() == true
        val hasDetails = word.forms.isNotEmpty() || word.synonyms.isNotEmpty() ||
            word.antonyms.isNotEmpty() || hasExamples
        if (!hasDetails) isDetailsExpanded = false
        detailsRow.visibility = if (hasDetails) View.VISIBLE else View.GONE
        additionalDetails.visibility = if (hasDetails && isDetailsExpanded) View.VISIBLE else View.GONE
        detailsChevron.rotation = if (isDetailsExpanded) 180f else 0f
        detailsRow.contentDescription = view.context.getString(
            if (isDetailsExpanded) R.string.vocabulary_collapse_details
            else R.string.vocabulary_expand_details,
        )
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
        saveButton.setImageResource(
            if (saved) R.drawable.ic_bookmark else R.drawable.ic_bookmark_border,
        )
        saveButton.contentDescription = view.context.getString(
            if (saved) R.string.remove_saved_word else R.string.save_word,
        )
        saveButton.imageTintList = android.content.res.ColorStateList.valueOf(
            view.context.getColor(R.color.vocabulary_header_text),
        )
    }

    private fun setAudioPlaying(playing: Boolean) {
        audioButton.setImageResource(
            if (playing) R.drawable.ic_volume_up_active else R.drawable.ic_volume_up,
        )
        audioButton.contentDescription = view.context.getString(
            if (playing) R.string.vocabulary_pronunciation_playing else R.string.vocabulary_play_audio,
        )
        audioButton.imageTintList = android.content.res.ColorStateList.valueOf(
            view.context.getColor(R.color.accent),
        )
    }

    private fun renderDefinitions(word: VocabularyWordModel) {
        definitions.removeAllViews()
        if (word.dictionaryCacheStatus != "success" ||
            word.definitions.none { it.definition.isNotBlank() }
        ) {
            definitions.addView(body(view.context.getString(R.string.vocabulary_no_dictionary_data)))
            definitionHeader.visibility = View.GONE
            return
        }

        val primaryDefinition = word.primaryDefinition
        if (primaryDefinition == null) {
            definitionHeader.visibility = View.GONE
            return
        }
        definitionHeader.visibility = View.VISIBLE
        definitions.visibility = View.VISIBLE
        addDefinition(primaryDefinition.definition)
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
        word.primaryDefinition?.example?.takeIf(String::isNotBlank)?.let { sentence ->
            additionalDetails.addView(sectionTitle(R.string.vocabulary_examples))
            additionalDetails.addView(example(sentence))
        }
    }

    private fun addRelatedSection(container: LinearLayout, title: Int, words: List<String>) {
        if (words.isEmpty()) return
        container.addView(sectionTitle(title))
        container.addView(body(words.joinToString(", ")))
    }

    private fun addDefinition(definition: String) {
        if (definition.isBlank()) return
        definitions.addView(body(definition))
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
        textSize = 15f
        setLineSpacing(view.context.dp(2).toFloat(), 1f)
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
    private var playbackStateListener: ((Boolean) -> Unit)? = null

    fun play(url: String, onPlaybackStateChanged: (Boolean) -> Unit) {
        release()
        playbackStateListener = onPlaybackStateChanged
        try {
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                setDataSource(appContext, Uri.parse(url))
                setOnPreparedListener {
                    it.start()
                    playbackStateListener?.invoke(true)
                }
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
        val player = mediaPlayer
        if (player == null) {
            playbackStateListener?.invoke(false)
            playbackStateListener = null
        } else {
            release(player)
        }
    }

    private fun release(player: MediaPlayer) {
        player.setOnCompletionListener(null)
        player.setOnErrorListener(null)
        player.release()
        if (mediaPlayer === player) {
            mediaPlayer = null
            playbackStateListener?.invoke(false)
            playbackStateListener = null
        }
    }
}

private fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
