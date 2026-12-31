package app.jrny.browser.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.jrny.browser.R
import app.jrny.browser.library.AddressChange
import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.Folder
import app.jrny.browser.library.FolderName
import app.jrny.browser.library.FolderTree
import app.jrny.browser.library.PinnedItem
import app.jrny.browser.library.allBookmarks
import app.jrny.browser.library.parents
import app.jrny.browser.library.allFolders
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.displayHost

/**
 * The Active Profile's bookmarks as its Pinned Tabs, and what can be done with them (SPEC,
 * "Pinned Tabs").
 */
class PinsUi(
    /** The Profile's top level in order: bookmarks, and Folders with their bookmarks. */
    val items: List<PinnedItem> = emptyList(),
    /** Shows the bookmark as a Pinned Tab: its open Tab, or a new one that loads its address. */
    val open: (Bookmark) -> Unit = {},
    /** Pins the Tab: bookmarks its page and makes the Tab that bookmark's Pinned Tab. */
    val pin: (SavedTab) -> Unit = {},
    /** Removes the bookmark. Its open Tab stays, as an ordinary Tab. */
    val unpin: (Bookmark) -> Unit = {},
    /** Loads the bookmark's own address again in its open Tab, which has moved on to another page. */
    val reset: (Bookmark) -> Unit = {},
    val rename: (Bookmark, String) -> Unit = { _, _ -> },
    /** Gives the bookmark the address typed, and says whether it could. */
    val setAddress: suspend (Bookmark, String) -> AddressChange = { _, _ -> AddressChange.Done },
    /** Moves the bookmark to the end of that Folder, or of the top level with null. */
    val move: (Bookmark, Folder?) -> Unit = { _, _ -> },
    /** Adds a Folder with that name and, with a bookmark, moves it there. */
    val addFolder: (name: String, first: Bookmark?) -> Unit = { _, _ -> },
    val renameFolder: (Folder, String) -> Unit = { _, _ -> },
    val setCollapsed: (Folder, Boolean) -> Unit = { _, _ -> },
    /** Marks the Folder's rows and cards with a Profile color, or with none. */
    val setFolderColor: (Folder, ProfileColor?) -> Unit = { _, _ -> },
    /** Deletes the Folder. Its bookmarks stay, at the top level. */
    val deleteFolder: (Folder) -> Unit = {},
    /** Puts one list, the top level or what one Folder holds, in this order. */
    val reorder: (List<PinnedItem>) -> Unit = {},
    /**
     * Shows the bookmark as a Pinned Tab from the shown Tab's Start Page: a closed one opens in
     * that Tab, so no empty Tab is left behind, and an open one is shown while that Tab closes.
     */
    val openHere: (Bookmark) -> Unit = open,
    /** Groups an ordinary Tab in a Folder, or takes it out with null (SPEC, "Tabs in Folders"). */
    val moveTab: (SavedTab, Folder?) -> Unit = { _, _ -> },
    /** A new Folder with that name, the Tabs grouped in it. */
    val addFolderWithTabs: (name: String, List<SavedTab>) -> Unit = { _, _ -> },
    /** A new, empty Folder with that name inside the Folder (ADR 0021). */
    val addFolderIn: (name: String, Folder) -> Unit = { _, _ -> },
    /** Moves the Folder, with what it holds, to the end of that Folder, or of the top level with null. */
    val moveFolder: (Folder, Folder?) -> Unit = { _, _ -> },
) {
    /** Every Folder, each before the Folders it holds. */
    val folders: List<Folder> get() = items.allFolders()

    /** Every bookmark listed, at the top level or in a Folder. */
    val bookmarks: List<Bookmark> get() = items.allBookmarks()
}

/** A bookmark's name in lists: its title, else its site. */
fun bookmarkLabel(bookmark: Bookmark): String = bookmark.title.ifBlank { displayHost(bookmark.url).ifEmpty { bookmark.url } }

/** A dialog the Pinned section has open. */
sealed interface PinDialog {
    data class Rename(val bookmark: Bookmark) : PinDialog
    data class EditAddress(val bookmark: Bookmark) : PinDialog
    data class Move(val bookmark: Bookmark) : PinDialog

    /** Where [bookmarks], picked together in the Bookmarks panel, go. [moved] runs once they went, not on Cancel. */
    data class MoveBookmarks(val bookmarks: List<Bookmark>, val moved: () -> Unit = {}) : PinDialog

    /** A new Folder, which [first] moves into right away, inside [parent] or at the top level. */
    data class NewFolder(val first: Bookmark?, val parent: Folder? = null) : PinDialog
    data class RenameFolder(val folder: Folder) : PinDialog

    /** Where a Folder goes, with what it holds (ADR 0021). */
    data class MoveFolder(val folder: Folder) : PinDialog

    /** The color the Folder's rows and cards are marked with. */
    data class FolderColor(val folder: Folder) : PinDialog

    /** Ordinary Tabs to group in a Folder, or to take out of one (SPEC, "Tabs in Folders"). */
    data class MoveTabs(val tabs: List<SavedTab>) : PinDialog

    /** A new Folder, which [tabs] are grouped in right away. */
    data class NewFolderForTabs(val tabs: List<SavedTab>) : PinDialog
}

/**
 * The label above a section of the Tab list ("Pinned", "Tabs"), as tall as a compact row when
 * rows are compact. Its text starts where the rows' marks do, and [action], a [ListActionButton],
 * sits in the rows' close-button column.
 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().heightIn(min = if (LocalCompactTabs.current) COMPACT_ROW_HEIGHT else 48.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(start = LIST_TEXT_INSET).semantics { heading() },
        )
        action()
    }
}

/**
 * A bookmark as a Pinned Tab. It is open while [openTab] shows it: then it has a close button,
 * which closes the Tab and keeps the bookmark. A closed one is dimmed, and a tap opens it. A long
 * press opens its menu: rename, move to a Folder, move up or down, unpin. Held and dragged, it
 * goes to another place in its list, into a Folder or out of one. [indent] sets a Folder's
 * bookmarks in.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PinnedRow(
    bookmark: Bookmark,
    openTab: SavedTab?,
    selected: Boolean,
    shape: Shape,
    selectedColor: Color,
    pins: PinsUi,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    onDialog: (PinDialog) -> Unit,
    indent: Dp = 0.dp,
    /** Moves the row one place up (-1) or down (1) in its list, or null at that end of it. */
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    /**
     * Makes the row one that can be held and dragged, given what opens its menu. Then holding it
     * opens the menu only when it is let go without having been dragged.
     */
    drag: ((openMenu: () -> Unit) -> Modifier)? = null,
    /** True while the row is held and follows the finger: it is drawn as a card above the others. */
    lifted: Boolean = false,
    /**
     * True while Tabs are being selected (SPEC, "Select Tabs"). Then an open Pinned Tab's tap
     * picks its Tab or leaves it, as [checked] says, and a closed one, with no Tab, does nothing.
     */
    selecting: Boolean = false,
    checked: Boolean? = null,
    onToggle: () -> Unit = {},
    /** The color of the Folder it is in, which marks its start edge, or null. */
    folderColor: ProfileColor? = null,
    /** Its level in the tree: 1 at the top level, 2 in a top-level Folder, and so on (ADR 0021). */
    level: Int = 1,
) {
    val label = bookmarkLabel(bookmark)
    var menu by remember { mutableStateOf(false) }
    val state = withLevel(stringResource(if (openTab != null) R.string.pinned_open else R.string.pinned_closed), level)
    val moreActions = stringResource(R.string.more_actions)
    Box(drag?.takeIf { !selecting }?.invoke { menu = true } ?: Modifier) {
        Surface(
            color = if (selected || lifted) selectedColor else Color.Transparent,
            contentColor = if (selected || lifted) MaterialTheme.colorScheme.onSurface else LocalContentColor.current,
            shape = shape,
            shadowElevation = if (lifted) 6.dp else 0.dp,
            border = if (selected) selectedBorder() else null,
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .folderMark(folderColor)
                .then(
                    when {
                        checked != null -> Modifier.selectionToggle(checked, onToggle)
                        selecting -> Modifier
                        else -> Modifier
                            // The middle button closes an open Pinned Tab, and keeps its bookmark.
                            .mouseActions(onMenu = { menu = true }, onMiddle = if (openTab != null) onClose else null)
                            // A screen reader's "long press" asks for the menu itself, with no finger to wait
                            // for. Set before the click handling, so this is the action it finds.
                            .semantics {
                                onLongClick(moreActions) {
                                    menu = true
                                    true
                                }
                            }
                            .combinedClickable(
                                role = Role.Tab,
                                onLongClickLabel = moreActions,
                                // With dragging, the hold is the drag's to answer: the menu waits for the finger to lift.
                                onLongClick = { if (drag == null) menu = true },
                                onClick = onOpen,
                            )
                            .semantics { this.selected = selected }
                    },
                )
                // While selecting, a checkbox's own state is what a screen reader says.
                .semantics { if (checked == null) stateDescription = state }
                .testTag("pinned-row-${bookmark.id}"),
        ) {
            ListRow(height = if (LocalCompactTabs.current) COMPACT_ROW_HEIGHT else PINNED_ROW_HEIGHT) {
                SiteIcon(bookmark.url, Modifier.padding(start = LIST_TEXT_INSET + indent), size = listIconSize(), dimmed = openTab == null)
                Text(
                    label,
                    style = MaterialTheme.typography.bodyMedium.titleDirection(),
                    color = if (openTab == null) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = listIconGap(), end = if (openTab == null) LIST_TEXT_INSET else 0.dp),
                )
                if (checked != null) {
                    SelectionMark(checked)
                } else if (openTab != null && !selecting) {
                    CloseRowButton(stringResource(R.string.close_tab_named, label), onClose, Modifier.testTag("close-pinned"))
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(12.dp)) {
            @Composable
            fun Item(text: Int, tag: String, icon: ImageVector? = null, onClick: () -> Unit) = DropdownMenuItem(
                text = { Text(stringResource(text)) },
                leadingIcon = icon?.let { { Icon(it, contentDescription = null) } },
                onClick = {
                    menu = false
                    onClick()
                },
                modifier = Modifier.testTag(tag),
            )
            // The Tab has moved on from the page that was pinned.
            if (openTab != null && openTab.url != bookmark.url) {
                Item(R.string.back_to_pinned_page, "pinned-reset", Icons.Filled.Refresh) { pins.reset(bookmark) }
            }
            Item(R.string.rename, "pinned-rename", Icons.Filled.Edit) { onDialog(PinDialog.Rename(bookmark)) }
            Item(R.string.edit_address, "pinned-address", JrnyIcons.Link) { onDialog(PinDialog.EditAddress(bookmark)) }
            Item(R.string.move_to_folder, "pinned-move", JrnyIcons.Folder) { onDialog(PinDialog.Move(bookmark)) }
            if (onMoveUp != null) Item(R.string.move_up, "pinned-up", Icons.Filled.KeyboardArrowUp, onMoveUp)
            if (onMoveDown != null) Item(R.string.move_down, "pinned-down", Icons.Filled.KeyboardArrowDown, onMoveDown)
            Item(R.string.unpin, "pinned-unpin", JrnyIcons.Pin) { pins.unpin(bookmark) }
        }
    }
}

/**
 * A Folder of Pinned Tabs. A tap shows or hides its bookmarks, and a long press opens its menu:
 * rename, move up or down, delete. Its icon sits where a row's site mark does, and tells open from closed.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FolderRow(
    folder: Folder,
    shape: Shape,
    pins: PinsUi,
    onDialog: (PinDialog) -> Unit,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    /** As for a Pinned Tab's row: makes the Folder one that can be held and dragged. */
    drag: ((openMenu: () -> Unit) -> Modifier)? = null,
    lifted: Boolean = false,
    /** True while a Pinned Tab or a Tab is held over the Folder: let go, it goes in. */
    dropTarget: Boolean = false,
    /** How many open Tabs it groups (SPEC, "Tabs in Folders"). */
    tabCount: Int = 0,
    /** Closes every open Tab in it, or null when it has none. */
    onCloseTabs: (() -> Unit)? = null,
    /** Its level in the tree: 1 at the top level (ADR 0021). A Folder at the deepest level holds no Folder. */
    level: Int = 1,
    /** How far it is set in: its parents' indent. */
    indent: Dp = 0.dp,
) {
    var menu by remember { mutableStateOf(false) }
    val state = withLevel(stringResource(if (folder.collapsed) R.string.folder_collapsed else R.string.folder_expanded), level)
    val moreActions = stringResource(R.string.more_actions)
    val background = when {
        dropTarget -> MaterialTheme.colorScheme.primaryContainer
        lifted -> MaterialTheme.colorScheme.surface
        else -> Color.Transparent
    }
    Box(drag?.invoke { menu = true } ?: Modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (LocalCompactTabs.current) COMPACT_ROW_HEIGHT else PINNED_ROW_HEIGHT)
                .clip(shape)
                .background(background)
                .mouseActions(onMenu = { menu = true }, onMiddle = null)
                .semantics {
                    onLongClick(moreActions) {
                        menu = true
                        true
                    }
                }
                .combinedClickable(
                    role = Role.Button,
                    onLongClickLabel = moreActions,
                    onLongClick = { if (drag == null) menu = true },
                    onClick = { pins.setCollapsed(folder, !folder.collapsed) },
                )
                .semantics { stateDescription = state }
                .testTag("folder-row-${folder.id}"),
        ) {
            Icon(
                if (folder.collapsed) JrnyIcons.Folder else JrnyIcons.FolderOpen,
                contentDescription = null,
                tint = folder.color?.let { folderMarkColor(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = LIST_TEXT_INSET + indent).size(listIconSize()),
            )
            Text(
                folder.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = listIconGap()),
            )
            // How many it holds, while they are hidden.
            if (folder.collapsed && folder.allBookmarks.size + tabCount > 0) {
                Text(
                    (folder.allBookmarks.size + tabCount).toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            // Ends on the close icons' line.
            Box(Modifier.padding(end = LIST_TEXT_INSET))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(12.dp)) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.rename)) },
                onClick = {
                    menu = false
                    onDialog(PinDialog.RenameFolder(folder))
                },
                modifier = Modifier.testTag("folder-rename"),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.folder_color)) },
                onClick = {
                    menu = false
                    onDialog(PinDialog.FolderColor(folder))
                },
                modifier = Modifier.testTag("folder-color"),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.move_to_folder)) },
                onClick = {
                    menu = false
                    onDialog(PinDialog.MoveFolder(folder))
                },
                modifier = Modifier.testTag("folder-move"),
            )
            if (level < FolderTree.MAX_DEPTH) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.new_folder_ellipsis)) },
                    onClick = {
                        menu = false
                        onDialog(PinDialog.NewFolder(null, parent = folder))
                    },
                    modifier = Modifier.testTag("folder-new-inside"),
                )
            }
            if (onMoveUp != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.move_up)) },
                    onClick = {
                        menu = false
                        onMoveUp()
                    },
                    modifier = Modifier.testTag("folder-up"),
                )
            }
            if (onMoveDown != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.move_down)) },
                    onClick = {
                        menu = false
                        onMoveDown()
                    },
                    modifier = Modifier.testTag("folder-down"),
                )
            }
            if (onCloseTabs != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.close_folder_tabs)) },
                    onClick = {
                        menu = false
                        onCloseTabs()
                    },
                    modifier = Modifier.testTag("folder-close-tabs"),
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.delete_folder)) },
                onClick = {
                    menu = false
                    pins.deleteFolder(folder)
                },
                modifier = Modifier.testTag("folder-delete"),
            )
        }
    }
}

/** Under an open Folder that holds nothing yet: how something gets there. [indent] is the Folder's own. */
@Composable
fun EmptyFolderHint(indent: Dp = 0.dp) {
    Text(
        stringResource(R.string.folder_empty),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = LIST_TEXT_INSET + indent + FOLDER_INDENT, end = LIST_TEXT_INSET, top = 4.dp, bottom = 12.dp),
    )
}

/** What a screen reader says of a row's state, with its level in the tree once it is inside a Folder (ADR 0021). */
@Composable
internal fun withLevel(state: String, level: Int): String = if (level > 1) stringResource(R.string.tree_level, state, level) else state

/** The dialog [dialog] of the Pinned section, until [onDone]. */
@Composable
fun PinDialogs(dialog: PinDialog, pins: PinsUi, onDialog: (PinDialog) -> Unit, onDone: () -> Unit) {
    when (dialog) {
        is PinDialog.Rename -> NameDialog(
            title = R.string.rename_pinned_tab,
            label = R.string.name,
            initial = bookmarkLabel(dialog.bookmark),
            confirm = R.string.save,
            maxLength = BOOKMARK_TITLE_MAX,
            onConfirm = {
                pins.rename(dialog.bookmark, it)
                onDone()
            },
            onDismiss = onDone,
        )
        is PinDialog.NewFolder -> NameDialog(
            title = R.string.new_folder,
            label = R.string.folder_name,
            initial = "",
            confirm = R.string.create,
            maxLength = FolderName.MAX_LENGTH,
            onConfirm = {
                if (dialog.parent != null) pins.addFolderIn(it, dialog.parent) else pins.addFolder(it, dialog.first)
                onDone()
            },
            onDismiss = onDone,
        )
        is PinDialog.NewFolderForTabs -> NameDialog(
            title = R.string.new_folder,
            label = R.string.folder_name,
            initial = "",
            confirm = R.string.create,
            maxLength = FolderName.MAX_LENGTH,
            onConfirm = {
                pins.addFolderWithTabs(it, dialog.tabs)
                onDone()
            },
            onDismiss = onDone,
        )
        is PinDialog.MoveTabs -> MoveToFolderDialog(
            current = dialog.tabs.map { it.folderId }.distinct().singleOrNull(),
            items = pins.items,
            onMove = { folder ->
                dialog.tabs.forEach { pins.moveTab(it, folder) }
                onDone()
            },
            onNewFolder = { onDialog(PinDialog.NewFolderForTabs(dialog.tabs)) },
            offerOut = dialog.tabs.any { it.folderId != null },
            onDismiss = onDone,
        )
        is PinDialog.RenameFolder -> NameDialog(
            title = R.string.rename_folder,
            label = R.string.folder_name,
            initial = dialog.folder.name,
            confirm = R.string.save,
            maxLength = FolderName.MAX_LENGTH,
            onConfirm = {
                pins.renameFolder(dialog.folder, it)
                onDone()
            },
            onDismiss = onDone,
        )
        is PinDialog.EditAddress -> BookmarkAddressDialog(dialog.bookmark, pins.setAddress, onDone)
        is PinDialog.FolderColor -> FolderColorDialog(
            dialog.folder.color,
            onChoose = {
                pins.setFolderColor(dialog.folder, it)
                onDone()
            },
            onDismiss = onDone,
        )
        is PinDialog.Move -> MoveToFolderDialog(
            current = dialog.bookmark.folderId,
            items = pins.items,
            onMove = {
                pins.move(dialog.bookmark, it)
                onDone()
            },
            onNewFolder = { onDialog(PinDialog.NewFolder(dialog.bookmark)) },
            onDismiss = onDone,
        )
        is PinDialog.MoveBookmarks -> MoveToFolderDialog(
            current = dialog.bookmarks.map { it.folderId }.distinct().singleOrNull(),
            items = pins.items,
            onMove = { folder ->
                dialog.bookmarks.forEach { pins.move(it, folder) }
                dialog.moved()
                onDone()
            },
            onNewFolder = null,
            offerOut = dialog.bookmarks.any { it.folderId != null },
            onDismiss = onDone,
        )
        is PinDialog.MoveFolder -> {
            // Never into itself, a Folder inside it, or so deep the tree would pass its bound.
            val tree = pins.items.parents()
            MoveToFolderDialog(
                current = dialog.folder.parentId,
                items = pins.items,
                onMove = {
                    pins.moveFolder(dialog.folder, it)
                    onDone()
                },
                onNewFolder = null,
                onDismiss = onDone,
                takes = { FolderTree.canMove(tree, dialog.folder.id, it.id) },
            )
        }
    }
}

/**
 * Asks for a name, with the keyboard up and the present name selected, so typing replaces it.
 * Laid out in the whole window, clear of the system bars and the keyboard, as the other editors.
 */
@Composable
internal fun NameDialog(title: Int, label: Int, initial: String, confirm: Int, maxLength: Int, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberDraft(LocalKeepDrafts.current, TextFieldValue.Saver) { TextFieldValue(initial, TextRange(0, initial.length)) }
    val clean = name.text.trim().takeIf { it.isNotEmpty() }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(decorFitsSystemWindows = false),
        modifier = Modifier.safeDrawingPadding().padding(vertical = 8.dp).testTag("name-dialog"),
        title = {
            DialogHidesStatusBar()
            Text(stringResource(title))
        },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.copy(text = it.text.take(maxLength)) },
                label = { Text(stringResource(label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { clean?.let(onConfirm) }),
                modifier = Modifier.fillMaxWidth().focusRequester(field).leftOutOfAutofill().testTag("name-field"),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(clean!!) }, enabled = clean != null, modifier = Modifier.testTag("confirm-name")) {
                Text(stringResource(confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Chooses where a Pinned Tab, a Tab or a Folder goes: one of the Profile's other Folders, each set
 * in under the one it is in, out of its Folder, or a new Folder. Rows are 56dp, with the icon on
 * the dialog's text line. A screen reader hears each Folder's path, as two can share a name. The
 * Folder it is in already shows in a quieter color and can't be chosen, so the Folders inside it aren't set in
 * under nothing.
 */
@Composable
private fun MoveToFolderDialog(
    current: Long?,
    items: List<PinnedItem>,
    onMove: (Folder?) -> Unit,
    onNewFolder: (() -> Unit)?,
    onDismiss: () -> Unit,
    /** Whether "Out of Folder" is offered: for what is in a Folder. */
    offerOut: Boolean = current != null,
    /** Whether a Folder can take what moves. */
    takes: (Folder) -> Boolean = { true },
) {
    // Each Folder with its path, in the order the list shows them.
    val folders = buildList {
        fun add(entries: List<PinnedItem>, path: List<String>) {
            entries.filterIsInstance<PinnedItem.Group>().forEach { add(it.folder to path + it.folder.name); add(it.folder.items, path + it.folder.name) }
        }
        add(items, emptyList())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("move-to-folder"),
        title = { Text(stringResource(R.string.move_to_folder_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                @Composable
                fun Destination(icon: ImageVector, name: String, tag: String, depth: Int = 0, path: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .testTag(tag)
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button, enabled = enabled, onClick = onClick)
                            // The path in place of the name; the row keeps its click and role.
                            .then(if (path != null) Modifier.clearAndSetSemantics { contentDescription = path; if (!enabled) disabled() } else Modifier)
                            .padding(start = FOLDER_INDENT * depth),
                    ) {
                        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            name,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(start = 16.dp),
                        )
                    }
                }
                if (offerOut) {
                    Destination(JrnyIcons.Pin, stringResource(R.string.out_of_folder), "move-to-top") { onMove(null) }
                }
                folders.filter { (folder, _) -> folder.id == current || takes(folder) }.forEach { (folder, path) ->
                    Destination(JrnyIcons.Folder, folder.name, "move-to-folder-${folder.id}", depth = path.size - 1, path = path.joinToString(", "), enabled = folder.id != current) { onMove(folder) }
                }
                onNewFolder?.let { Destination(Icons.Filled.Add, stringResource(R.string.new_folder_ellipsis), "move-to-new-folder", onClick = it) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Height of a Pinned Tab's or a Folder's row: one line of text. */
val PINNED_ROW_HEIGHT: Dp = 48.dp

/** How far a Folder's bookmarks are set in from the Folder's own row. */
val FOLDER_INDENT: Dp = 16.dp

/** A bookmark's name can be this long. */
private const val BOOKMARK_TITLE_MAX = 120
