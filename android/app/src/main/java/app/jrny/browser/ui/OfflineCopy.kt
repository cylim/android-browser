package app.jrny.browser.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import app.jrny.browser.R
import app.jrny.browser.tab.Article
import app.jrny.browser.tab.ErrorPages
import app.jrny.browser.tab.Tab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * When [tab]'s page fails to load because the device is offline or the site can't be reached, and
 * the reading list keeps Reader view's copy of it ([copyOf]), the copy shows in Reader view over
 * the error page, saying what it is (SPEC, "Reading list"). Closing Reader view shows the error
 * page, and Retry loads the page again.
 */
@Composable
fun OfflineCopy(tab: Tab, copyOf: suspend (String) -> Article?) {
    val colors = readerColors()
    val note = stringResource(R.string.reading_copy_note)
    val failed = tab.url?.takeIf { tab.loadError in UNREACHABLE }
    LaunchedEffect(tab, failed) {
        if (failed == null) return@LaunchedEffect
        val article = copyOf(failed) ?: return@LaunchedEffect
        // The engine's sessions open on the main thread, whichever thread read the copy.
        withContext(Dispatchers.Main.immediate) { tab.showCopy(failed, article, colors, note) }
    }
}

/** Why a page didn't load when the copy is worth showing: the page itself may be fine. */
private val UNREACHABLE = setOf(ErrorPages.Kind.Offline, ErrorPages.Kind.NotFound, ErrorPages.Kind.Refused)
