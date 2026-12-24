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
import app.jrny.browser.tab.ReaderColors
import app.jrny.browser.tab.Tab

/**
 * Reader view's button in the address field, shown while the page has an article or Reader view
 * shows (SPEC, "Reader view"). It opens Reader view in the browser's colors, or closes it.
 */
@Composable
fun ReaderButton(tab: Tab) {
    if (!tab.readerable && tab.reader == null) return
    val context = LocalContext.current
    val colors = readerColors()
    val open = tab.reader != null
    IconButton(
        onClick = {
            if (open) {
                tab.closeReader()
            } else {
                tab.openReader(colors) { Toast.makeText(context, R.string.reader_view_none, Toast.LENGTH_LONG).show() }
            }
        },
        colors = if (open) IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary) else IconButtonDefaults.iconButtonColors(),
        modifier = Modifier.testTag("reader-view"),
    ) {
        Icon(JrnyIcons.ReaderView, stringResource(if (open) R.string.reader_view_close else R.string.reader_view_open))
    }
}

/** The theme's colors, for the reader page. */
@Composable
internal fun readerColors(): ReaderColors {
    val scheme = MaterialTheme.colorScheme
    fun css(color: Color) = "#%06x".format(color.toArgb() and 0xFFFFFF)
    return ReaderColors(css(scheme.surface), css(scheme.onSurface), css(scheme.onSurfaceVariant), css(scheme.primary))
}
