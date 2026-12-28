package app.jrny.browser.ui

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.address.TrackingParameters

/**
 * The clipboard as the address field sees it (SPEC, "Browsing features"). Only the clip's
 * description is looked at until the person taps "Paste and go": reading the text itself is what
 * Android tells the person about, and nothing copied should leave the clipboard unasked.
 */
object CopiedText {

    /** The most text taken from the clipboard; a longer clip is cut. */
    private const val MAX_LENGTH = 8_192

    /**
     * True when the clipboard holds text the field can offer: plain text or a link, not marked
     * sensitive, as password managers mark a copied password.
     */
    fun offered(clipboard: ClipboardManager): Boolean {
        val description = clipboard.primaryClipDescription ?: return false
        val text = description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
            description.hasMimeType(ClipDescription.MIMETYPE_TEXT_URILIST) ||
            description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
        return text && description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) != true
    }

    /** Reads the clip's text, the one read Android tells the person about. Null when it has none. */
    fun read(context: Context): String? {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        if (!offered(clipboard)) return null
        val item = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return null
        return (item.text ?: item.uri?.toString())?.toString()?.trim()?.take(MAX_LENGTH)?.ifEmpty { null }
    }
}

/** True while the clipboard holds text to offer, following it as it changes. */
@Composable
fun rememberCopiedTextOffered(): Boolean {
    // The app's, not the window's: Android keeps the clipboard's listener for a while after it is
    // removed, and with it the context its ClipboardManager was made with.
    val clipboard = LocalContext.current.applicationContext.getSystemService(ClipboardManager::class.java)
    var offered by remember { mutableStateOf(CopiedText.offered(clipboard)) }
    DisposableEffect(clipboard) {
        val listener = ClipboardManager.OnPrimaryClipChangedListener { offered = CopiedText.offered(clipboard) }
        clipboard.addPrimaryClipChangedListener(listener)
        onDispose { clipboard.removePrimaryClipChangedListener(listener) }
    }
    return offered
}

/**
 * [copied] without the click ids in its query when it is one address, as a link shared to Okapi
 * goes (SPEC, "Tracking parameters"): it was copied from somewhere else, not typed. Text with a
 * space is a search, and stays as it is.
 */
internal fun withoutClickIds(copied: String): String {
    val text = copied.trim()
    return if (text.isNotEmpty() && text.none(Char::isWhitespace)) TrackingParameters.strip(text) else copied
}

/**
 * "Paste and go", while nothing is typed: it reads the clipboard and opens what was copied as if
 * it had been typed and sent with Go. Laid out like a suggestion, in the suggestions' place under
 * the bottom bar's field and above the Sidebar's Tab list.
 */
@Composable
fun PasteAndGoRow(onPaste: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button) { CopiedText.read(context)?.let { onPaste(withoutClickIds(it)) } }
            .padding(horizontal = 16.dp)
            .testTag("paste-and-go"),
    ) {
        Icon(JrnyIcons.ContentPaste, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            stringResource(R.string.paste_and_go),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
        )
    }
}
