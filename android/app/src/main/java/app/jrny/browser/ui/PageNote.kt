package app.jrny.browser.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.stringResource
import app.jrny.browser.R
import kotlinx.coroutines.delay

/**
 * What an action of the page menu did, told in the bar over the page as the other answers are,
 * and read out by a screen reader: a page saved to read offline, or not, and a page bookmarked.
 */
sealed interface PageNote {
    data object PageSaved : PageNote
    data object PageNotSaved : PageNote
    /** Typed text was an address that isn't a web page's: nothing opened, and nothing was searched for. */
    data object NotWebAddress : PageNote
    /** The page at [url] is bookmarked, and its Tab pinned: "Undo" takes both back. */
    data class Bookmarked(val url: String, val title: String) : PageNote
}

/** Shows [note] for a while, longer when the person asked Android for more time to act. */
@Composable
fun PageNotePrompt(note: PageNote, onReadingList: () -> Unit, onUndoBookmark: (PageNote.Bookmarked) -> Unit, onDismiss: () -> Unit) {
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(note) {
        delay(accessibility?.calculateRecommendedTimeoutMillis(NOTE_MS, containsIcons = true, containsText = true, containsControls = true) ?: NOTE_MS)
        onDismiss()
    }
    when (note) {
        PageNote.PageSaved -> PagePrompt(
            stringResource(R.string.save_page_saved),
            action = stringResource(R.string.reading_list),
            onAction = {
                onReadingList()
                onDismiss()
            },
            onDismiss = onDismiss,
            tag = "page-saved",
        )
        PageNote.PageNotSaved -> PagePrompt(stringResource(R.string.save_page_failed), action = null, onAction = {}, onDismiss = onDismiss, tag = "page-not-saved")
        PageNote.NotWebAddress -> PagePrompt(stringResource(R.string.not_a_web_address), action = null, onAction = {}, onDismiss = onDismiss, tag = "not-web-address")
        is PageNote.Bookmarked -> PagePrompt(
            stringResource(R.string.bookmarked_and_pinned),
            action = stringResource(R.string.undo),
            onAction = {
                onUndoBookmark(note)
                onDismiss()
            },
            onDismiss = onDismiss,
            tag = "bookmarked",
        )
    }
}

private const val NOTE_MS = 6_000L
