package app.jrny.browser.media;

import android.media.AudioFormat;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;
import android.speech.tts.Voice;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Stands in for the device's text-to-speech app, with its own user id, as a real one has
 * (ListenTest). It "says" each piece of text as silence, 15 ms a character, and has two voices:
 * English on the device, and French that needs the network, which Okapi must never use.
 *
 * <p>It is Java: Android starts it in the test app's own process, which has no Kotlin library.
 */
public class TestSpeechEngine extends TextToSpeechService {
    static final String LOCAL = "test-en-us-local";
    static final String NETWORK = "test-fr-fr-network";
    private static final int RATE = 16000;
    private static final List<Voice> VOICES = Arrays.asList(
            new Voice(LOCAL, Locale.US, Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false, Collections.<String>emptySet()),
            new Voice(NETWORK, Locale.FRANCE, Voice.QUALITY_VERY_HIGH, Voice.LATENCY_NORMAL, true, Collections.<String>emptySet()));

    private volatile boolean stopped;

    @Override
    protected int onIsLanguageAvailable(String lang, String country, String variant) {
        return "eng".equals(lang) || "fra".equals(lang) ? TextToSpeech.LANG_COUNTRY_AVAILABLE : TextToSpeech.LANG_NOT_SUPPORTED;
    }

    @Override
    protected String[] onGetLanguage() {
        return new String[] {"eng", "USA", ""};
    }

    @Override
    protected int onLoadLanguage(String lang, String country, String variant) {
        return onIsLanguageAvailable(lang, country, variant);
    }

    @Override
    protected void onStop() {
        stopped = true;
    }

    @Override
    protected void onSynthesizeText(SynthesisRequest request, SynthesisCallback callback) {
        stopped = false;
        callback.start(RATE, AudioFormat.ENCODING_PCM_16BIT, 1);
        int millis = Math.max(300, Math.min(4000, request.getCharSequenceText().length() * 15));
        int left = RATE * 2 * millis / 1000;
        byte[] chunk = new byte[Math.min(4096, callback.getMaxBufferSize())];
        while (left > 0 && !stopped) {
            int size = Math.min(left, chunk.length);
            if (callback.audioAvailable(chunk, 0, size) != TextToSpeech.SUCCESS) break;
            left -= size;
        }
        if (!stopped) callback.done();
    }

    @Override
    public List<Voice> onGetVoices() {
        return VOICES;
    }

    @Override
    public int onIsValidVoiceName(String voiceName) {
        return LOCAL.equals(voiceName) || NETWORK.equals(voiceName) ? TextToSpeech.SUCCESS : TextToSpeech.ERROR;
    }

    @Override
    public int onLoadVoice(String voiceName) {
        return onIsValidVoiceName(voiceName);
    }

    @Override
    public String onGetDefaultVoiceNameFor(String lang, String country, String variant) {
        if ("eng".equals(lang)) return LOCAL;
        if ("fra".equals(lang)) return NETWORK;
        return null;
    }
}
