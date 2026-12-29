package app.jrny.browser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import app.jrny.browser.address.WebAddress
import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.PinnedItem
import app.jrny.browser.library.FolderTree
import app.jrny.browser.library.FolderColors
import app.jrny.browser.library.parents
import app.jrny.browser.library.withItemsOf
import app.jrny.browser.library.folderOf
import app.jrny.browser.library.allFolders
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalViewConfiguration
import app.jrny.browser.library.Folder
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.input.pointer.positionChange
import kotlin.math.abs
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.jrny.browser.LinkOffer
import app.jrny.browser.R
import app.jrny.browser.media.RecordingDevice
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.TabId
import app.jrny.browser.tab.TabListOrder
import app.jrny.browser.tab.TabSearch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.ImageBitmap

/** Everything the layouts need to show and change the Active Profile's Tabs. */
class TabsUi(
    val all: List<SavedTab>,
    val selected: SavedTab,
    val select: (TabId) -> Unit,
    val close: (TabId) -> Unit,
    /** Puts the Profile's ordinary Tabs in this order (SPEC, "Tabs"). */
    val reorder: (List<TabId>) -> Unit = {},
    /** Whether Tabs not shown for 14 days gather under "Inactive" (SPEC, "Inactive Tabs"). */
    val inactiveTabs: Boolean = false,
    /** Closes these Tabs together: "Close all" of the Inactive Tabs, or a Folder's "Close its Tabs". */
    val closeInactive: (List<TabId>) -> Unit = {},
    /** Closes every Tab of the Active Profile, once the person has confirmed it. */
    val closeAll: () -> Unit = {},
    /** Opens an empty Tab and shows it. */
    val open: () -> Unit,
    /** Move: the selected Tab goes to that Profile, carrying only its address. */
    val move: (Profile) -> Unit = {},
    /** Open in Profile: the selected Tab's address opens there as a new Tab. */
    val openIn: (Profile) -> Unit = {},
    /** Moves these Tabs together to that Profile, with one "Undo" (SPEC, "Select Tabs"). */
    val moveTabs: (List<SavedTab>, Profile) -> Unit = { _, _ -> },
    /** The Profile the other browser window shows, where "Move to the other window" sends a Tab, or null without one. */
    val otherWindow: Profile? = null,
    /** "Move to the other window" while it shows this Profile too: the Tab goes there as it is (ADR 0018). */
    val moveToOtherWindow: (SavedTab) -> Unit = {},
    /** Pins each of these Tabs (SPEC, "Select Tabs"). */
    val pinTabs: (List<SavedTab>) -> Unit = {},
    /** Opens an empty Private Tab and shows it. */
    val openPrivate: () -> Unit = {},
    /** What the window offers for the selected Tab, while it is one an Incoming Link just opened. */
    val linkOffer: LinkOffer? = null,
    val dismissIncomingLink: () -> Unit = {},
    /** The person loaded this address from the address field in the selected Tab, so a Site Rule may offer a Move. */
    val addressLoaded: (String) -> Unit = {},
    /** A copied link as it loads: without its tracking parameters, unless a Link Wrapper covers it (SPEC, "Tracking parameters"). */
    val withoutTracking: (String) -> String = app.jrny.browser.address.TrackingParameters::strip,
    /** Takes up the offered Site Rule ([LinkOffer.Always]). */
    val acceptRuleOffer: () -> Unit = {},
    /** The Profile's bookmarks as its Pinned Tabs. */
    val pins: PinsUi = PinsUi(),
    /** "Switch to Tab" from the address field: shows that Tab, and closes the selected one if it is empty. */
    val switchTo: (TabId) -> Unit = select,
    /** The camera and microphone each Tab's page records with (SPEC, "Camera and microphone"). */
    val recording: (TabId) -> Set<RecordingDevice> = { emptySet() },
    /** Whether the Tab Overview shows a grid of page previews rather than the list, as picked last (SPEC, "Tab Overview"). */
    val grid: Boolean = false,
    val setGrid: (Boolean) -> Unit = {},
    /** Whether the Sidebar was last collapsed to the Rail, which it stays across starts (SPEC, "Sidebar"). */
    val sidebarCollapsed: Boolean = false,
    val setSidebarCollapsed: (Boolean) -> Unit = {},
    /** The kept preview of a Tab's page, for the grid, or null. */
    val preview: (SavedTab) -> ImageBitmap? = { null },
    /** Keeps a picture of a Tab's page, at its address, as its preview. */
    val keepPreview: (SavedTab, String, ImageBitmap) -> Unit = { _, _, _ -> },
) {
    /** True while the selected Tab is one an Incoming Link just opened. */
    val incomingLink: Boolean get() = linkOffer is LinkOffer.Opened

    /**
     * The Tab after the selected one, or before it with [step] -1, for swiping, in the order the
     * Tab list shows them ([TabListOrder]). Null at either end.
     */
    fun neighbour(step: Int): SavedTab? {
        val order = TabListOrder.of(all, pins.items, selected.id, inactiveTabs, System.currentTimeMillis())
        val index = order.indexOfFirst { it.id == selected.id }
        return if (index < 0) null else order.getOrNull(index + step)
    }
}

/** A Tab menu's item, [label], and what choosing it does. */
class MenuAction(val label: String, val run: () -> Unit)

/**
 * "Move to <Profile> in the other window" for each Tab, or null for one that can't go: a Move to
 * the Profile the other browser window shows (SPEC, "Two browser windows"). Only a saved Tab with
 * an address moves (ADR 0003). The Move's question comes first, naming that Profile, with Move and
 * Cancel. While the other window shows this Tab's Profile too, it is "Move to the other window",
 * for any Tab, Private ones too: the Tab goes there as it is, page and Back pages, so nothing is
 * asked (ADR 0018).
 */
@Composable
fun rememberOtherWindowMove(tabs: TabsUi): (SavedTab) -> MenuAction? {
    var asking by remember { mutableStateOf<SavedTab?>(null) }
    val target = tabs.otherWindow
    val tab = asking
    if (tab != null && target != null) {
        // One Profile can take it, so the question names it, with the Move's warning.
        AlertDialog(
            onDismissRequest = { asking = null },
            modifier = Modifier.testTag("move-other-window-dialog"),
            title = { Text(stringResource(R.string.move_to_window_title, target.name)) },
            text = { Text(stringResource(R.string.move_to_window_body, target.name)) },
            confirmButton = {
                TextButton(onClick = {
                    asking = null
                    tabs.moveTabs(listOf(tab), target)
                }, modifier = Modifier.testTag("move-other-window-confirm")) { Text(stringResource(R.string.move_confirm)) }
            },
            dismissButton = { TextButton(onClick = { asking = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    val label = target?.let { stringResource(R.string.move_to_window, it.name) }
    val sameProfile = stringResource(R.string.move_to_the_other_window)
    return { candidate ->
        when {
            target == null -> null
            target.id == candidate.profileId -> MenuAction(sameProfile) { tabs.moveToOtherWindow(candidate) }
            label != null && !candidate.isPrivate && candidate.url != null -> MenuAction(label) { asking = candidate }
            else -> null
        }
    }
}

/** A Tab's name in lists: its title, else its host, else "New Tab" or "New Private Tab". */
@Composable
fun tabLabel(tab: SavedTab): String =
    tab.pageTitle ?: tab.displayHost.ifEmpty { stringResource(if (tab.isPrivate) R.string.new_private_tab else R.string.new_tab) }

/**
 * The Active Profile's Tab list, for the Sidebar and the Tab Overview: its Pinned Tabs and
 * Folders under "Pinned", then its other Tabs, oldest first, with the Folders that hold only open
 * Tabs above them, then its Private Tabs, each marked
 * with the Private Tab mark. The selected Tab sits on a [selectedColor] card ringed by
 * [selectedBorder]. In every row the site mark starts
 * [LIST_TEXT_INSET] in, the text follows [LIST_ICON_GAP] after it, and the close button sits in a
 * 48dp slot [LIST_ICON_INSET] from the end.
 *
 * "Pinned" shows only once there is something pinned. [tabsHeader] is the label above the other
 * Tabs; without one, the list labels them "Tabs" itself when there is a Pinned section above.
 *
 * A Private Tab's page is named only while a Private Tab is the one showing, which is when the
 * window can't be captured ([SecureWindow]). Otherwise its row just says "Private Tab".
 */
@Composable
fun TabList(
    tabs: TabsUi,
    shape: Shape,
    selectedColor: Color,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    onChosen: () -> Unit = {},
    tabsHeader: (@Composable () -> Unit)? = null,
    /** True in the Tab Overview: a Tab's row can be swiped away to close it. */
    swipeToClose: Boolean = false,
    /** The Tabs picked while several are selected at once (SPEC, "Select Tabs"). */
    selection: TabSelection = rememberTabSelection(),
) {
    val pins = tabs.pins
    var dialog by rememberPinDialog(pins.items, tabs.all)
    val otherWindowMove = rememberOtherWindowMove(tabs)
    val listed = pins.bookmarks.map { it.id }.toSet()
    // A bookmark's open Tab is listed in the bookmark's row, not among the other Tabs.
    val openTabs = tabs.all.filter { it.bookmarkId in listed }.associateBy { it.bookmarkId }
    val others = tabs.all.filter { it.bookmarkId !in listed }
    // Ordinary Tabs can be put in another order; Private Tabs follow, in the order they opened,
    // and the Inactive Tabs come last, under their own label, hidden at first.
    val now = remember(tabs.all) { System.currentTimeMillis() }
    // A Folder's open Tabs are listed under it, after its Pinned Tabs (SPEC, "Tabs in Folders").
    val folderIds = pins.folders.map { it.id }.toSet()
    val grouped = others.filter { !it.isPrivate && it.folderId in folderIds }.groupBy { it.folderId!! }
    val groupedIds = grouped.values.flatten().map { it.id }.toSet()

    /**
     * The Tabs listed under [folder]: all of its own, or while it is collapsed only the shown Tab,
     * which never hides, also from a Folder inside it.
     */
    fun listedIn(folder: Folder): List<SavedTab> = if (folder.collapsed) {
        (listOf(folder) + folder.items.allFolders()).flatMap { grouped[it.id].orEmpty() }.filter { it.id == tabs.selected.id }
    } else {
        grouped[folder.id].orEmpty()
    }

    /**
     * The Pinned Tab on screen while [folder] is collapsed, from it or a Folder inside it: it stays
     * listed under the Folder, as an open Tab there does.
     */
    fun shownPin(folder: Folder): Bookmark? =
        if (!folder.collapsed) null else tabs.selected.bookmarkId?.let { id -> folder.allBookmarks.firstOrNull { it.id == id } }

    /**
     * A Folder that holds open Tabs and no Pinned Tab or Folder. It is listed at the top of the
     * Tabs, under their label, not under "Pinned" (SPEC, "Tabs in Folders").
     */
    fun holdsOnlyTabs(entry: PinnedItem): Boolean =
        entry is PinnedItem.Group && entry.folder.items.isEmpty() && grouped[entry.folder.id].orEmpty().isNotEmpty()
    val inactive = if (tabs.inactiveTabs) others.filter { it.id !in groupedIds && it.isInactive(now) } else emptyList()
    val inactiveIds = inactive.map { it.id }.toSet()
    val ordinary = others.filter { !it.isPrivate && it.id !in inactiveIds && it.id !in groupedIds }
    val privateTabs = others.filter { it.isPrivate }
    var showInactive by rememberSaveable { mutableStateOf(false) }
    KeepPickedPresent(selection, tabs.all)

    /** A Tab row's key in the list below. */
    fun tabKey(tab: SavedTab) = "tab-${tab.id.value}"

    // From [TabSearch.LIST_SEARCH_MIN_TABS] Tabs on, a field above the list finds Tabs by title and
    // site (SPEC, "Tab search"). While it holds text, only the open Tabs that match are listed,
    // without sections. A Private Tab is found only while a Private Tab shows, as it is named.
    val searchable = tabs.all.size >= TabSearch.LIST_SEARCH_MIN_TABS
    var search by rememberSaveable { mutableStateOf("") }
    val found = if (searchable && search.isNotBlank()) TabSearch.filter(search, tabs.all.filter { !it.isPrivate || tabs.selected.isPrivate }) else null

    /**
     * The list's keys in their order, as the LazyColumn below lays them out, for finding the
     * selected Tab's row: its labels, Pinned Tabs, Folders and their rows, the other Tabs, then the
     * Inactive Tabs.
     */
    fun keys(items: List<PinnedItem>): List<Any> = buildList {
        if (searchable) add("tab-search")
        if (found != null) {
            found.forEach { add(tabKey(it)) }
            return@buildList
        }
        fun addEntry(entry: PinnedItem) {
            when (entry) {
                is PinnedItem.Page -> add("pin-${entry.bookmark.id}")
                is PinnedItem.Group -> {
                    add("folder-${entry.folder.id}")
                    if (!entry.folder.collapsed) entry.folder.items.forEach(::addEntry)
                    shownPin(entry.folder)?.let { add("pin-${it.id}") }
                    val inIt = listedIn(entry.folder)
                    inIt.forEach { add(tabKey(it)) }
                    if (!entry.folder.collapsed && entry.folder.items.isEmpty() && inIt.isEmpty()) add("folder-empty-${entry.folder.id}")
                }
            }
        }
        if (items.any { !holdsOnlyTabs(it) }) add("pinned-label")
        items.filterNot(::holdsOnlyTabs).forEach(::addEntry)
        if (tabsHeader != null || items.isNotEmpty()) add("tabs-label")
        items.filter(::holdsOnlyTabs).forEach(::addEntry)
        (ordinary + privateTabs).forEach { add(tabKey(it)) }
        if (inactive.isNotEmpty()) add("inactive-label")
        if (showInactive) inactive.forEach { add(tabKey(it)) }
    }
    val selectedKey: Any = tabs.selected.bookmarkId?.takeIf { it in listed && found == null }?.let { "pin-$it" } ?: tabKey(tabs.selected)
    val selectedIndex = keys(pins.items).indexOf(selectedKey)

    /**
     * What moves the entry at [index] of [list] [by] places and hands the new order to [reorder],
     * or null when that would leave the list. The new order is made only when it is asked for.
     */
    fun <T> mover(list: List<T>, index: Int, by: Int, reorder: (List<T>) -> Unit): (() -> Unit)? =
        if (index + by !in list.indices) null else ({ reorder(list.toMutableList().apply { add(index + by, removeAt(index)) }) })

    // Dragging: a row of the Pinned section that is held follows the finger. While it does, the
    // list shows the order it would have if let go now, and keeps showing it until the saved
    // order arrives, so the row doesn't jump back for a moment.
    // The list opens with the selected Tab in view, a row or two below the top (SPEC, "Tab
    // Overview"), and scrolls to it when another one is selected out of view, as a new Tab is.
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (selectedIndex - 2).coerceAtLeast(0))
    var scrolledTo by remember { mutableStateOf(selectedKey) }
    LaunchedEffect(selectedKey) {
        if (selectedKey == scrolledTo) return@LaunchedEffect
        scrolledTo = selectedKey
        val layout = listState.layoutInfo
        val inView = layout.visibleItemsInfo.any { it.key == selectedKey && it.offset >= 0 && it.offset + it.size <= layout.viewportEndOffset }
        if (selectedIndex >= 0 && !inView) listState.animateScrollToItem(selectedIndex)
    }
    val drag = remember(listState) { PinnedDragState(listState) }
    var draggedOrder by remember { mutableStateOf<List<PinnedItem>?>(null) }
    LaunchedEffect(pins.items) { draggedOrder = null }
    val items = draggedOrder ?: pins.items
    val latestPins by rememberUpdatedState(pins)
    // The order as it stands this instant, for the drag: a change made by the last move of the
    // finger counts before the list has been drawn again.
    fun orderNow(): List<PinnedItem> = draggedOrder ?: latestPins.items
    // An ordinary Tab's row is dragged the same way, in a list of its own.
    var draggedTabs by remember { mutableStateOf<List<SavedTab>?>(null) }
    LaunchedEffect(ordinary.map { it.id }) { draggedTabs = null }
    val shownTabs = draggedTabs ?: ordinary
    val latestTabs by rememberUpdatedState(ordinary)
    // A Folder's open Tabs are dragged the same way, within their Folder: its id and their order.
    var draggedGrouped by remember { mutableStateOf<Pair<Long, List<SavedTab>>?>(null) }
    LaunchedEffect(grouped.mapValues { (_, inIt) -> inIt.map { it.id } }) { draggedGrouped = null }
    val latestGrouped by rememberUpdatedState(grouped)
    /** The Folder a held Pinned Tab is over: let go there, it goes in. */
    var dropFolder by remember { mutableStateOf<Long?>(null) }
    val slop = LocalViewConfiguration.current.touchSlop

    val colors = remember(pins.items) { FolderColors.of(pins.items) }

    fun pinKey(bookmark: Bookmark) = "pin-${bookmark.id}"
    fun folderKey(folder: Folder) = "folder-${folder.id}"
    fun keyOf(entry: PinnedItem) = when (entry) {
        is PinnedItem.Page -> pinKey(entry.bookmark)
        is PinnedItem.Group -> folderKey(entry.folder)
    }
    fun <T> List<T>.swapped(a: Int, b: Int): List<T> = toMutableList().apply { this[a] = this@swapped[b]; this[b] = this@swapped[a] }
    fun ClosedFloatingPointRange<Float>.middle() = (start + endInclusive) / 2

    /** The entries of the list [parent] holds in [order]: the top level with null, or a Folder's own. */
    fun entriesOf(order: List<PinnedItem>, parent: Long?): List<PinnedItem>? = if (parent == null) order else order.folderOf(parent)?.items

    /** [order] with the list [parent] holds made [entries]. */
    fun withEntries(order: List<PinnedItem>, parent: Long?, entries: List<PinnedItem>): List<PinnedItem> =
        if (parent == null) entries else order.withItemsOf(parent, entries)

    /** The keys of the rows of [folder]'s Pinned Tabs and Folders, at every level below it, as the list lays them out. */
    fun rowKeysIn(folder: Folder): List<String> = folder.items.flatMap { entry ->
        when (entry) {
            is PinnedItem.Page -> listOf(pinKey(entry.bookmark))
            is PinnedItem.Group -> listOf(folderKey(entry.folder)) + if (entry.folder.collapsed) emptyList() else rowKeysIn(entry.folder)
        }
    }

    /**
     * A row of the list [parent] holds, the top level with null, is being dragged. Past the middle
     * of the Pinned Tab next to it, the two change places. A Folder next to it is passed once its
     * own row is passed; while the held row is over that row, the Folder is where it would be
     * dropped, unless the held row is a Folder that can't go there (ADR 0021).
     */
    fun dragIn(parent: Long?, key: String) {
        val center = drag.center() ?: return
        val order = orderNow()
        val list = entriesOf(order, parent) ?: return
        val index = list.indexOfFirst { keyOf(it) == key }
        if (index < 0) return
        // Its neighbours in the Pinned section: a top-level Folder of only Tabs is listed with the Tabs.
        fun listed(at: Int) = parent != null || !holdsOnlyTabs(list[at])
        val nextAt = (index + 1 until list.size).firstOrNull(::listed)
        val previousAt = (index - 1 downTo 0).firstOrNull(::listed)
        val next = nextAt?.let(list::get)
        val previous = previousAt?.let(list::get)
        val held = list[index]
        val tree = order.parents()
        dropFolder = listOfNotNull(next, previous).filterIsInstance<PinnedItem.Group>().firstOrNull {
            drag.bounds(folderKey(it.folder))?.contains(center) == true &&
                (held !is PinnedItem.Group || FolderTree.canMove(tree, held.folder.id, it.folder.id))
        }?.folder?.id
        if (dropFolder != null) return
        fun edge(entry: PinnedItem, below: Boolean): Float? = when (entry) {
            is PinnedItem.Page -> drag.bounds(pinKey(entry.bookmark))?.middle()
            is PinnedItem.Group -> drag.bounds(folderKey(entry.folder))?.let { if (below) it.endInclusive else it.start }
        }
        val down = next?.let { edge(it, below = true) }
        val up = previous?.let { edge(it, below = false) }
        when {
            down != null && center > down -> draggedOrder = withEntries(order, parent, list.swapped(index, nextAt!!))
            up != null && center < up -> draggedOrder = withEntries(order, parent, list.swapped(index, previousAt!!))
        }
    }

    /** Moves a Pinned Tab or a Folder to the end of [into], or of the top level with null. */
    fun moveEntry(entry: PinnedItem, into: Folder?) = when (entry) {
        is PinnedItem.Page -> latestPins.move(entry.bookmark, into)
        is PinnedItem.Group -> latestPins.moveFolder(entry.folder, into)
    }

    /**
     * A row of the list [parent] holds is let go: into the Folder it was over; out of its Folder, to
     * the Folder that one is in, when dragged above the Folder's row or below its last row; or to
     * its new place.
     */
    fun dropIn(parent: Long?, key: String) {
        val target = dropFolder
        dropFolder = null
        val saved = latestPins.items
        val held = entriesOf(saved, parent)?.firstOrNull { keyOf(it) == key }
        val into = saved.folderOf(target)
        if (held != null && into != null) {
            draggedOrder = null
            return moveEntry(held, into)
        }
        val shown = parent?.let { orderNow().folderOf(it) }
        if (held != null && shown != null) {
            val center = drag.center()
            // The Folder's rows as the list has laid them out, the held one's own place among them.
            val top = drag.bounds(folderKey(shown))?.start
            val bottom = rowKeysIn(shown).mapNotNull { drag.bounds(it)?.endInclusive }.maxOrNull()
            if (center != null && top != null && bottom != null && (center < top || center > bottom)) {
                draggedOrder = null
                return moveEntry(held, saved.folderOf(shown.parentId))
            }
        }
        val order = draggedOrder?.let { entriesOf(it, parent) }
        if (order != null && order.map(::keyOf) != entriesOf(saved, parent)?.map(::keyOf)) latestPins.reorder(order) else draggedOrder = null
    }

    /** An ordinary Tab's row is being dragged: over a Folder's row it would go in, else it changes places with the rows next to it. */
    fun dragTab(key: String) {
        val center = drag.center() ?: return
        dropFolder = latestPins.folders.firstOrNull { drag.bounds(folderKey(it))?.contains(center) == true }?.id
        if (dropFolder != null) return
        val order = draggedTabs ?: latestTabs
        val index = order.indexOfFirst { tabKey(it) == key }
        if (index < 0) return
        val down = order.getOrNull(index + 1)?.let { drag.bounds(tabKey(it)) }?.middle()
        val up = order.getOrNull(index - 1)?.let { drag.bounds(tabKey(it)) }?.middle()
        when {
            down != null && center > down -> draggedTabs = order.swapped(index, index + 1)
            up != null && center < up -> draggedTabs = order.swapped(index, index - 1)
        }
    }

    /** Let go: into the Folder it was over, or the Tabs keep the order the drag gave them. */
    fun dropTab(key: String) {
        val folder = latestPins.folders.firstOrNull { it.id == dropFolder }
        dropFolder = null
        val held = latestTabs.firstOrNull { tabKey(it) == key }
        if (folder != null && held != null) {
            draggedTabs = null
            return latestPins.moveTab(held, folder)
        }
        val order = draggedTabs
        if (order != null && order.map { it.id } != latestTabs.map { it.id }) tabs.reorder(order.map { it.id }) else draggedTabs = null
    }

    /** The keys of the Folder [id] and of the Folders that hold it, outermost first: the rows a row moves along with. */
    fun foldersAbove(id: Long?): List<String> =
        generateSequence(latestPins.items.folderOf(id)) { latestPins.items.folderOf(it.parentId) }.take(FolderTree.MAX_DEPTH).map(::folderKey).toList().asReversed()

    @Composable
    fun Pinned(bookmark: Bookmark, inFolder: Folder? = null, level: Int = 1, onMoveUp: (() -> Unit)?, onMoveDown: (() -> Unit)?) {
        val open = openTabs[bookmark.id]
        val key = pinKey(bookmark)
        PinnedRow(
            bookmark,
            openTab = open,
            selected = open != null && open.id == tabs.selected.id,
            shape = shape,
            selectedColor = selectedColor,
            pins = pins,
            onOpen = {
                if (open != null) tabs.select(open.id) else pins.open(bookmark)
                onChosen()
            },
            onClose = { open?.let { tabs.close(it.id) } },
            onDialog = { dialog = it },
            selecting = selection.active,
            folderColor = colors.bookmark(bookmark.id),
            checked = open?.let(selection::checked),
            onToggle = { open?.let { selection.toggle(it.id) } },
            indent = FOLDER_INDENT * (level - 1),
            level = level,
            onMoveUp = onMoveUp,
            onMoveDown = onMoveDown,
            drag = { openMenu ->
                Modifier.pinnedDrag(
                    drag,
                    key,
                    slop,
                    onHeld = openMenu,
                    onDrag = { dragIn(inFolder?.id, key) },
                    onDrop = { dropIn(inFolder?.id, key) },
                    // A Folder's rows go along while the Folder, or one it is in, is dragged.
                    with = foldersAbove(inFolder?.id),
                )
            },
            lifted = drag.key == key && drag.moved,
        )
    }

    /** A Folder's open Tabs in the order a drag gives them, or as saved. */
    fun groupedOrder(folderId: Long): List<SavedTab> {
        val saved = latestGrouped[folderId].orEmpty()
        return draggedGrouped?.takeIf { (id, order) -> id == folderId && order.map { it.id }.toSet() == saved.map { it.id }.toSet() }?.second ?: saved
    }

    /** A Folder's Tab is being dragged: past the middle of the Tab next to it in the Folder, the two change places. */
    fun dragGrouped(folder: Folder, key: String) {
        val center = drag.center() ?: return
        val order = groupedOrder(folder.id)
        val index = order.indexOfFirst { tabKey(it) == key }
        if (index < 0) return
        val down = order.getOrNull(index + 1)?.let { drag.bounds(tabKey(it)) }?.middle()
        val up = order.getOrNull(index - 1)?.let { drag.bounds(tabKey(it)) }?.middle()
        when {
            down != null && center > down -> draggedGrouped = folder.id to order.swapped(index, index + 1)
            up != null && center < up -> draggedGrouped = folder.id to order.swapped(index, index - 1)
        }
    }

    /**
     * A Folder's Tab is let go: dragged above the Folder's row or below its last row, it leaves the
     * Folder (SPEC, "Tabs in Folders"); else the Folder's Tabs keep the order the drag gave them.
     */
    fun dropGrouped(folder: Folder, tab: SavedTab) {
        val order = groupedOrder(folder.id)
        val center = drag.center()
        val top = drag.bounds(folderKey(folder))?.start
        val bottom = (rowKeysIn(folder) + order.map(::tabKey)).mapNotNull { drag.bounds(it)?.endInclusive }.maxOrNull()
        if (center != null && top != null && bottom != null && (center < top || center > bottom)) {
            draggedGrouped = null
            // Out to the Folder it is in, or out of every Folder.
            latestPins.moveTab(tab, latestPins.items.folderOf(folder.parentId))
        } else if (order.map { it.id } != latestGrouped[folder.id].orEmpty().map { it.id }) {
            tabs.reorder(order.map { it.id })
        } else {
            draggedGrouped = null
        }
    }

    /** A row of a Tab not listed under "Pinned", or of any Tab found by the search. */
    @Composable
    fun Ordinary(
        tab: SavedTab,
        onMoveUp: (() -> Unit)? = null,
        onMoveDown: (() -> Unit)? = null,
        drag: ((openMenu: () -> Unit) -> Modifier)? = null,
        lifted: Boolean = false,
        indent: Dp = 0.dp,
        folderColor: ProfileColor? = null,
        level: Int = 1,
    ) {
        val checked = selection.checked(tab)
        SwipeToClose(swipeToClose && checked == null, onClose = { tabs.close(tab.id) }) { TabRow(
            tab,
            selected = tab.id == tabs.selected.id,
            named = !tab.isPrivate || tabs.selected.isPrivate,
            recording = tabs.recording(tab.id),
            shape = shape,
            selectedColor = selectedColor,
            onSelect = {
                tabs.select(tab.id)
                search = ""
                onChosen()
            },
            onClose = { tabs.close(tab.id) },
            // Only a saved Tab with a web page can be pinned.
            onPin = if (!tab.isPrivate && !tab.isPinned && WebAddress.isWebAddress(tab.url)) ({ pins.pin(tab) }) else null,
            // An ordinary Tab can be grouped in a Folder; a Private Tab never is.
            onFolder = if (!tab.isPrivate && !tab.isPinned) ({ dialog = PinDialog.MoveTabs(listOf(tab)) }) else null,
            onOtherWindow = otherWindowMove(tab),
            onMoveUp = onMoveUp,
            onMoveDown = onMoveDown,
            drag = drag.takeIf { checked == null },
            lifted = lifted,
            indent = indent,
            level = level,
            checked = checked,
            onToggle = { selection.toggle(tab.id) },
            onSelectTabs = { selection.start(tab.id) },
            folderColor = folderColor,
        ) }
    }

    LazyColumn(modifier.testTag("tab-list"), state = listState, contentPadding = contentPadding) {
        if (searchable) item(key = "tab-search") { TabSearchField(search, onChange = { search = it }) }
        if (found != null) {
            items(found, key = { tabKey(it) }) { tab -> Ordinary(tab) }
            if (found.isEmpty()) {
                item(key = "no-match") {
                    Text(
                        stringResource(R.string.no_matching_tabs),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = LIST_TEXT_INSET, vertical = 16.dp).testTag("no-matching-tabs"),
                    )
                }
            }
        } else {
            /**
             * A Folder's row at [level], then what it holds in its order, Pinned Tabs and Folders, and
             * its Tabs. [reorderable] lets it be dragged in its list.
             */
            fun folderItems(entry: PinnedItem.Group, up: (() -> Unit)?, down: (() -> Unit)?, reorderable: Boolean, level: Int = 1) {
                val folder = entry.folder
                val key = folderKey(folder)
                val indent = FOLDER_INDENT * (level - 1)
                item(key = key) {
                    // Its Tabs at every level in it, and its Pinned Tabs' open ones; their bookmarks stay.
                    val inIt = (listOf(folder) + folder.items.allFolders()).flatMap { grouped[it.id].orEmpty() }
                    val open = inIt.map { it.id } + folder.allBookmarks.mapNotNull { openTabs[it.id]?.id }
                    FolderRow(
                        folder,
                        shape,
                        pins,
                        tabCount = inIt.size,
                        onCloseTabs = if (open.isNotEmpty()) ({ tabs.closeInactive(open) }) else null,
                        onDialog = { dialog = it },
                        onMoveUp = up,
                        onMoveDown = down,
                        drag = if (reorderable) {
                            { openMenu ->
                                Modifier.pinnedDrag(
                                    drag, key, slop, onHeld = openMenu, onDrag = { dragIn(folder.parentId, key) }, onDrop = { dropIn(folder.parentId, key) },
                                    with = foldersAbove(folder.parentId),
                                )
                            }
                        } else {
                            null
                        },
                        lifted = drag.key == key && drag.moved,
                        dropTarget = dropFolder == folder.id,
                        level = level,
                        indent = indent,
                    )
                }
                if (!folder.collapsed) {
                    folder.items.forEachIndexed { place, inner ->
                        val innerUp = mover(folder.items, place, -1, pins.reorder)
                        val innerDown = mover(folder.items, place, 1, pins.reorder)
                        when (inner) {
                            is PinnedItem.Page -> item(key = pinKey(inner.bookmark)) {
                                Pinned(inner.bookmark, inFolder = folder, level = level + 1, onMoveUp = innerUp, onMoveDown = innerDown)
                            }
                            is PinnedItem.Group -> folderItems(inner, innerUp, innerDown, reorderable = true, level = level + 1)
                        }
                    }
                }
                shownPin(folder)?.let { shown ->
                    item(key = pinKey(shown)) { Pinned(shown, inFolder = pins.items.folderOf(shown.folderId) ?: folder, level = level + 1, onMoveUp = null, onMoveDown = null) }
                }
                val inIt = listedIn(folder).let { listed -> groupedOrder(folder.id).filter { tab -> listed.any { it.id == tab.id } } }
                itemsIndexed(inIt, key = { _, tab -> tabKey(tab) }) { place, tab ->
                    val key = tabKey(tab)
                    // Its place among the Folder's Tabs; the Profile's other Tabs keep theirs.
                    fun moved(by: Int) = mover(inIt, place, by) { order -> tabs.reorder(order.map { it.id }) }
                    Ordinary(
                        tab,
                        onMoveUp = moved(-1),
                        onMoveDown = moved(1),
                        drag = { openMenu ->
                            Modifier.pinnedDrag(drag, key, slop, onHeld = openMenu, onDrag = { dragGrouped(folder, key) }, onDrop = { dropGrouped(folder, tab) }, with = foldersAbove(folder.id))
                        },
                        lifted = drag.key == key && drag.moved,
                        indent = indent + FOLDER_INDENT,
                        folderColor = colors.folder(folder.id),
                        level = level + 1,
                    )
                }
                if (!folder.collapsed && folder.items.isEmpty() && inIt.isEmpty()) item(key = "folder-empty-${folder.id}") { EmptyFolderHint(indent) }
            }
            val pinned = items.filterNot(::holdsOnlyTabs)
            if (pinned.isNotEmpty()) {
                item(key = "pinned-label") {
                    SectionLabel(stringResource(R.string.pinned)) {
                        ListActionButton(JrnyIcons.NewFolder, stringResource(R.string.new_folder), onClick = { dialog = PinDialog.NewFolder(null) }, modifier = Modifier.testTag("new-folder"))
                    }
                }
                items.forEachIndexed { index, entry ->
                    if (holdsOnlyTabs(entry)) return@forEachIndexed
                    // The top level in its new order, when this entry can go that way, past the
                    // Folders listed with the Tabs.
                    fun step(by: Int): (() -> Unit)? {
                        val to = generateSequence(index + by) { it + by }.takeWhile { it in items.indices }.firstOrNull { !holdsOnlyTabs(items[it]) }
                            ?: return null
                        return { pins.reorder(items.toMutableList().apply { add(to, removeAt(index)) }) }
                    }
                    val up = step(-1)
                    val down = step(1)
                    when (entry) {
                        is PinnedItem.Page -> item(key = pinKey(entry.bookmark)) { Pinned(entry.bookmark, onMoveUp = up, onMoveDown = down) }
                        is PinnedItem.Group -> folderItems(entry, up, down, reorderable = true)
                    }
                }
            }
            if (tabsHeader != null) {
                item(key = "tabs-label") { tabsHeader() }
            } else if (items.isNotEmpty()) {
                item(key = "tabs-label") { SectionLabel(stringResource(R.string.tabs)) }
            }
            items.filter(::holdsOnlyTabs).forEach { folderItems(it as PinnedItem.Group, up = null, down = null, reorderable = false) }
            itemsIndexed(shownTabs + privateTabs, key = { _, tab -> tabKey(tab) }) { index, tab ->
                val key = tabKey(tab)
                fun moved(by: Int) = mover(shownTabs, index, by) { order -> tabs.reorder(order.map { it.id }) }
                if (tab.isPrivate) {
                    Ordinary(tab)
                } else {
                    Ordinary(
                        tab,
                        onMoveUp = moved(-1),
                        onMoveDown = moved(1),
                        drag = { openMenu -> Modifier.pinnedDrag(drag, key, slop, onHeld = openMenu, onDrag = { dragTab(key) }, onDrop = { dropTab(key) }) },
                        lifted = drag.key == key && drag.moved,
                    )
                }
            }
            if (inactive.isNotEmpty()) {
                item(key = "inactive-label") {
                    InactiveLabel(inactive.size, showInactive, onToggle = { showInactive = !showInactive }, onCloseAll = { tabs.closeInactive(inactive.map { it.id }) })
                }
                if (showInactive) items(inactive, key = { tabKey(it) }) { tab -> Ordinary(tab) }
            }
        }
    }
    dialog?.let { open -> PinDialogs(open, pins, onDialog = { dialog = it }, onDone = { dialog = null }) }
}

/**
 * With [enabled], [content] can be swiped toward either side to call [onClose]. The row slides
 * out over the list's own color; its close button and long-press menu still close it too.
 */
@Composable
internal fun SwipeToClose(enabled: Boolean, onClose: () -> Unit, content: @Composable () -> Unit) {
    if (!enabled) return content()
    val state = rememberSwipeToDismissBoxState()
    SwipeToDismissBox(state, backgroundContent = {}, onDismiss = { onClose() }) { content() }
}

/**
 * A Tab's row. A long press opens its menu: pin it, move it up or down, or close it. With [drag],
 * it can be held and dragged to another place, and the menu opens when it is let go unmoved, as a
 * Pinned Tab's does. A Private Tab's row has no menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TabRow(
    tab: SavedTab,
    selected: Boolean,
    named: Boolean,
    recording: Set<RecordingDevice>,
    shape: Shape,
    selectedColor: Color,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onPin: (() -> Unit)?,
    /** Opens "Move to Folder…" for an ordinary Tab (SPEC, "Tabs in Folders"). */
    onFolder: (() -> Unit)? = null,
    /** "Move to <Profile> in the other window", while another browser window is open. */
    onOtherWindow: MenuAction? = null,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    drag: ((openMenu: () -> Unit) -> Modifier)? = null,
    lifted: Boolean = false,
    /** How far it is set in: a Folder's Tab is, as its Pinned Tabs are. */
    indent: Dp = 0.dp,
    /** While Tabs are being selected, whether this one is picked; a tap then picks it or leaves it. */
    checked: Boolean? = null,
    onToggle: () -> Unit = {},
    /** "Select Tabs": starts selecting several Tabs, this one first (SPEC, "Select Tabs"). */
    onSelectTabs: (() -> Unit)? = null,
    /** The color of the Folder it is grouped in, which marks its start edge, or null. */
    folderColor: ProfileColor? = null,
    /** Its level in the list: 1 at the top, one more in each Folder it is in. TalkBack hears it below the top. */
    level: Int = 1,
) {
    val label = if (named) tabLabel(tab) else stringResource(R.string.private_tab)
    val levelText = if (level > 1) stringResource(R.string.level_alone, level) else null
    var menu by remember { mutableStateOf(false) }
    val compact = LocalCompactTabs.current
    val hasMenu = onPin != null || onFolder != null || onOtherWindow != null || onMoveUp != null || onMoveDown != null || onSelectTabs != null
    val moreActions = stringResource(R.string.more_actions)
    Box(drag?.invoke { menu = true } ?: Modifier) {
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
                    if (checked != null) {
                        Modifier.selectionToggle(checked, onToggle)
                    } else {
                        Modifier
                            .mouseActions(onMenu = if (hasMenu) ({ menu = true }) else null, onMiddle = onClose)
                            // A screen reader's "long press" opens the menu at once, as for a Pinned Tab.
                            .then(
                                if (hasMenu) {
                                    Modifier.semantics {
                                        onLongClick(moreActions) {
                                            menu = true
                                            true
                                        }
                                    }
                                } else {
                                    Modifier
                                },
                            )
                            .combinedClickable(
                                role = Role.Tab,
                                onLongClickLabel = if (hasMenu) moreActions else null,
                                // With dragging, the hold is the drag's to answer.
                                onLongClick = if (hasMenu) ({ if (drag == null) menu = true }) else null,
                                onClick = onSelect,
                            )
                            .semantics {
                                this.selected = selected
                                if (levelText != null) stateDescription = levelText
                            }
                    },
                )
                .testTag("tab-row-${tab.id.value}"),
        ) {
            ListRow(height = if (compact) COMPACT_ROW_HEIGHT else ROW_HEIGHT) {
                if (tab.isPrivate) {
                    // The Private Tab mark sits where another row's site mark does.
                    Box(Modifier.padding(start = LIST_TEXT_INSET).size(listIconSize()), contentAlignment = Alignment.Center) {
                        Icon(
                            JrnyIcons.Private,
                            contentDescription = if (named) stringResource(R.string.private_tab) else null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(if (compact) 12.dp else 16.dp).testTag("private-tab-mark"),
                        )
                    }
                } else {
                    SiteIcon(tab.url, Modifier.padding(start = LIST_TEXT_INSET + indent), size = listIconSize())
                }
                Column(
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.weight(1f).padding(start = listIconGap()).padding(vertical = if (compact) 0.dp else 8.dp),
                ) {
                    Text(label, style = MaterialTheme.typography.bodyMedium.titleDirection(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!compact && named && tab.pageTitle != null && tab.displayHost.isNotEmpty()) {
                        Text(
                            tab.displayHost,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (recording.isNotEmpty()) RecordingMark(recording)
                if (checked != null) SelectionMark(checked) else CloseRowButton(stringResource(R.string.close_tab_named, label), onClose, Modifier.testTag("close-tab"))
            }
        }
        if (hasMenu) {
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(12.dp)) {
                @Composable
                fun Item(text: String, tag: String, icon: ImageVector, onClick: () -> Unit) = DropdownMenuItem(
                    text = { Text(text) },
                    leadingIcon = { Icon(icon, contentDescription = null) },
                    onClick = {
                        menu = false
                        onClick()
                    },
                    modifier = Modifier.testTag(tag),
                )
                if (onPin != null) Item(stringResource(R.string.pin_tab), "tab-pin", JrnyIcons.Pin, onPin)
                if (onFolder != null) Item(stringResource(R.string.move_tab_to_folder), "tab-folder", JrnyIcons.Folder, onFolder)
                if (onOtherWindow != null) Item(onOtherWindow.label, "tab-other-window", Icons.AutoMirrored.Filled.ExitToApp, onOtherWindow.run)
                if (onMoveUp != null) Item(stringResource(R.string.move_up), "tab-up", Icons.Filled.KeyboardArrowUp, onMoveUp)
                if (onMoveDown != null) Item(stringResource(R.string.move_down), "tab-down", Icons.Filled.KeyboardArrowDown, onMoveDown)
                if (onSelectTabs != null) Item(stringResource(R.string.select_tabs), "tab-select", Icons.Filled.Check, onSelectTabs)
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.close_tab)) },
                    leadingIcon = { Icon(Icons.Filled.Close, contentDescription = null) },
                    onClick = {
                        menu = false
                        onClose()
                    },
                    modifier = Modifier.testTag("tab-close"),
                )
            }
        }
    }
}

/**
 * The Bottom Bar's button for the Tab Overview: the number of Tabs in a rounded square, as
 * browsers show it, capped at "99+". The number is sized in dp, like an icon, so a large font
 * size doesn't push it out of its square; the square widens for "99+".
 */
@Composable
fun TabCountButton(count: Int, onClick: () -> Unit) {
    val description = pluralStringResource(R.plurals.show_tabs, count, count)
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = description }.testTag("tab-count")) {
        val size = with(LocalDensity.current) { 11.dp.toSp() }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
                .border(2.dp, LocalContentColor.current, RoundedCornerShape(6.dp))
                .padding(horizontal = 4.dp),
        ) {
            Text(
                if (count > 99) "99+" else count.toString(),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = size, lineHeight = size),
                maxLines = 1,
                // The button's label says the number already.
                modifier = Modifier.semantics { hideFromAccessibility() }.testTag("tab-count-number"),
            )
        }
    }
}

/**
 * A horizontal swipe of at least [SWIPE_DISTANCE] calls [onSwipe] with 1 for a swipe toward the
 * start edge (the next item: to the left, or to the right in a right-to-left language) or -1 for
 * one toward the end edge (the previous item). [key] restarts the gesture detector when what a
 * swipe would pick changes.
 *
 * With [beforeChildren], the swipe is claimed before the content under it sees the drag, so a
 * swipe that starts on the address field switches Tabs instead of scrolling the field's text.
 * Taps still reach the content: only a drag that turns horizontal is claimed.
 */
fun Modifier.horizontalSwipe(vararg key: Any?, beforeChildren: Boolean = false, onSwipe: (step: Int) -> Unit): Modifier = composed {
    val toStart = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    pointerInput(*key, beforeChildren, toStart) {
        val pass = if (beforeChildren) PointerEventPass.Initial else PointerEventPass.Main
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = pass)
            var dragged = Offset.Zero
            var swiping = false
            while (true) {
                val change = awaitPointerEvent(pass).changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                if (!swiping && change.isConsumed) break
                dragged += change.positionChange()
                if (!swiping && abs(dragged.x) > viewConfiguration.touchSlop && abs(dragged.x) > abs(dragged.y)) swiping = true
                if (swiping) change.consume()
            }
            if (swiping) {
                when {
                    dragged.x <= -SWIPE_DISTANCE.toPx() -> onSwipe(toStart)
                    dragged.x >= SWIPE_DISTANCE.toPx() -> onSwipe(-toStart)
                }
            }
        }
    }
}

/** How far a swipe has to travel to switch Tabs or Profiles. */
private val SWIPE_DISTANCE = 64.dp

/** Height of a Tab row: its title and, under it, its site. */
private val ROW_HEIGHT: Dp = 56.dp

/**
 * Height of every row of the Tab list with compact rows (SPEC, "Styling"): one line, its section
 * labels included.
 */
val COMPACT_ROW_HEIGHT: Dp = 32.dp

/** A row's site mark, Private Tab mark or Folder icon with compact rows. */
private val COMPACT_ICON_SIZE: Dp = 16.dp

/** Between a compact row's mark and its text. */
private val COMPACT_ICON_GAP: Dp = 8.dp

/** A compact row's buttons: as tall as the row. */
private val COMPACT_BUTTON_SIZE: Dp = COMPACT_ROW_HEIGHT

/** The icon in a compact row's button. */
private val COMPACT_BUTTON_ICON: Dp = 18.dp

/** The size of a row's mark: its site icon, the mark of a Private Tab, a Folder's icon. */
@Composable
fun listIconSize(): Dp = if (LocalCompactTabs.current) COMPACT_ICON_SIZE else SITE_ICON_SIZE

/** Between a row's mark and its text. */
@Composable
fun listIconGap(): Dp = if (LocalCompactTabs.current) COMPACT_ICON_GAP else LIST_ICON_GAP

/**
 * A button at the end of a row of the Tab list or of a section label. A 48dp slot that ends
 * [LIST_ICON_INSET] from the row's end puts its icon's center 28dp in, under the Sidebar's own
 * buttons. A compact row's button is as low as the row but keeps the slot's 48dp width, so it is
 * easier to hit.
 */
@Composable
fun ListActionButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    if (LocalCompactTabs.current) {
        IconButton(onClick = onClick, modifier = modifier.padding(end = LIST_ICON_INSET).size(width = 48.dp, height = COMPACT_BUTTON_SIZE)) {
            Icon(icon, description, Modifier.size(COMPACT_BUTTON_ICON))
        }
    } else {
        IconButton(onClick = onClick, modifier = modifier.padding(end = LIST_ICON_INSET)) {
            Icon(icon, description)
        }
    }
}

/** A row's close button, in the column of [ListActionButton]s. */
@Composable
fun CloseRowButton(description: String, onClick: () -> Unit, modifier: Modifier = Modifier) =
    ListActionButton(Icons.Filled.Close, description, onClick, modifier)

/** The camera's or microphone's mark on a row whose page records with it, read out as what it uses. */
@Composable
private fun RecordingMark(devices: Set<RecordingDevice>) {
    val what = stringResource(
        when {
            devices.size > 1 -> R.string.recording_both
            RecordingDevice.Camera in devices -> R.string.recording_camera
            else -> R.string.recording_microphone
        },
    )
    Icon(
        if (RecordingDevice.Camera in devices) JrnyIcons.Videocam else JrnyIcons.Mic,
        contentDescription = what,
        tint = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(horizontal = 4.dp).size(16.dp).testTag("recording-mark"),
    )
}

/**
 * The ring around the selected row of the Tab list: in the Profile's accent, which stands out at
 * least 3:1 from the tinted list behind it, so the selection doesn't rest on the card's color alone
 * (WCAG 1.4.11).
 */
@Composable
fun selectedBorder(): BorderStroke = BorderStroke(2.dp, MaterialTheme.colorScheme.primary)

/** Whether the Tab list's rows take one line, as the person set it. */
val LocalCompactTabs = compositionLocalOf { false }

/**
 * A row of the Tab list, [height] tall at least. In a row lower than 48dp, the buttons in it are
 * that low too: otherwise a close button's touch target would push the row back to 48dp.
 */
@Composable
fun ListRow(height: Dp, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides minOf(height, 48.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.heightIn(min = height), content = content)
    }
}

/** Where a list row's site mark starts, and a section label's text. */
val LIST_TEXT_INSET: Dp = 16.dp

/** Between a row's site mark and its text. */
val LIST_ICON_GAP: Dp = 12.dp

/** Where a row's 48dp close-button slot ends, so its icon centers 28dp from the row's end. */
val LIST_ICON_INSET: Dp = 4.dp
