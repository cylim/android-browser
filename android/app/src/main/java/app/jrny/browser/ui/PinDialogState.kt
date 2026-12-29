package app.jrny.browser.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import app.jrny.browser.library.PinnedItem
import app.jrny.browser.library.allBookmarks
import app.jrny.browser.library.allFolders
import app.jrny.browser.tab.SavedTab

/**
 * Whether what the person types into the window's dialogs may outlive a window Android rebuilds.
 * The browser window says true unless the Active Profile has its lock on or a Private Tab shows:
 * Android would hold it outside the app, as for the Profile editor (SPEC, "Profiles"). Elsewhere
 * nothing says which Profile it is, so nothing is kept.
 */
val LocalKeepDrafts = staticCompositionLocalOf { false }

/**
 * The [PinDialog] open in a list, which outlives a window Android rebuilds as its kind and the ids
 * of what it is about, never a name or an address, and only while [LocalKeepDrafts] allows. Ids
 * this Profile no longer has, or doesn't have yet, show no dialog. "Move to Folder…" for
 * bookmarks picked together isn't kept, since what it does once they went belongs to the panel.
 */
@Composable
internal fun rememberPinDialog(items: List<PinnedItem>, tabs: List<SavedTab>): MutableState<PinDialog?> {
    val live = remember { mutableStateOf<PinDialog?>(null) }
    val saved = rememberDraft(LocalKeepDrafts.current) { LongArray(0) }
    // A view of the two states above, not a state of its own: made again only when the lists change.
    return remember(items, tabs) {
        object : MutableState<PinDialog?> {
            override var value: PinDialog?
                get() = live.value ?: saved.value.takeIf { it.isNotEmpty() }?.let { PinDialogIds.restore(it, items, tabs) }
                set(dialog) {
                    live.value = dialog
                    saved.value = dialog?.let(PinDialogIds::save) ?: LongArray(0)
                }

            override fun component1() = value
            override fun component2(): (PinDialog?) -> Unit = { value = it }
        }
    }
}

/** A [PinDialog] as numbers: its kind first, then the ids it is about, 0 for none. */
internal object PinDialogIds {
    fun save(dialog: PinDialog): LongArray = when (dialog) {
        is PinDialog.Rename -> longArrayOf(1, dialog.bookmark.id)
        is PinDialog.EditAddress -> longArrayOf(2, dialog.bookmark.id)
        is PinDialog.Move -> longArrayOf(3, dialog.bookmark.id)
        is PinDialog.MoveBookmarks -> LongArray(0)
        is PinDialog.NewFolder -> longArrayOf(4, dialog.first?.id ?: 0, dialog.parent?.id ?: 0)
        is PinDialog.RenameFolder -> longArrayOf(5, dialog.folder.id)
        is PinDialog.MoveFolder -> longArrayOf(6, dialog.folder.id)
        is PinDialog.FolderColor -> longArrayOf(7, dialog.folder.id)
        is PinDialog.MoveTabs -> longArrayOf(8) + dialog.tabs.map { it.id.value }
        is PinDialog.NewFolderForTabs -> longArrayOf(9) + dialog.tabs.map { it.id.value }
    }

    fun restore(ids: LongArray, items: List<PinnedItem>, tabs: List<SavedTab>): PinDialog? {
        fun bookmark(id: Long) = items.allBookmarks().firstOrNull { it.id == id }
        fun folder(id: Long) = items.allFolders().firstOrNull { it.id == id }
        fun tabs(): List<SavedTab>? = ids.drop(1).map { id -> tabs.firstOrNull { it.id.value == id } ?: return null }.takeIf { it.isNotEmpty() }
        val first = ids.getOrElse(1) { 0 }
        return when (ids[0]) {
            1L -> bookmark(first)?.let(PinDialog::Rename)
            2L -> bookmark(first)?.let(PinDialog::EditAddress)
            3L -> bookmark(first)?.let(PinDialog::Move)
            4L -> {
                val bookmark = if (first == 0L) null else bookmark(first) ?: return null
                val parent = ids.getOrElse(2) { 0 }.let { if (it == 0L) null else folder(it) ?: return null }
                PinDialog.NewFolder(bookmark, parent)
            }
            5L -> folder(first)?.let(PinDialog::RenameFolder)
            6L -> folder(first)?.let(PinDialog::MoveFolder)
            7L -> folder(first)?.let(PinDialog::FolderColor)
            8L -> tabs()?.let(PinDialog::MoveTabs)
            9L -> tabs()?.let(PinDialog::NewFolderForTabs)
            else -> null
        }
    }
}
