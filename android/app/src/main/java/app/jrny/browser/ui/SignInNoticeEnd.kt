package app.jrny.browser.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import app.jrny.browser.tab.Tab
import kotlinx.coroutines.flow.first

/**
 * Ends the bar that says nothing saves a sign-in ([shown]) once the person leaves the page it
 * shows over, as a browser's bar about one page ends with it (SPEC, "Browsing features"). The
 * engine asks to save a login once the sent form's page has loaded, so that is the page.
 */
@Composable
internal fun EndSignInNoticeOnNextPage(tab: Tab, shown: Boolean, end: () -> Unit) {
    if (!shown) return
    LaunchedEffect(tab) {
        snapshotFlow { tab.isLoading }.first { !it }
        val over = tab.url
        snapshotFlow { tab.url }.first { it != over }
        end()
    }
}
