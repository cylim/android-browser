package app.jrny.browser.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.address.WebAddress
import app.jrny.browser.tab.SavedTab
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.TabListOrder
import app.jrny.browser.tab.TabSearch

/**
 * The Tab Overview as a grid (SPEC, "Tab Overview"): a card for each open Tab of the Active
 * Profile, in the Tab list's order, with its site, its title, its close button and what its page
 * looked like when last shown. A Tab without a preview shows its site's mark in the picture's
 * place, and so does a Private Tab while a normal Tab shows, as its page is named only while a
 * Private Tab shows ([TabList]).
 *
 * As a row of the list does, a card swipes away to close, and holding it opens its menu. A card of
 * a Tab outside "Pinned" and the Folders can be dragged to another place among those Tabs, or
 * moved there from its menu. While Tabs are being selected, a tap picks a card or leaves it.
 */
@Composable
internal fun TabGrid(
    tabs: TabsUi,
    selectedColor: Color,
    contentPadding: PaddingValues,
    onChosen: () -> Unit,
    modifier: Modifier = Modifier,
    selection: TabSelection = rememberTabSelection(),
) {
    val order = TabListOrder.of(tabs.all, tabs.pins.items, tabs.selected.id, inactiveTabs = false, now = 0, hiding = false)
    KeepPickedPresent(selection, tabs.all)
    // The Tabs the person can put in another order, as in the list: neither pinned, nor in a Folder, nor private.
    val bookmarks = tabs.pins.bookmarks.map { it.id }.toSet()
    val folders = tabs.pins.folders.map { it.id }.toSet()
    val ordinary = order.filter { !it.isPrivate && it.bookmarkId !in bookmarks && it.folderId !in folders }
    // A card of a Folder's Tab or Pinned Tab wears the Folder's color, as its row does.
    // A Folder inside another wears its own color, or else the one of the Folder it is in.
    val folderColors = remember(tabs.pins.items) { app.jrny.browser.library.FolderColors.of(tabs.pins.items) }
    fun folderColorOf(tab: SavedTab) = tab.bookmarkId?.let(folderColors::bookmark) ?: tab.folderId?.let(folderColors::folder)
    val state = rememberLazyGridState(initialFirstVisibleItemIndex = order.indexOfFirst { it.id == tabs.selected.id }.coerceAtLeast(0))
    val drag = remember(state) { GridDragState(state) }
    var dragged by remember { mutableStateOf<List<SavedTab>?>(null) }
    LaunchedEffect(ordinary.map { it.id }) { dragged = null }
    val latest by rememberUpdatedState(ordinary)
    // A Tab that comes or goes during a drag keeps the grid whole until the drag's order is dropped.
    val shownOrdinary = dragged?.let { order -> arrangedLike(order, ordinary) } ?: ordinary
    // The grid in the order a drag gives it so far: the ordinary Tabs take each other's places.
    val ordinaryIds = ordinary.map { it.id }.toSet()
    val arranged = shownOrdinary.iterator().let { next -> order.map { if (it.id in ordinaryIds) next.next() else it } }
    val searchable = tabs.all.size >= TabSearch.LIST_SEARCH_MIN_TABS
    var search by rememberSaveable { mutableStateOf("") }
    val searching = searchable && search.isNotBlank()
    val shown = if (searching) TabSearch.filter(search, order.filter { !it.isPrivate || tabs.selected.isPrivate }) else arranged
    var dialog by remember { mutableStateOf<PinDialog?>(null) }
    val otherWindowMove = rememberOtherWindowMove(tabs)
    val slop = LocalViewConfiguration.current.touchSlop
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    fun cardKey(tab: SavedTab) = "tab-${tab.id.value}"

    /** The held card is over another ordinary Tab's card: it takes that place. */
    fun dragCard(key: String) {
        val center = drag.center() ?: return
        val now = dragged ?: latest
        val from = now.indexOfFirst { cardKey(it) == key }
        val to = drag.keyAt(center)?.let { over -> now.indexOfFirst { cardKey(it) == over } } ?: -1
        if (from >= 0 && to >= 0 && to != from) dragged = now.toMutableList().apply { add(to, removeAt(from)) }
    }

    fun dropCard() {
        val now = dragged
        if (now != null && now.map { it.id } != latest.map { it.id }) tabs.reorder(now.map { it.id }) else dragged = null
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(GRID_CARD_MIN_WIDTH),
        state = state,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(GRID_GAP),
        verticalArrangement = Arrangement.spacedBy(GRID_GAP),
        modifier = modifier.testTag("tab-grid"),
    ) {
        if (searchable) item(key = "tab-search", span = { GridItemSpan(maxLineSpan) }) { TabSearchField(search, onChange = { search = it }) }
        itemsIndexed(shown, key = { _, tab -> cardKey(tab) }) { index, tab ->
            val named = !tab.isPrivate || tabs.selected.isPrivate
            val key = cardKey(tab)
            val place = ordinary.indexOfFirst { it.id == tab.id }.takeIf { it >= 0 && !searching }
            // Toward the screen's left or right, which is the other way round in a right-to-left language.
            fun mover(toLeft: Boolean): (() -> Unit)? {
                val by = if (toLeft != rtl) -1 else 1
                val at = place ?: return null
                if (at + by !in ordinary.indices) return null
                return { tabs.reorder(ordinary.toMutableList().apply { add(at + by, removeAt(at)) }.map { it.id }) }
            }
            val checked = selection.checked(tab)
            SwipeToClose(checked == null, onClose = { tabs.close(tab.id) }) {
                TabCard(
                    tab,
                    selected = tab.id == tabs.selected.id,
                    named = named,
                    preview = if (named) tabs.preview(tab) else null,
                    selectedColor = selectedColor,
                    onSelect = {
                        tabs.select(tab.id)
                        search = ""
                        onChosen()
                    },
                    onClose = { tabs.close(tab.id) },
                    onPin = if (!tab.isPrivate && !tab.isPinned && WebAddress.isWebAddress(tab.url)) ({ tabs.pins.pin(tab) }) else null,
                    onFolder = if (!tab.isPrivate && !tab.isPinned) ({ dialog = PinDialog.MoveTabs(listOf(tab)) }) else null,
                    onOtherWindow = otherWindowMove(tab),
                    onMoveLeft = mover(toLeft = true),
                    onMoveRight = mover(toLeft = false),
                    onSelectTabs = { selection.start(tab.id) },
                    checked = checked,
                    onToggle = { selection.toggle(tab.id) },
                    drag = if (place != null && checked == null) {
                        { openMenu -> Modifier.gridDrag(drag, key, slop, onHeld = openMenu, onDrag = { dragCard(key) }, onDrop = ::dropCard) }
                    } else {
                        null
                    },
                    lifted = drag.key == key && drag.moved,
                    folderColor = folderColorOf(tab),
                    position = index + 1 to shown.size,
                )
            }
        }
        if (searchable && shown.isEmpty()) {
            item(key = "no-match", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    stringResource(R.string.no_matching_tabs),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = LIST_TEXT_INSET, vertical = 16.dp).testTag("no-matching-tabs"),
                )
            }
        }
    }
    dialog?.let { open -> PinDialogs(open, tabs.pins, onDialog = { dialog = it }, onDone = { dialog = null }) }
}

/**
 * A Tab's card in the grid: its site mark, title and close button over its page's preview. Held,
 * or with the mouse's right button or a screen reader's long press, it opens the menu a Tab's row
 * has, with "Move left" and "Move right" for the grid. With [drag], holding it lifts it to be
 * dragged instead, and the menu opens when it is let go unmoved. While [checked] isn't null,
 * Tabs are being selected, and a tap picks it or leaves it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TabCard(
    tab: SavedTab,
    selected: Boolean,
    named: Boolean,
    preview: ImageBitmap?,
    selectedColor: Color,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onPin: (() -> Unit)?,
    onFolder: (() -> Unit)?,
    onOtherWindow: MenuAction?,
    onMoveLeft: (() -> Unit)?,
    onMoveRight: (() -> Unit)?,
    onSelectTabs: () -> Unit,
    checked: Boolean?,
    onToggle: () -> Unit,
    drag: ((openMenu: () -> Unit) -> Modifier)?,
    lifted: Boolean,
    folderColor: ProfileColor?,
    position: Pair<Int, Int>,
) {
    val label = if (named) tabLabel(tab) else stringResource(R.string.private_tab)
    // A screen reader hears the page's title, its site and where the card is, as "3 of 12".
    val site = tab.displayHost.takeIf { named && it.isNotEmpty() && it != label }
    val spoken = details(label, site, stringResource(R.string.find_count, position.first, position.second))
    var menu by remember { mutableStateOf(false) }
    val moreActions = stringResource(R.string.more_actions)
    Box(drag?.invoke { menu = true } ?: Modifier) {
        Surface(
            color = if (selected || lifted) selectedColor else MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = CARD_SHAPE,
            border = if (selected) selectedBorder() else null,
            shadowElevation = if (lifted) 6.dp else 0.dp,
            modifier = Modifier
                .clip(CARD_SHAPE)
                .folderMark(folderColor)
                .then(
                    if (checked != null) {
                        Modifier.selectionToggle(checked, onToggle)
                    } else {
                        Modifier
                            .mouseActions(onMenu = { menu = true }, onMiddle = onClose)
                            // A screen reader's long press opens the menu at once.
                            .semantics {
                                onLongClick(moreActions) {
                                    menu = true
                                    true
                                }
                            }
                            .combinedClickable(
                                role = Role.Tab,
                                onLongClickLabel = moreActions,
                                // With dragging, the hold is the drag's to answer.
                                onLongClick = { if (drag == null) menu = true },
                                onClick = onSelect,
                            )
                            .semantics { this.selected = selected }
                    },
                )
                .testTag("tab-card-${tab.id.value}"),
        ) {
            Column {
                ListRow(height = 48.dp) {
                    Box(Modifier.padding(start = 12.dp).size(listIconSize()), contentAlignment = Alignment.Center) {
                        if (tab.isPrivate) {
                            Icon(JrnyIcons.Private, contentDescription = if (named) stringResource(R.string.private_tab) else null, modifier = Modifier.size(16.dp))
                        } else {
                            SiteIcon(tab.url, size = listIconSize())
                        }
                    }
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyMedium.titleDirection(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 8.dp).semantics { contentDescription = spoken },
                    )
                    if (checked != null) SelectionMark(checked) else CloseRowButton(stringResource(R.string.close_tab_named, label), onClose, Modifier.testTag("close-tab"))
                }
                Box(
                    Modifier.fillMaxWidth().aspectRatio(PREVIEW_ASPECT).padding(start = 4.dp, end = 4.dp, bottom = 4.dp).clip(PREVIEW_SHAPE),
                    contentAlignment = Alignment.Center,
                ) {
                    if (preview != null) {
                        // Decorative: the card's title names the page.
                        Image(preview, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.matchParentSize().testTag("tab-preview"))
                    } else {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.matchParentSize()) {}
                        if (tab.isPrivate) {
                            Icon(JrnyIcons.Private, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
                        } else {
                            SiteIcon(tab.url, size = 32.dp)
                        }
                    }
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(12.dp)) {
            val close = { menu = false }
            onPin?.let { HoldMenuItem(R.string.pin_tab, "tab-pin", JrnyIcons.Pin, close, it) }
            onFolder?.let { HoldMenuItem(R.string.move_tab_to_folder, "tab-folder", JrnyIcons.Folder, close, it) }
            onOtherWindow?.let { HoldMenuItem(it.label, "tab-other-window", Icons.AutoMirrored.Filled.ExitToApp, close, it.run) }
            // The arrows point where the card goes on screen, in either direction of writing.
            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            val left = if (rtl) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.AutoMirrored.Filled.KeyboardArrowLeft
            val right = if (rtl) Icons.AutoMirrored.Filled.KeyboardArrowLeft else Icons.AutoMirrored.Filled.KeyboardArrowRight
            onMoveLeft?.let { HoldMenuItem(R.string.move_left, "tab-left", left, close, it) }
            onMoveRight?.let { HoldMenuItem(R.string.move_right, "tab-right", right, close, it) }
            HoldMenuItem(R.string.select_tabs, "tab-select", Icons.Filled.Check, close, onSelectTabs)
            HoldMenuItem(R.string.close_tab, "tab-close", Icons.Filled.Close, close, onClose)
        }
    }
}

/**
 * Takes a picture of [tab]'s page as it shows now, scaled down to a card's width, and hands it to
 * [keep] for [saved]'s preview. [done] runs once it has, or the engine couldn't, or after
 * [PREVIEW_WAIT_MS] at most, so the Tab Overview never waits long for it. Nothing is taken of a
 * Tab without a web page, of a page that stopped working, or under Reader view, apart from the
 * saved copy of a page that didn't load, which shows the page as it was.
 */
internal fun capturePreview(tab: Tab, saved: SavedTab, keep: (SavedTab, String, ImageBitmap) -> Unit, done: () -> Unit = {}) {
    val url = tab.url?.takeIf(WebAddress::isWebAddress)
    val reader = tab.reader
    val shown = if (reader == null) tab.session else reader.session.takeIf { reader.article == null }
    val view = shown?.let(SessionViews::viewOf)
    if (url == null || view == null || view.width == 0 || view.height == 0 || tab.crashed) return done()
    var finished = false
    val finish = {
        if (!finished) {
            finished = true
            done()
        }
    }
    Handler(Looper.getMainLooper()).postDelayed(finish, PREVIEW_WAIT_MS)
    view.capturePixels().accept({ full ->
        if (full != null) {
            val small = scaledForCard(full)
            if (small !== full) full.recycle()
            keep(saved, url, small.asImageBitmap())
        }
        finish()
    }, { finish() })
}

/** The top of [full], as much as a card shows, [PREVIEW_WIDTH_PX] wide. */
private fun scaledForCard(full: Bitmap): Bitmap {
    val height = minOf(full.height, (full.width / PREVIEW_ASPECT).toInt()).coerceAtLeast(1)
    val scale = minOf(1f, PREVIEW_WIDTH_PX.toFloat() / full.width)
    return Bitmap.createBitmap(full, 0, 0, full.width, height, Matrix().apply { setScale(scale, scale) }, true)
}

/** Cards are at least this wide: two side by side on a phone, more on a wider window. */
private val GRID_CARD_MIN_WIDTH = 160.dp
private val GRID_GAP = 8.dp
private val CARD_SHAPE = RoundedCornerShape(12.dp)
private val PREVIEW_SHAPE = RoundedCornerShape(8.dp)

/** Width over height of a card's picture. */
private const val PREVIEW_ASPECT = 0.75f

/** A preview's width in pixels: about a card's on a phone. 256 by 341 pixels take 349 KB. */
private const val PREVIEW_WIDTH_PX = 256

/** The longest the Tab Overview waits for the shown Tab's picture before it opens. */
private const val PREVIEW_WAIT_MS = 300L

/**
 * [now] in the order of [dragged] so far: the Tabs still there in that order, then those that
 * came during the drag, each as it is now.
 */
internal fun arrangedLike(dragged: List<SavedTab>, now: List<SavedTab>): List<SavedTab> {
    val byId = now.associateBy { it.id }
    val kept = dragged.mapNotNull { byId[it.id] }
    val keptIds = kept.mapTo(HashSet()) { it.id }
    return kept + now.filter { it.id !in keptIds }
}
