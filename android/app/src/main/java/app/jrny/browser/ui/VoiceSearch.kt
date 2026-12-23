package app.jrny.browser.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.jrny.browser.R

/**
 * Voice search through the device's own speech recognizer, an app Android names (SPEC, "Browsing
 * features"). Okapi hears nothing itself: it gets back the recognizer's text.
 */
object VoiceSearch {
    private fun intent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)

    /** True when the device has a speech recognizer, the only case the button shows. */
    fun available(context: Context): Boolean = context.packageManager.queryIntentActivities(intent(), 0).isNotEmpty()

    /**
     * Remembers a way to ask the recognizer, which hands [onSpoken] the text it heard. Kept by the
     * address field itself, not its button: the field loses the focus while the recognizer shows,
     * which takes the button away, and the answer must still find its way back.
     */
    @Composable
    fun rememberAsk(onSpoken: (String) -> Unit): () -> Unit {
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(onSpoken)
        }
        return {
            // The recognizer can be removed between the check and the tap.
            try {
                launcher.launch(intent())
            } catch (_: ActivityNotFoundException) {
            }
        }
    }

    /** The microphone button. */
    @Composable
    fun Button(onClick: () -> Unit) {
        IconButton(onClick = onClick, modifier = Modifier.testTag("voice-search")) {
            Icon(JrnyIcons.Mic, stringResource(R.string.voice_search))
        }
    }
}
