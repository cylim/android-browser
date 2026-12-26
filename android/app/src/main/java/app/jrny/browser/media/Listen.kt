package app.jrny.browser.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.jrny.browser.tab.Said
import java.text.BreakIterator
import java.util.Locale
import org.mozilla.geckoview.MediaSession.Feature

/**
 * Listen: Android's text-to-speech reads an article aloud, paragraph by paragraph, from Reader
 * view (SPEC, "Listen"). It plays through the media notification and the audio focus the page's
 * media has ([MediaPlayback]), as [media], whose [MediaControls] it is.
 *
 * The text goes to the device's text-to-speech app, another app, so Listen uses only a voice that
 * works without the internet ([offlineVoice]): a voice that needs the network would send the text
 * to a server. Without one, [state] is [State.NoVoice] and nothing is said.
 *
 * Android's speech has no pause, so Listen speaks one sentence at a time: Pause stops the sentence
 * and Play says it again from its start. Use it on the main thread.
 */
class Listen private constructor(
    /** The language the article is read in. */
    val language: Locale,
    /** What is said, in order: the title, then each paragraph, by the reader page's element id. */
    val paragraphs: List<Said>,
    rate: Int,
    /** Marks the paragraph being said on the reader page, by its id. */
    private val onMark: (String) -> Unit,
) : MediaControls {
    enum class State { Starting, Reading, NoVoice }

    var state by mutableStateOf(State.Starting)
        private set

    /** The paragraph being said, or to be said once Play is pressed. */
    var paragraph by mutableIntStateOf(0)
        private set

    /** The speed, in percent of the voice's usual. */
    var rate by mutableIntStateOf(rate)
        private set

    /** What the notification and the lock screen show and control. */
    val media = PageMedia(this).apply { features = Feature.PLAY or Feature.PAUSE or Feature.STOP or Feature.NEXT_TRACK or Feature.PREVIOUS_TRACK }

    /** [media] changed: it played, paused or ended. The Tab sets it. */
    var onChanged: () -> Unit = {}

    private val main = Handler(Looper.getMainLooper())
    private lateinit var speech: TextToSpeech
    private var sentence = 0
    private var sentences: List<String> = emptyList()

    /** Counts each start and stop, so the speech engine's word about an utterance before is ignored. */
    private var turn = 0
    private var ended = false

    /** True while another app holds the sound for a while: Listen plays on when it is given back. */
    private var pausedForFocus = false

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String) {}

        override fun onDone(utteranceId: String) {
            main.post { if (utteranceId == id()) advance() }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String) {
            main.post { if (utteranceId == id()) pause() }
        }
    }

    private fun start(context: Context, engine: String?) {
        speech = TextToSpeech(context.applicationContext, { status -> main.post { ready(status) } }, engine)
    }

    private fun ready(status: Int) {
        if (ended) return
        val voice = if (status == TextToSpeech.SUCCESS) offlineVoice(speech.voices.orEmpty(), speech.defaultVoice, language) else null
        if (voice == null) {
            state = State.NoVoice
            return
        }
        speech.voice = voice
        speech.setSpeechRate(rate / 100f)
        speech.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        speech.setOnUtteranceProgressListener(progress)
        state = State.Reading
        play()
    }

    private fun id() = "$turn:$paragraph:$sentence"

    private fun splitParagraph() {
        sentences = sentencesOf(paragraphs[paragraph].text, language, TextToSpeech.getMaxSpeechInputLength())
        sentence = 0
        onMark(paragraphs[paragraph].id)
    }

    private fun say() {
        turn++
        speech.speak(sentences[sentence], TextToSpeech.QUEUE_FLUSH, null, id())
    }

    /** The sentence was said: the next one, the next paragraph's first, or the end. */
    private fun advance() {
        if (sentence + 1 < sentences.size) {
            sentence++
            return say()
        }
        if (paragraph + 1 < paragraphs.size) {
            paragraph++
            splitParagraph()
            return say()
        }
        // The end: Play reads it again from the top.
        paragraph = 0
        sentences = emptyList()
        playing(false)
    }

    private fun playing(on: Boolean) {
        if (media.playing == on) return
        media.playing = on
        onChanged()
    }

    override fun play() {
        if (state != State.Reading || ended || media.playing) return
        pausedForFocus = false
        if (sentences.isEmpty()) splitParagraph()
        playing(true)
        // Telling the notification may have paused it: another app holds the sound, as a call does.
        if (media.playing) say()
    }

    override fun pause() {
        if (!media.playing) return
        turn++
        speech.stop()
        playing(false)
    }

    override fun stop() = pause()

    override fun nextTrack() = jump(paragraph + 1)

    /** Back to the start of the paragraph, or to the one before when it has only begun. */
    override fun previousTrack() = jump(if (sentence > 0) paragraph else paragraph - 1)

    private fun jump(to: Int) {
        if (state != State.Reading || to !in paragraphs.indices) return
        turn++
        paragraph = to
        splitParagraph()
        if (media.playing) say() else speech.stop()
    }

    /** Reads at [percent] of the usual speed, from the start of the sentence being said. */
    fun changeRate(percent: Int) {
        rate = percent
        if (state != State.Reading) return
        speech.setSpeechRate(percent / 100f)
        if (media.playing) say()
    }

    override fun focusChanged(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> if (pausedForFocus) play()
            AudioManager.AUDIOFOCUS_LOSS -> pause()
            else -> if (media.playing) {
                pause()
                pausedForFocus = true
            }
        }
    }

    /** Stops for good and lets the speech engine go. */
    fun end() {
        if (ended) return
        ended = true
        turn++
        media.playing = false
        runCatching {
            speech.stop()
            speech.shutdown()
        }
    }

    companion object {
        /** The speech engine's package for the device tests, or null for the one Android names. */
        @Volatile
        var engine: String? = null

        /** Starts reading [paragraphs] in [language] at [rate] percent, once the speech engine is up. */
        fun start(context: Context, language: Locale, paragraphs: List<Said>, rate: Int, onMark: (String) -> Unit): Listen =
            Listen(language, paragraphs, rate.takeIf { it in app.jrny.browser.settings.Settings.LISTEN_RATES } ?: 100, onMark).also { it.start(context, engine) }

        /**
         * The voice to read [language] with: one on the device, installed and needing no network,
         * for the language, best for the same country, then the engine's own choice [preferred],
         * then the better quality. Null when there is none.
         */
        fun offlineVoice(voices: Collection<Voice>, preferred: Voice?, language: Locale): Voice? = voices
            .filter { voice ->
                !voice.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in voice.features.orEmpty() &&
                    voice.locale.language == language.language
            }
            .maxWithOrNull(
                compareBy<Voice> { language.country.isNotEmpty() && it.locale.country == language.country }
                    .thenBy { it.name == preferred?.name }
                    .thenBy { it.quality }
                    .thenByDescending { it.latency },
            )

        /**
         * [text] in pieces of whole sentences, as [language] ends them, each at most [max]
         * characters: a sentence longer than that is cut at a space.
         */
        fun sentencesOf(text: String, language: Locale, max: Int): List<String> {
            val breaks = BreakIterator.getSentenceInstance(language)
            breaks.setText(text)
            val out = mutableListOf<String>()
            var from = breaks.first()
            var to = breaks.next()
            while (to != BreakIterator.DONE) {
                var piece = text.substring(from, to).trim()
                while (piece.length > max) {
                    val cut = piece.lastIndexOf(' ', max).takeIf { it > 0 } ?: max
                    out += piece.substring(0, cut).trim()
                    piece = piece.substring(cut).trim()
                }
                if (piece.isNotEmpty()) out += piece
                from = to
                to = breaks.next()
            }
            return out.ifEmpty { listOf(text.take(max)) }
        }
    }
}
