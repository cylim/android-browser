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
 * the reading list keeps the page saved of it ([savedPageOf]) or Reader view's copy ([copyOf]), it shows in Reader view over
 * the error page, saying what it is (SPEC, "Reading list"). Closing Reader view shows the error
 * page, and Retry loads the page again.
 */
@Composable
fun OfflineCopy(tab: Tab, copyOf: suspend (String) -> Article?, savedPageOf: suspend (String) -> app.jrny.browser.library.SavedPage? = { null }) {
    val look = readerLook()
    val note = stringResource(R.string.reading_copy_note)
    val savedNote = stringResource(R.string.saved_page_note)
    val failed = tab.url?.takeIf { tab.loadError in UNREACHABLE }
    LaunchedEffect(tab, failed) {
        if (failed == null) return@LaunchedEffect
        // The whole page, when the person saved it, comes before Reader view's copy (SPEC, "Saved pages").
        val page = savedPageOf(failed)
        if (page != null) return@LaunchedEffect withContext(Dispatchers.Main.immediate) { tab.showSavedPage(failed, page, look, savedNote) }
        val article = copyOf(failed) ?: return@LaunchedEffect
        // The engine's sessions open on the main thread, whichever thread read the copy.
        withContext(Dispatchers.Main.immediate) { tab.showCopy(failed, article, look, note) }
    }
}

/** Why a page didn't load when the copy is worth showing: the page itself may be fine. */
private val UNREACHABLE = setOf(ErrorPages.Kind.Offline, ErrorPages.Kind.TimedOut, ErrorPages.Kind.NotFound, ErrorPages.Kind.Refused, ErrorPages.Kind.Proxy)
