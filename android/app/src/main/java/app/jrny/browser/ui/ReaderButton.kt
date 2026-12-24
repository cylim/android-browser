package app.jrny.browser.ui

import android.widget.Toast
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.jrny.browser.R
import app.jrny.browser.settings.ReaderBackground
import app.jrny.browser.settings.ReaderFont
import app.jrny.browser.tab.ReaderLook
import app.jrny.browser.tab.Tab

/**
 * Reader view's button in the address field, shown while the page has an article or Reader view
 * shows (SPEC, "Reader view"). It opens Reader view as the person set it up, or closes it. While
 * Reader view shows, a button before it opens its options.
 */
@Composable
fun ReaderButton(tab: Tab) {
    if (!tab.readerable && tab.reader == null) return
    val context = LocalContext.current
    val look = readerLook()
    val open = tab.reader != null
    if (open) ReaderOptionsButton()
    IconButton(
        onClick = {
            if (open) {
                tab.closeReader()
            } else {
                tab.openReader(look) { Toast.makeText(context, R.string.reader_view_none, Toast.LENGTH_LONG).show() }
            }
        },
        colors = if (open) IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary) else IconButtonDefaults.iconButtonColors(),
        modifier = Modifier.testTag("reader-view"),
    ) {
        Icon(JrnyIcons.ReaderView, stringResource(if (open) R.string.reader_view_close else R.string.reader_view_open))
    }
}

/** The reader page's look: the person's [LocalReaderStyle], with the app theme's colors for [ReaderBackground.App]. */
@Composable
internal fun readerLook(): ReaderLook {
    val style = LocalReaderStyle.current
    val scheme = MaterialTheme.colorScheme
    fun css(color: Color) = "#%06x".format(color.toArgb() and 0xFFFFFF)
    val sans = style.font == ReaderFont.Sans
    return when (style.background) {
        ReaderBackground.App -> ReaderLook(css(scheme.surface), css(scheme.onSurface), css(scheme.onSurfaceVariant), css(scheme.primary), sans, style.size)
        ReaderBackground.Light -> ReaderLook("#ffffff", "#1b1b1b", "#5e5e5e", "#0b57d0", sans, style.size)
        ReaderBackground.Sepia -> ReaderLook("#f4ecd8", "#4b3a28", "#6e5c48", "#8a4b08", sans, style.size)
        ReaderBackground.Dark -> ReaderLook("#121212", "#e3e3e3", "#a8a8a8", "#8ab4f8", sans, style.size)
    }
}
