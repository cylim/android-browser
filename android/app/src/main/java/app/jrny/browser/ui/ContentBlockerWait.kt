package app.jrny.browser.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.jrny.browser.R
import app.jrny.browser.engine.ContentBlockerStart
import app.jrny.browser.tab.Tab

/**
 * True while [tab]'s page has waited long for uBlock Origin at the first start after the install
 * and the person hasn't closed the bar that says so (SPEC, "uBlock Origin, installed by default").
 */
fun showsContentBlockerWait(tab: Tab): Boolean = tab.waitsForContentBlocker && ContentBlockerStart.slow && !tab.contentBlockerNoteClosed

/**
 * Says that [tab]'s page waits for uBlock Origin, and offers to load it now without blocking.
 * Closed, the page keeps waiting.
 */
@Composable
fun ContentBlockerWaitPrompt(tab: Tab, modifier: Modifier = Modifier) {
    if (!showsContentBlockerWait(tab)) return
    PagePrompt(
        text = stringResource(R.string.content_blocker_starting),
        action = stringResource(R.string.content_blocker_load_now),
        onAction = tab::loadWithoutContentBlocker,
        onDismiss = { tab.contentBlockerNoteClosed = true },
        tag = "content-blocker-wait",
        modifier = modifier,
    )
}

/**
 * Says that uBlock Origin couldn't be installed in this run, so pages load their ads and
 * trackers, and that Okapi tries again at the next start. Once closed, it stays closed until then.
 */
@Composable
fun ContentBlockerFailedPrompt(modifier: Modifier = Modifier) {
    if (!ContentBlockerStart.installFailed) return
    PagePrompt(
        text = stringResource(R.string.content_blocker_install_failed),
        action = null,
        onAction = {},
        onDismiss = ContentBlockerStart::closeFailureNote,
        tag = "content-blocker-failed",
        modifier = modifier,
    )
}
