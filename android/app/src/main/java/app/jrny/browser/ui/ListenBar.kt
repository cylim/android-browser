package app.jrny.browser.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.media.Listen
import app.jrny.browser.settings.Settings
import java.text.NumberFormat

/**
 * Listen's controls over the page (SPEC, "Listen"): the paragraph before, Play or Pause, the next
 * paragraph, the speed, and a button that stops. Without a voice that works offline, it says so
 * instead, with the way to Android's text-to-speech settings.
 */
@Composable
fun ListenBar(listen: Listen, onRate: (Int) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val title = stringResource(R.string.listen)
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 6.dp,
        modifier = modifier.widthIn(max = 480.dp).semantics { paneTitle = title }.testTag("listen-bar"),
    ) {
        val close: @Composable () -> Unit = {
            IconButton(onClick = onClose, modifier = Modifier.testTag("listen-close")) { Icon(Icons.Filled.Close, stringResource(R.string.listen_stop)) }
        }
        if (listen.state == Listen.State.NoVoice) {
            Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp)) {
                Text(
                    stringResource(R.string.listen_no_voice, listen.language.getDisplayLanguage(LocalConfiguration.current.locales[0])),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(end = 12.dp).testTag("listen-no-voice"),
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.End)) {
                    TextButton(onClick = {
                        try {
                            context.startActivity(Intent(TTS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: ActivityNotFoundException) {
                            context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }) { Text(stringResource(R.string.settings), color = MaterialTheme.colorScheme.inversePrimary) }
                    close()
                }
            }
            return@Surface
        }
        val reading = listen.state == Listen.State.Reading
        val playing = listen.media.playing
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.heightIn(min = 56.dp).padding(horizontal = 4.dp),
        ) {
            IconButton(onClick = listen::previousTrack, enabled = reading, modifier = Modifier.testTag("listen-previous")) {
                Icon(JrnyIcons.SkipPrevious, stringResource(R.string.listen_previous))
            }
            IconButton(onClick = { if (playing) listen.pause() else listen.play() }, enabled = reading, modifier = Modifier.testTag("listen-play")) {
                if (playing) Icon(JrnyIcons.Pause, stringResource(R.string.media_pause)) else Icon(Icons.Filled.PlayArrow, stringResource(R.string.media_play))
            }
            IconButton(onClick = listen::nextTrack, enabled = reading, modifier = Modifier.testTag("listen-next")) {
                Icon(JrnyIcons.SkipNext, stringResource(R.string.listen_next))
            }
            val speed = rateLabel(listen.rate)
            val described = stringResource(R.string.listen_speed, speed)
            TextButton(
                onClick = { onRate(nextRate(listen.rate)) },
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = described }.testTag("listen-speed"),
            ) { Text(speed, color = MaterialTheme.colorScheme.inversePrimary, maxLines = 1) }
            Spacer(Modifier.weight(1f, fill = false))
            close()
        }
    }
}

/** The speed after [rate], back to the slowest after the fastest. */
internal fun nextRate(rate: Int): Int {
    val rates = Settings.LISTEN_RATES
    return rates[(rates.indexOf(rate) + 1) % rates.size]
}

/** [rate], in percent, as the language writes a speed: "1.25×" or "1,25×". */
@Composable
private fun rateLabel(rate: Int): String {
    val format = NumberFormat.getNumberInstance(LocalConfiguration.current.locales[0]).apply {
        minimumFractionDigits = 0
        maximumFractionDigits = 2
    }
    return format.format(rate / 100.0) + "×"
}

private const val TTS_SETTINGS = "com.android.settings.TTS_SETTINGS"
