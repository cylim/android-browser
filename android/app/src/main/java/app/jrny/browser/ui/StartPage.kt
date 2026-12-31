package app.jrny.browser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.Folder
import app.jrny.browser.library.PinnedItem
import app.jrny.browser.library.ProfilePages
import app.jrny.browser.library.Visit
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.tab.displayHost

/** What the Start Page shows (SPEC, "Start Page"). */
sealed interface StartPageContent {
    /** A Private Tab: what it keeps and what it discards, and nothing from the Profile's history or bookmarks. */
    data object Private : StartPageContent

    /** Nothing pinned and no history yet: how to pin a Tab, and what a Profile is. */
    data object FirstRun : StartPageContent

    /**
     * The Profile's Pinned Tabs and its latest pages. An empty one's section is left out, and
     * they are never both empty.
     */
    data class Sections(val pinned: List<PinnedGroup>, val recent: List<Visit>) : StartPageContent
}

/**
 * Pinned Tabs that the Start Page shows together: a run of top-level bookmarks, with no [folder],
 * or the bookmarks of one Folder, under its [name]: a Folder inside another is named by its path,
 * "Work / Clients" (ADR 0021). A [closed] Folder, as the Tab list hides what it holds, stands
 * for everything in it, the Folders in it too: the page shows one row of it and "Show all".
 */
data class PinnedGroup(val folder: Folder?, val bookmarks: List<Bookmark>, val name: String? = folder?.name, val closed: Boolean = false)

/**
 * What decides the Start Page: whether a Tab shows it, and what is on it. The rules live here,
 * apart from the drawing, so they can be checked without a device.
 */
object StartPage {

    /** How many pages "Recent" lists at most. */
    const val MAX_RECENT = 6

    /** Tiles are at least this wide, so a site's name has room under its icon. */
    val TILE_MIN_WIDTH: Dp = 88.dp

    /** Between tiles, across and down. */
    val TILE_GAP: Dp = 8.dp

    /**
     * True when a Tab at [url] has no web page, so the Start Page takes the page's place: a new
     * Tab, a restored Tab without an address, or `about:blank`. The address field is empty then.
     */
    fun shows(url: String?): Boolean = url.isNullOrEmpty() || url == BLANK

    /**
     * What the Start Page shows for a Tab of a Profile whose top level of bookmarks is [pinned]
     * and whose history is [visits], newest first. A Private Tab shows neither.
     */
    fun content(private: Boolean, pinned: List<PinnedItem>, visits: List<Visit>): StartPageContent {
        if (private) return StartPageContent.Private
        val groups = pinnedGroups(pinned)
        val recent = recent(visits)
        return if (groups.isEmpty() && recent.isEmpty()) StartPageContent.FirstRun else StartPageContent.Sections(groups, recent)
    }

    /**
     * What the Start Page of a Tab of [profile] shows, from [pages]. Null, so only the Profile's
     * name shows, while [pages] haven't loaded or are still another Profile's, as for a moment
     * after a switch: the page never shows one Profile's pages under another's name, and never
     * flashes the first-run note before the Profile's pages arrive. A Private Tab shows none of
     * them, so it needn't wait.
     */
    fun content(profile: ProfileId, private: Boolean, pages: ProfilePages?): StartPageContent? = when {
        private -> StartPageContent.Private
        pages == null || pages.profile != profile -> null
        else -> content(private = false, pinned = pages.pinned, visits = pages.visits)
    }

    /**
     * [items] in the Tab list's order: each run of top-level bookmarks is one group, and each
     * Folder's own bookmarks another, followed by the Folders in it. A Folder without bookmarks of
     * its own is left out. A collapsed Folder is one closed group of every bookmark in it, so a
     * Folder of 300 imported bookmarks doesn't push "Recent" down the page.
     */
    fun pinnedGroups(items: List<PinnedItem>): List<PinnedGroup> {
        val groups = mutableListOf<PinnedGroup>()
        var run = mutableListOf<Bookmark>()
        fun endRun() {
            if (run.isNotEmpty()) groups += PinnedGroup(null, run)
            run = mutableListOf()
        }
        items.forEach { item ->
            when (item) {
                is PinnedItem.Page -> run += item.bookmark
                is PinnedItem.Group -> {
                    endRun()
                    fun add(folder: Folder, path: List<String>) {
                        if (folder.collapsed) {
                            if (folder.allBookmarks.isNotEmpty()) groups += PinnedGroup(folder, folder.allBookmarks, path.joinToString(" / "), closed = true)
                            return
                        }
                        if (folder.bookmarks.isNotEmpty()) groups += PinnedGroup(folder, folder.bookmarks, path.joinToString(" / "))
                        folder.items.filterIsInstance<PinnedItem.Group>().forEach { add(it.folder, path + it.folder.name) }
                    }
                    add(item.folder, listOf(item.folder.name))
                }
            }
        }
        endRun()
        return groups
    }

    /**
     * The latest [limit] distinct pages of [visits], newest first. Two addresses that differ only
     * after `#` are one page. Each page is listed at its newest visit, with the newest title it
     * has had, so a visit that ended before the page named itself doesn't leave it unnamed.
     */
    fun recent(visits: List<Visit>, limit: Int = MAX_RECENT): List<Visit> =
        visits.groupBy { it.url.substringBefore('#') }
            .values
            .take(limit)
            .map { same -> same.first().copy(title = same.firstOrNull { it.title.isNotBlank() }?.title.orEmpty()) }

    /** How many tiles fit across [width], at least 2, and at most 8, so a tile never grows too wide. */
    fun columns(width: Dp): Int =
        ((width + TILE_GAP) / (TILE_MIN_WIDTH + TILE_GAP)).toInt().coerceIn(MIN_COLUMNS, MAX_COLUMNS)

    private const val BLANK = "about:blank"
    private const val MIN_COLUMNS = 2
    private const val MAX_COLUMNS = 8
}

/**
 * The Start Page, in the place of a Tab with no web page ([StartPage.shows]). It belongs to the
 * Tab's Profile and wears its look: [profile]'s avatar and name at the top, and tiles and cards
 * tinted with its color, as strongly as the Profile says. The page itself sits on the app's plain
 * surface, so it stands apart from the tinted Sidebar next to it.
 *
 * Below that, "Pinned" holds the Profile's bookmarks as tiles, each Folder's under its name, and
 * "Recent" its latest pages, with a way to the whole history. With neither, a short note says how
 * to pin a Tab and what a Profile is. A Private Tab shows none of the Profile's pages: it says
 * what a Private Tab keeps and what it discards. Until [pages] are [profile]'s, only the name
 * shows ([StartPage.content]).
 *
 * Nothing here is fetched: the site marks come from the icons the Profile already has
 * ([LocalSiteIcons]), or are letters. The content is one column, at most [START_PAGE_MAX_WIDTH]
 * wide and centered, [START_PAGE_GUTTER] from the edges, with text on the [START_PAGE_TEXT_INSET]
 * line inside it, like the panels. It scrolls, and only the rows on screen are composed, so
 * hundreds of bookmarks open as fast as a few. [contentInsets] and [contentPadding] keep it clear
 * of the system's bars and cutouts and of what the layout has at the bottom edge, while the
 * page's surface runs edge to edge under them.
 */
@Composable
fun StartPage(
    profile: Profile,
    private: Boolean,
    /** The Pinned Tabs and history to show, if they are [profile]'s. */
    pages: ProfilePages?,
    /** Opens a bookmark as its Pinned Tab, from this Tab. */
    onOpenPinned: (Bookmark) -> Unit,
    /** Loads an address in this Tab. */
    onOpenPage: (String) -> Unit,
    /** Shows the whole history. */
    onShowHistory: () -> Unit,
    modifier: Modifier = Modifier,
    /** What a held tile offers: rename it, edit its address, move it to a Folder, unpin it. */
    pins: PinsUi = PinsUi(),
    /** Removes every visit to a held recent page from the history. */
    onRemovePage: (Visit) -> Unit = {},
    /** Answers the offer to hide cookie notices, true to hide them, or null while none is made. */
    cookieOffer: ((Boolean) -> Unit)? = null,
    /** Answers the offer to turn on "Check for new versions", or null while none is made. It waits while the cookie offer is made. */
    updateOffer: ((Boolean) -> Unit)? = null,
    /** The offer's third answer, to install new versions too, in the GitHub build only (ADR 0020). */
    updateOfferInstall: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(),
    /** What the system takes at the edges: the content stays clear of it, and the color runs under it. */
    contentInsets: WindowInsets = WindowInsets(0),
    /** Whether [profile] is the person's only Profile, so the first note says how to add another. */
    onlyProfile: Boolean = true,
) {
    val content = StartPage.content(profile.id, private, pages)
    // The page's own surface, so the page still stands apart from the Sidebar next to it, with
    // tiles and cards tinted with the Profile's color, as strongly as the Profile says.
    val cardColor = profileTint(profile)
    val padding = contentInsets.asPaddingValues() + contentPadding
    var dialog by rememberPinDialog(pins.items, emptyList())
    Surface(modifier.fillMaxSize().testTag("start-page")) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val direction = LocalLayoutDirection.current
            val room = maxWidth - padding.calculateStartPadding(direction) - padding.calculateEndPadding(direction)
            val columns = StartPage.columns(minOf(room, START_PAGE_MAX_WIDTH) - START_PAGE_GUTTER * 2)
            // One lazy list, a row of tiles to an item, so only what is on screen is composed.
            LazyColumn(
                Modifier.fillMaxSize().testTag("start-page-list"),
                contentPadding = padding + PaddingValues(top = START_PAGE_GUTTER),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val column = Modifier.widthIn(max = START_PAGE_MAX_WIDTH).fillMaxWidth().padding(horizontal = START_PAGE_GUTTER)
                item(key = "profile") { ProfileHeader(profile, column) }
                val offer = cookieOffer?.let { OneTimeOffer.CookieNotices to it }
                    ?: updateOffer?.let { (if (updateOfferInstall != null) OneTimeOffer.UpdatesAndInstall else OneTimeOffer.Updates) to it }
                if (offer != null && content != null && content != StartPageContent.Private) {
                    item(key = "offer-${offer.first}") { Offer(offer.first, cardColor, offer.second, column, more = updateOfferInstall) }
                }
                when (content) {
                    StartPageContent.Private -> item(key = "note") { PrivateNote(profile, cardColor, column) }
                    StartPageContent.FirstRun -> item(key = "note") { FirstRunNote(profile, onlyProfile, cardColor, column) }
                    is StartPageContent.Sections -> {
                        if (content.pinned.isNotEmpty()) pinnedSection(content.pinned, columns, cardColor, column, onOpenPinned, pins, onDialog = { dialog = it })
                        if (content.recent.isNotEmpty()) {
                            item(key = "recent") { RecentSection(content.recent, cardColor, onOpenPage, onShowHistory, onRemovePage, column) }
                        }
                    }
                    // The Profile's pages are still loading.
                    null -> {}
                }
            }
        }
    }
    dialog?.let { open -> PinDialogs(open, pins, onDialog = { dialog = it }, onDone = { dialog = null }) }
}

/** The Profile's avatar and name, on the text line. A screen reader reads it as one heading. */
@Composable
private fun ProfileHeader(profile: Profile, modifier: Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .heightIn(min = 64.dp)
            .padding(horizontal = START_PAGE_TEXT_INSET)
            .semantics(mergeDescendants = true) { heading() }
            .testTag("start-page-profile"),
    ) {
        ProfileBadge(profile.color, profile.icon, HEADER_AVATAR_SIZE, profile.emoji)
        Text(
            profile.name,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = LIST_ICON_GAP),
        )
    }
}

/** A section's name on the text line, with an optional [action] at the end. */
@Composable
private fun StartSectionLabel(text: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = START_PAGE_GUTTER)
            .heightIn(min = 48.dp)
            .padding(end = LIST_ICON_INSET),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f).padding(start = START_PAGE_TEXT_INSET).semantics { heading() },
        )
        action()
    }
}

/**
 * "Pinned": each group of bookmarks as rows of [columns] tiles, [StartPage.TILE_GAP] apart, a
 * Folder's under its name. Each row is an item of its own.
 */
private fun LazyListScope.pinnedSection(
    groups: List<PinnedGroup>,
    columns: Int,
    cardColor: Color,
    column: Modifier,
    onOpen: (Bookmark) -> Unit,
    pins: PinsUi,
    onDialog: (PinDialog) -> Unit,
) {
    item(key = "pinned") { StartSectionLabel(stringResource(R.string.pinned), column.testTag("start-page-pinned")) }
    groups.forEachIndexed { index, group ->
        val folder = group.folder
        if (folder != null) {
            item(key = "folder-${folder.id}") {
                // A closed Folder shows one row; "Show all" opens it, here and in the Tab list.
                val hidden = group.closed && group.bookmarks.size > columns
                Row(verticalAlignment = Alignment.CenterVertically, modifier = column.padding(top = if (index > 0) 16.dp else 0.dp, bottom = if (hidden) 0.dp else 8.dp)) {
                    Text(
                        group.name ?: folder.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = START_PAGE_TEXT_INSET)
                            .testTag("start-page-folder-${folder.id}")
                            // A heading, as "Pinned" and "Recent" are, so TalkBack's headings reach each group.
                            .semantics { heading() },
                    )
                    if (hidden) {
                        TextButton(onClick = { pins.setCollapsed(folder, false) }, modifier = Modifier.testTag("start-page-open-folder-${folder.id}")) {
                            Text(stringResource(R.string.start_page_show_all))
                        }
                    }
                }
            }
        }
        (if (group.closed) group.bookmarks.take(columns) else group.bookmarks).chunked(columns).forEachIndexed { rowIndex, row ->
            // A run of top-level bookmarks after a Folder keeps a gap from its last row.
            val gap = rowIndex > 0 || (folder == null && index > 0)
            item(key = "tiles-${row.first().id}") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(StartPage.TILE_GAP),
                    modifier = column.padding(top = if (gap) StartPage.TILE_GAP else 0.dp),
                ) {
                    row.forEach { bookmark -> PinnedTile(bookmark, cardColor, onClick = { onOpen(bookmark) }, pins, onDialog, modifier = Modifier.weight(1f)) }
                    // The last row keeps the others' widths.
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * A bookmark's tile: its site's mark, and its name under it in up to two lines. Held, it offers
 * what its Pinned Tab's menu in the Tab list does, but moving it up or down.
 */
@Composable
private fun PinnedTile(bookmark: Bookmark, cardColor: Color, onClick: () -> Unit, pins: PinsUi, onDialog: (PinDialog) -> Unit, modifier: Modifier = Modifier) {
    var menu by remember { mutableStateOf(false) }
    Box(modifier) {
        Surface(
            color = cardColor,
            shape = CARD_SHAPE,
            modifier = Modifier
                .clip(CARD_SHAPE)
                .holdForMenu(onMenu = { menu = true }, onClick = onClick)
                .testTag("start-tile-${bookmark.id}"),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
            ) {
                SiteIcon(bookmark.url, size = TILE_ICON_SIZE)
                Text(
                    bookmarkLabel(bookmark),
                    style = MaterialTheme.typography.bodySmall.titleDirection(),
                    textAlign = TextAlign.Center,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(12.dp)) {
            val close = { menu = false }
            HoldMenuItem(R.string.rename, "tile-rename", Icons.Filled.Edit, close) { onDialog(PinDialog.Rename(bookmark)) }
            HoldMenuItem(R.string.edit_address, "tile-address", JrnyIcons.Link, close) { onDialog(PinDialog.EditAddress(bookmark)) }
            HoldMenuItem(R.string.move_to_folder, "tile-move", JrnyIcons.Folder, close) { onDialog(PinDialog.Move(bookmark)) }
            HoldMenuItem(R.string.unpin, "tile-unpin", JrnyIcons.Pin, close) { pins.unpin(bookmark) }
        }
    }
}

/** "Recent": the latest pages, each with its site's mark, and "Show all" for the history. */
@Composable
private fun RecentSection(visits: List<Visit>, cardColor: Color, onOpen: (String) -> Unit, onShowHistory: () -> Unit, onRemove: (Visit) -> Unit, modifier: Modifier) {
    Column(modifier.testTag("start-page-recent")) {
        StartSectionLabel(stringResource(R.string.start_page_recent)) {
            TextButton(onClick = onShowHistory, modifier = Modifier.testTag("start-page-show-history")) {
                Text(stringResource(R.string.start_page_show_all))
            }
        }
        Surface(color = cardColor, shape = CARD_SHAPE) {
            Column(Modifier.padding(vertical = 4.dp)) {
                visits.forEach { visit -> RecentRow(visit, onClick = { onOpen(visit.url) }, onRemove = { onRemove(visit) }) }
            }
        }
    }
}

/**
 * A recent page: its site's mark, its title, and its site under the title. Held, it offers to
 * remove every visit to the page from the history, as a held suggestion does.
 */
@Composable
private fun RecentRow(visit: Visit, onClick: () -> Unit, onRemove: () -> Unit) {
    val host = displayHost(visit.url)
    val name = visit.title.ifBlank { host.ifEmpty { visit.url } }
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .holdForMenu(onMenu = { menu = true }, onClick = onClick)
                .padding(horizontal = START_PAGE_TEXT_INSET, vertical = 8.dp)
                .testTag("start-recent-${visit.id}"),
        ) {
            SiteIcon(visit.url)
            Column(Modifier.weight(1f).padding(start = LIST_ICON_GAP)) {
                Text(name, style = MaterialTheme.typography.bodyMedium.titleDirection(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (host.isNotEmpty() && host != name) {
                    Text(
                        host,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(12.dp)) {
            HoldMenuItem(R.string.remove_page_visits, "recent-remove", null, close = { menu = false }, onClick = onRemove)
        }
    }
}

/**
 * A card of short paragraphs under a [title], with an optional mark before the title. A screen
 * reader reads the card as one item.
 */
@Composable
private fun NoteCard(title: String, paragraphs: List<String>, cardColor: Color, tag: String, modifier: Modifier, mark: (@Composable () -> Unit)? = null) {
    Surface(
        color = cardColor,
        shape = CARD_SHAPE,
        modifier = modifier
            .padding(top = START_PAGE_GUTTER)
            .semantics(mergeDescendants = true) {}
            .testTag(tag),
    ) {
        Column(Modifier.padding(START_PAGE_TEXT_INSET), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                mark?.let {
                    it()
                    Spacer(Modifier.width(8.dp))
                }
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            }
            paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/** What a Private Tab keeps and what it discards (SPEC, "Private Tabs"), with the mark it has in the Tab list. */
@Composable
private fun PrivateNote(profile: Profile, cardColor: Color, modifier: Modifier) {
    NoteCard(
        title = stringResource(R.string.private_tab),
        paragraphs = listOf(
            stringResource(R.string.start_page_private_store, profile.name),
            stringResource(R.string.start_page_private_traces),
            stringResource(R.string.start_page_private_end),
            stringResource(R.string.start_page_private_downloads),
            // Android Autofill hands the password manager the site of each sign-in it fills (SPEC, "Private Tabs").
            stringResource(if (LocalPrivatePasswordFill.current) R.string.start_page_private_passwords_filled else R.string.start_page_private_passwords),
        ),
        cardColor = cardColor,
        tag = "start-page-private",
        modifier = modifier,
        mark = {
            Icon(
                JrnyIcons.Private,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp).testTag("start-page-private-mark"),
            )
        },
    )
}

/** A [OneTimeOffer] in a card: two answers of the same kind and size, side by side. */
@Composable
private fun Offer(offer: OneTimeOffer, cardColor: Color, answer: (Boolean) -> Unit, modifier: Modifier, more: (() -> Unit)? = null) {
    Surface(color = cardColor, shape = CARD_SHAPE, modifier = modifier.padding(top = START_PAGE_GUTTER).testTag("start-page-${offer.prefix}-offer")) {
        Column(Modifier.padding(START_PAGE_TEXT_INSET), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(offer.title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(offer.text), style = MaterialTheme.typography.bodyMedium)
            val answers = offer.answers("offer", answer, more)
            // Two answers side by side; three under each other, all of one width.
            if (answers.size == 2) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    answers.forEach { (label, tag, onClick) ->
                        OutlinedButton(onClick = onClick, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(tag)) { Text(stringResource(label), textAlign = TextAlign.Center) }
                    }
                }
            } else {
                answers.forEach { (label, tag, onClick) ->
                    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)) { Text(stringResource(label), textAlign = TextAlign.Center) }
                }
            }
        }
    }
}

/** Before anything is pinned or visited: how to pin a Tab, and what a Profile is. */
@Composable
private fun FirstRunNote(profile: Profile, alone: Boolean, cardColor: Color, modifier: Modifier) {
    NoteCard(
        title = stringResource(R.string.start_page_first_run_title),
        paragraphs = listOf(
            stringResource(R.string.start_page_first_run_pin),
            // Once there is another Profile, the way to add one is no news.
            stringResource(if (alone) R.string.start_page_first_run_profiles else R.string.start_page_first_run_profile, profile.name),
        ),
        cardColor = cardColor,
        tag = "start-page-first-run",
        modifier = modifier,
    )
}

/** The Start Page's column is at most this wide, centered, like a panel's. */
private val START_PAGE_MAX_WIDTH = 720.dp

/** Between the column and the edges of the page's place, and above the first row. */
private val START_PAGE_GUTTER = 8.dp

/** Where text starts inside the column, and inside a card. */
private val START_PAGE_TEXT_INSET = 16.dp

/** The avatar beside the Profile's name, larger than the bars' 32dp one. */
private val HEADER_AVATAR_SIZE = 40.dp

/** A site's mark on its tile. */
private val TILE_ICON_SIZE = 32.dp

/** Tiles and cards: the same corners as the Tab list's rows. */
private val CARD_SHAPE = RoundedCornerShape(12.dp)
