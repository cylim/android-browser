package app.jrny.browser.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.Folder

/**
 * The Profile's bookmarks in the Bookmarks panel (SPEC, "Pinned Tabs"): a search field, then the
 * bookmarks outside a Folder and each Folder under its name, a Folder inside another under its
 * path, "Work / Clients", after the Folder it is in (ADR 0021). While the field has text, only the
 * bookmarks whose name, address or Folder contains it show, in one list. Each row's edit button renames
 * the bookmark, changes its address or moves it to a Folder, as its Pinned Tab's menu does. Each
 * Folder's heading has a button that renames or deletes the Folder, as in the Tab list. "Select
 * bookmarks", in a row's held menu, picks several to move to a Folder or delete together, with
 * one "Undo" ([BookmarkSelection]).
 */
@Composable
fun BookmarkList(
    bookmarks: List<Bookmark>,
    pins: PinsUi,
    onOpen: (Bookmark) -> Unit,
    onDelete: (Bookmark) -> Unit,
    contentPadding: PaddingValues,
    /** What a held bookmark offers. */
    actions: PageActions = PageActions(),
    /** A page shows in a Private Tab: the panel closes. */
    onShown: () -> Unit = {},
    /** Deletes the bookmarks picked together, with one "Undo". */
    onDeleteSeveral: (List<Bookmark>) -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    var dialog by remember { mutableStateOf<PinDialog?>(null) }
    val selection = rememberSaveable(saver = BookmarkSelection.Saver) { BookmarkSelection() }
    dialog?.let { PinDialogs(it, pins, onDialog = { next -> dialog = next }, onDone = { dialog = null }) }
    val folders = pins.folders
    val built = remember(bookmarks, folders) { BookmarkRows(bookmarks, folders) }
    val rows: List<Any> = remember(built, query) { if (query.isBlank()) built.all else built.matching(query) }
    // What can be picked: the bookmarks listed now, whatever the search keeps.
    val listed = rows.filterIsInstance<Bookmark>()
    // A bookmark deleted or moved out of the list elsewhere is no longer picked.
    LaunchedEffect(selection, bookmarks) { selection.keepOnly(bookmarks.map { it.id }) }
    if (bookmarks.isNotEmpty()) PanelSearchField(query, { query = it }, R.string.search_bookmarks, "bookmark-search")
    if (selection.active) {
        BookmarkSelectionBar(
            selection,
            listed,
            // Moving ends the selection; Cancel keeps it.
            onMove = { dialog = PinDialog.MoveBookmarks(it, moved = selection::end) },
            onDelete = {
                onDeleteSeveral(it)
                selection.end()
            },
        )
    }
    if (rows.isEmpty()) {
        Text(
            stringResource(if (bookmarks.isEmpty()) R.string.bookmarks_empty else R.string.bookmarks_no_match),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = PANEL_TEXT_INSET, vertical = 48.dp),
        )
        return
    }
    LazyColumn(contentPadding = contentPadding, modifier = Modifier.testTag("panel-list")) {
        items(rows, key = { if (it is FolderHeadingRow) "folder-${it.folder.id}" else (it as Bookmark).id }) { row ->
            when (row) {
                is FolderHeadingRow -> FolderHeading(row.folder, row.path, pins) { dialog = it }
                is Bookmark -> PanelRow(
                    title = row.title,
                    url = row.url,
                    detail = null,
                    deleteLabel = R.string.delete_bookmark,
                    siteIcon = true,
                    // A bookmark opens as its Pinned Tab, not over the page in the shown Tab.
                    onOpen = { onOpen(row) },
                    onDelete = { onDelete(row) },
                    extra = { EditButton(row) { dialog = it } },
                    actions = pageRowActions(row.url, row.title, actions, onShown) +
                        RowAction(R.string.select_bookmarks, "row-select-bookmarks", Icons.Filled.Check) { selection.start(row) },
                    checked = selection.checked(row),
                    onToggle = { selection.toggle(row) },
                )
            }
        }
    }
}

/** Opens a menu that renames [bookmark] or moves it to a Folder. */
@Composable
private fun EditButton(bookmark: Bookmark, onDialog: (PinDialog) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag("bookmark-edit")) {
            Icon(Icons.Filled.Edit, stringResource(R.string.edit_bookmark, bookmarkLabel(bookmark)))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.rename)) },
                onClick = {
                    open = false
                    onDialog(PinDialog.Rename(bookmark))
                },
                modifier = Modifier.testTag("bookmark-rename"),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.edit_address)) },
                onClick = {
                    open = false
                    onDialog(PinDialog.EditAddress(bookmark))
                },
                modifier = Modifier.testTag("bookmark-address"),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.move_to_folder)) },
                onClick = {
                    open = false
                    onDialog(PinDialog.Move(bookmark))
                },
                modifier = Modifier.testTag("bookmark-move"),
            )
        }
    }
}

/**
 * A Folder's [path] over its bookmarks, with a button that renames, moves or deletes it. What it
 * holds stays when it goes.
 */
@Composable
private fun FolderHeading(folder: Folder, path: String, pins: PinsUi, onDialog: (PinDialog) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // The button sits on the heading's text line, at the end, where the rows' buttons are.
    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.weight(1f)) { PanelHeading(path, tag = "bookmark-folder") }
        Box(Modifier.padding(end = PANEL_ICON_INSET)) {
            IconButton(onClick = { open = true }, modifier = Modifier.testTag("bookmark-folder-edit")) {
                Icon(Icons.Filled.MoreVert, stringResource(R.string.edit_folder, folder.name))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.rename)) },
                    onClick = {
                        open = false
                        onDialog(PinDialog.RenameFolder(folder))
                    },
                    modifier = Modifier.testTag("folder-rename"),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.move_to_folder)) },
                    onClick = {
                        open = false
                        onDialog(PinDialog.MoveFolder(folder))
                    },
                    modifier = Modifier.testTag("folder-move"),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.delete_folder)) },
                    onClick = {
                        open = false
                        pins.deleteFolder(folder)
                    },
                    modifier = Modifier.testTag("folder-delete"),
                )
            }
        }
    }
}
