package app.jrny.browser.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.library.Bookmark

/**
 * The bookmarks picked in the Bookmarks panel while it selects several at once (SPEC, "Pinned
 * Tabs"), by their ids. [ids] is null while it doesn't select. A screen reader hears each row as a
 * checkbox. [Saver] keeps the picked ids when Android rebuilds the window.
 */
@Stable
class BookmarkSelection {
    var ids: Set<Long>? by mutableStateOf(null)
        private set

    val active: Boolean get() = ids != null

    fun start(first: Bookmark) {
        ids = setOf(first.id)
    }

    fun toggle(bookmark: Bookmark) {
        ids = ids?.let { if (bookmark.id in it) it - bookmark.id else it + bookmark.id }
    }

    fun pick(bookmarks: List<Bookmark>) {
        ids = bookmarks.mapTo(mutableSetOf()) { it.id }
    }

    fun end() {
        ids = null
    }

    /** Whether [bookmark] is picked, or null while nothing is being selected. */
    fun checked(bookmark: Bookmark): Boolean? = ids?.let { bookmark.id in it }

    /** Leaves out the picked bookmarks that aren't among [present] any more. */
    fun keepOnly(present: Collection<Long>) {
        val picked = ids ?: return
        if (!present.containsAll(picked)) ids = picked.intersect(present.toSet())
    }

    companion object {
        val Saver: Saver<BookmarkSelection, LongArray> = Saver(
            save = { selection -> selection.ids?.toLongArray() },
            restore = { saved -> BookmarkSelection().apply { ids = saved.toSet() } },
        )
    }
}

/**
 * Above the bookmarks while they are picked: how many, "Done", "Select all" for every bookmark
 * the list shows, "Move to Folder…" and "Delete", which one "Undo" takes back. Back ends it.
 */
@Composable
fun BookmarkSelectionBar(selection: BookmarkSelection, listed: List<Bookmark>, onMove: (List<Bookmark>) -> Unit, onDelete: (List<Bookmark>) -> Unit) {
    val picked = listed.filter { selection.checked(it) == true }
    BackHandler(onBack = selection::end)
    Column(Modifier.fillMaxWidth().testTag("bookmark-selection-bar")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.bookmarks_selected_count, picked.size),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = PANEL_TEXT_INSET)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("bookmarks-selected"),
            )
            TextButton(onClick = selection::end, modifier = Modifier.testTag("end-bookmark-selection")) { Text(stringResource(R.string.done)) }
        }
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton(onClick = { selection.pick(listed) }, enabled = picked.size < listed.size, modifier = Modifier.testTag("select-all-bookmarks")) {
                Text(stringResource(R.string.select_all))
            }
            TextButton(onClick = { onMove(picked) }, enabled = picked.isNotEmpty(), modifier = Modifier.testTag("move-selected-bookmarks")) {
                Text(stringResource(R.string.move_to_folder))
            }
            TextButton(onClick = { onDelete(picked) }, enabled = picked.isNotEmpty(), modifier = Modifier.testTag("delete-selected-bookmarks")) {
                Text(stringResource(R.string.delete))
            }
        }
    }
}
