package app.jrny.browser.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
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
 */
@Composable
internal fun TabGrid(tabs: TabsUi, selectedColor: Color, contentPadding: PaddingValues, onChosen: () -> Unit, modifier: Modifier = Modifier) {
    val order = TabListOrder.of(tabs.all, tabs.pins.items, tabs.selected.id, inactiveTabs = false, now = 0, hiding = false)
    val searchable = tabs.all.size >= TabSearch.LIST_SEARCH_MIN_TABS
    var search by rememberSaveable { mutableStateOf("") }
    val shown = if (searchable && search.isNotBlank()) TabSearch.filter(search, order.filter { !it.isPrivate || tabs.selected.isPrivate }) else order
    val state = rememberLazyGridState(initialFirstVisibleItemIndex = order.indexOfFirst { it.id == tabs.selected.id }.coerceAtLeast(0))
    LazyVerticalGrid(
        columns = GridCells.Adaptive(GRID_CARD_MIN_WIDTH),
        state = state,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(GRID_GAP),
        verticalArrangement = Arrangement.spacedBy(GRID_GAP),
        modifier = modifier.testTag("tab-grid"),
    ) {
        if (searchable) item(key = "tab-search", span = { GridItemSpan(maxLineSpan) }) { TabSearchField(search, onChange = { search = it }) }
        items(shown, key = { "tab-${it.id.value}" }) { tab ->
            val named = !tab.isPrivate || tabs.selected.isPrivate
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
            )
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
}

/** A Tab's card in the grid: its site mark, title and close button over its page's preview. */
@Composable
private fun TabCard(
    tab: SavedTab,
    selected: Boolean,
    named: Boolean,
    preview: ImageBitmap?,
    selectedColor: Color,
    onSelect: () -> Unit,
    onClose: () -> Unit,
) {
    val label = if (named) tabLabel(tab) else stringResource(R.string.private_tab)
    Surface(
        color = if (selected) selectedColor else MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = CARD_SHAPE,
        border = if (selected) selectedBorder() else null,
        modifier = Modifier
            .clip(CARD_SHAPE)
            .mouseActions(onMenu = null, onMiddle = onClose)
            .clickable(role = Role.Tab, onClick = onSelect)
            .semantics { this.selected = selected }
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
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
                CloseRowButton(stringResource(R.string.close_tab_named, label), onClose, Modifier.testTag("close-tab"))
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
}

/**
 * Takes a picture of [tab]'s page as it shows now, scaled down to a card's width, and hands it to
 * [keep] for [saved]'s preview. [done] runs once it has, or the engine couldn't, or after
 * [PREVIEW_WAIT_MS] at most, so the Tab Overview never waits long for it. Nothing is taken of a
 * Tab without a web page, of a page that stopped working, or under Reader view.
 */
internal fun capturePreview(tab: Tab, saved: SavedTab, keep: (SavedTab, String, ImageBitmap) -> Unit, done: () -> Unit = {}) {
    val url = tab.url?.takeIf(WebAddress::isWebAddress)
    val view = SessionViews.viewOf(tab.session)
    if (url == null || view == null || view.width == 0 || view.height == 0 || tab.crashed || tab.reader != null) return done()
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
