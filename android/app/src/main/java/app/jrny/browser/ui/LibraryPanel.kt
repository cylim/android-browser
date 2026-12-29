package app.jrny.browser.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.jrny.browser.R
import app.jrny.browser.library.SearchText
import app.jrny.browser.library.ReadingItem
import app.jrny.browser.download.Download
import app.jrny.browser.download.DownloadRequest
import app.jrny.browser.download.DownloadStatus
import app.jrny.browser.download.Failure
import app.jrny.browser.download.failure
import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.Folder
import app.jrny.browser.library.HistoryRange
import app.jrny.browser.library.Visit
import app.jrny.browser.tab.ClosedTab
import app.jrny.browser.tab.displayHost
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * What takes the page's place: the Active Profile's history, bookmarks or downloads, the app's
 * settings, or the Site Rules, which are reached from the settings.
 */
enum class Panel { History, Bookmarks, ReadingList, Downloads, Settings, SiteRules, LinkWrappers, SiteSettings, Extensions, Extension, Translations }

/** The Active Profile's history, bookmarks and downloads, and what can be done with them. */
class LibraryUi(
    val visits: List<Visit> = emptyList(),
    /**
     * The Profile's visits whose address or title contains the text, newest first, at least as
     * many as the flow of counts asks for while there are. At first, [visits] filtered.
     */
    val history: (query: String, wanted: Flow<Int>) -> Flow<List<Visit>> = { query, wanted ->
        wanted.map { limit -> visits.filter { it.url.contains(query, ignoreCase = true) || it.title.contains(query, ignoreCase = true) }.take(limit) }
    },
    val bookmarks: List<Bookmark> = emptyList(),
    /** Bookmarks the address with that title, or removes its bookmark. */
    val toggleBookmark: (url: String, title: String) -> Unit = { _, _ -> },
    val deleteBookmark: (Bookmark) -> Unit = {},
    /** Deletes bookmarks picked together, with one "Undo". */
    val deleteBookmarks: (List<Bookmark>) -> Unit = {},
    /** Removes the visits from history, one or several picked together. */
    val deleteVisits: (List<Visit>) -> Unit = {},
    /** Deletes every visit to the visit's page. */
    val deletePage: (Visit) -> Unit = {},
    /** Deletes every visit to a site, such as `example.com`, and its subdomains. */
    val deleteSite: (String) -> Unit = {},
    /** Clears the Profile's history and recently closed Tabs over the time chosen. */
    val clearHistory: (HistoryRange) -> Unit = {},
    val downloads: List<Download> = emptyList(),
    /** Starts the download the person agreed to. */
    val startDownload: (DownloadRequest) -> Unit = {},
    /** Where each of the downloads stands, by its list id. */
    val downloadStatuses: suspend (List<Download>) -> Map<Long, DownloadStatus> = { emptyMap() },
    /** Opens a finished download. False when nothing on the device can show it. */
    val openDownload: (Download) -> Boolean = { false },
    /** Takes a download off the list, stopping it first if it is still running. */
    val removeDownload: (Download) -> Unit = {},
    /** Tries a failed download again. */
    val retryDownload: (Download) -> Unit = {},
    /** Changes each time a download is tried again, also when Okapi does so by itself, so the list asks again. */
    val downloadsRetried: Int = 0,
    /** Pauses a running download, keeping what it got. */
    val pauseDownload: (Download) -> Unit = {},
    /** Deletes a finished download's file and its row. False when the file stays. */
    val deleteDownload: suspend (Download) -> Boolean = { false },
    /** The Profile's recently closed Tabs, newest first (SPEC, "Reopen closed Tab"). */
    val recentlyClosed: List<ClosedTab> = emptyList(),
    /** Opens a closed Tab again, at the end of the Tab list, and shows it. */
    val reopenClosed: (ClosedTab) -> Unit = {},
    /** The Profile's Tabs open on the other devices that sync (SPEC, "Sync"). */
    val otherTabs: List<app.jrny.browser.sync.DeviceTabs> = emptyList(),
    /** The Profile's reading list, unread first (SPEC, "Reading list"). */
    val readingList: List<ReadingItem> = emptyList(),
    /** Puts the address with that title on the reading list, or takes it off. */
    val toggleReading: (url: String, title: String) -> Unit = { _, _ -> },
    /** The page was opened from the reading list: it counts as read. */
    val openedReading: (ReadingItem) -> Unit = {},
    val setRead: (ReadingItem, Boolean) -> Unit = { _, _ -> },
    val deleteReading: (ReadingItem) -> Unit = {},
    /** The reading list's copy of a page of the shown Tab's Profile, or null; none for a Private Tab. */
    val readingCopy: suspend (url: String) -> app.jrny.browser.tab.Article? = { null },
    /** The page saved of an address in the shown Tab's Profile, or null; none for a Private Tab (SPEC, "Saved pages"). */
    val savedPage: suspend (url: String) -> app.jrny.browser.library.SavedPage? = { null },
    /** "Save page": keeps the shown page as it is shown on the reading list; never for a Private Tab. */
    val savePage: () -> Unit = {},
    /** How a held row's page opens in a new Tab or a Private Tab. */
    val pageActions: PageActions = PageActions(),
) {
    fun isBookmarked(url: String?): Boolean = url != null && bookmarks.any { it.url == url }

    fun isOnReadingList(url: String?): Boolean = url != null && readingList.any { it.url == url }
}

/**
 * The history, bookmarks or downloads of [profileName], in the page's place. Choosing a visit
 * opens its address in the shown Tab ([onOpen]); choosing a bookmark opens its Pinned Tab
 * ([onOpenBookmark]). Either closes the panel.
 *
 * The content is one column, at most [PANEL_MAX_WIDTH] wide and centered, so rows stay readable
 * on a tablet. In it, text starts [PANEL_TEXT_INSET] in and each row's icon button ends
 * [PANEL_ICON_INSET] in, the same lines as a Tab row. [contentPadding] keeps the list clear of
 * what the layout has at the bottom edge.
 */
@Composable
fun LibraryPanel(
    panel: Panel,
    library: LibraryUi,
    profileName: String,
    onOpen: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    /** The Profile's Folders, which group the bookmarks. */
    pins: PinsUi = PinsUi(),
    /** Opens a bookmark as its Pinned Tab. */
    onOpenBookmark: (Bookmark) -> Unit = { onOpen(it.url) },
) {
    var confirmClear by remember { mutableStateOf(false) }
    val history = if (panel == Panel.History) rememberHistoryState(library) else null
    val title = when (panel) {
        Panel.History -> R.string.history
        Panel.Bookmarks -> R.string.bookmarks
        Panel.ReadingList -> R.string.reading_list
        Panel.Downloads -> R.string.downloads
        Panel.Settings -> R.string.settings
        Panel.SiteRules -> R.string.site_rules
        Panel.LinkWrappers -> R.string.link_wrappers
        Panel.SiteSettings -> R.string.site_settings
        Panel.Extensions, Panel.Extension -> R.string.extensions
        Panel.Translations -> R.string.translations
    }
    PanelFrame(
        tag = "panel-${panel.name}",
        title = stringResource(title),
        subtitle = profileName,
        onClose = onClose,
        modifier = modifier,
        action = {
            if (history != null && (history.hasHistory || library.recentlyClosed.isNotEmpty())) {
                TextButton(onClick = { confirmClear = true }, modifier = Modifier.testTag("clear-history")) {
                    Text(stringResource(R.string.clear_history))
                }
            }
        },
    ) {
                when (panel) {
                    Panel.History -> HistoryList(
                        state = checkNotNull(history),
                        recentlyClosed = library.recentlyClosed,
                        otherTabs = library.otherTabs,
                        onOpen = onOpen,
                        onDeleteVisits = library.deleteVisits,
                        onDeletePage = library.deletePage,
                        onDeleteSite = library.deleteSite,
                        onReopen = {
                            library.reopenClosed(it)
                            onClose()
                        },
                        contentPadding = contentPadding,
                        actions = library.pageActions,
                        onShown = onClose,
                    )
                    Panel.Bookmarks -> BookmarkList(library.bookmarks, pins, onOpenBookmark, library.deleteBookmark, contentPadding, library.pageActions, onShown = onClose, onDeleteSeveral = library.deleteBookmarks)
                    Panel.Downloads -> DownloadList(library, contentPadding)
                    // These have their own panels (SettingsPanel, SiteRulesPanel, LinkWrappersPanel).
                    Panel.Settings, Panel.SiteRules, Panel.LinkWrappers, Panel.SiteSettings, Panel.Extensions, Panel.Extension, Panel.ReadingList, Panel.Translations -> Unit
                }
    }

    if (confirmClear) {
        var range by remember { mutableStateOf(HistoryRange.Everything) }
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.clear_history_title, profileName)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    HistoryRangeChoice(range) { range = it }
                    Text(stringResource(R.string.clear_history_body), modifier = Modifier.padding(top = 8.dp))
                    // The open pages load again, so no visited link keeps its color (SPEC, "Clear browsing data").
                    Text(stringResource(R.string.clear_history_pages_note), modifier = Modifier.padding(top = 8.dp).testTag("clear-history-pages-note"))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        library.clearHistory(range)
                        confirmClear = false
                    },
                    modifier = Modifier.testTag("confirm-clear-history"),
                ) { Text(stringResource(R.string.clear_history), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/**
 * The frame every panel shares: one column, at most [PANEL_MAX_WIDTH] wide and centered, with a
 * header (title, what it belongs to, an optional action, close) above the [content]. A panel
 * reached from another one has [onBack], which leads there again: its arrow starts on the text
 * line, and the title follows it.
 */
@Composable
fun PanelFrame(
    tag: String,
    title: String,
    subtitle: String?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    action: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    Surface(modifier.fillMaxSize().testTag(tag)) {
        Box(contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = PANEL_MAX_WIDTH).padding(horizontal = PANEL_GUTTER)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        // Above the list: Compose takes what a later sibling covers out of a
                        // control's bounds for TalkBack, and a list scrolled under the header
                        // would cut the close button there.
                        .zIndex(1f)
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .padding(start = if (onBack != null) PANEL_ICON_INSET else PANEL_TEXT_INSET, end = PANEL_ICON_INSET),
                ) {
                    if (onBack != null) {
                        IconButton(onClick = onBack, modifier = Modifier.padding(end = 4.dp).testTag("panel-back")) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                        if (subtitle != null) {
                            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    action()
                    IconButton(onClick = onClose, modifier = Modifier.testTag("close-panel")) {
                        Icon(Icons.Filled.Close, stringResource(R.string.close))
                    }
                }
                content()
            }
        }
    }
}

/** [items], newest first, under a heading for each day [dayOf] puts them in, as the history shows its visits. */
@Composable
private fun <T> PanelList(
    items: List<T>,
    key: (T) -> Any,
    dayOf: (T) -> Long,
    emptyText: Int,
    contentPadding: PaddingValues,
    row: @Composable (T) -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val days = remember(items, zone) { dayRows(items, zone, dayOf) }
    val today = rememberToday(zone)
    if (items.isEmpty()) {
        Text(
            stringResource(emptyText),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = PANEL_TEXT_INSET, vertical = 48.dp),
        )
    } else {
        LazyColumn(contentPadding = contentPadding, modifier = Modifier.testTag("panel-list")) {
            items(
                days,
                key = {
                    when (it) {
                        is DayRow.Day -> "day-${it.date}"
                        is DayRow.Item -> key(it.item)
                    }
                },
            ) {
                when (it) {
                    is DayRow.Day -> PanelHeading(dayName(it.date, today, zone))
                    is DayRow.Item -> row(it.item)
                }
            }
        }
    }
}

/**
 * A page or file in a panel list: its title, then its site and [detail]. A tap opens it, unless
 * it isn't [enabled] yet, and the button at the end removes it.
 */
@Composable
internal fun PanelRow(
    title: String,
    url: String,
    detail: String?,
    deleteLabel: Int,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    deleteIcon: ImageVector = Icons.Filled.Delete,
    enabled: Boolean = true,
    /** Another button, before the one that removes the row. */
    extra: (@Composable () -> Unit)? = null,
    /** What the remove button offers, in a menu, instead of removing the row at once. It closes the menu with the function it gets. */
    deleteMenu: (@Composable (close: () -> Unit) -> Unit)? = null,
    /** What holding the row, its right click or a screen reader's actions offer, in a menu. */
    actions: List<RowAction> = emptyList(),
    /** Whether the row is picked while its list selects several, or null while it doesn't. A tap then picks it or leaves it. */
    checked: Boolean? = null,
    onToggle: () -> Unit = {},
    /** Whether the row starts with its site's icon, or its letter, as a Tab's row does (SPEC, "Site icons"). */
    siteIcon: Boolean = false,
) {
    val host = displayHost(url)
    val name = title.ifBlank { host.ifEmpty { url } }
    var held by remember { mutableStateOf(false) }
    val labels = actions.map { stringResource(it.label) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .then(
                if (checked != null) {
                    Modifier.selectionToggle(checked, onToggle)
                } else if (actions.isEmpty() || !enabled) {
                    Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onOpen)
                } else {
                    Modifier
                        .holdForMenu(onMenu = { held = true }, onClick = onOpen)
                        .semantics { customActions = actions.mapIndexed { at, action -> CustomAccessibilityAction(labels[at]) { action.run(); true } } }
                },
            )
            .testTag("panel-row"),
    ) {
        if (actions.isNotEmpty() && checked == null) {
            DropdownMenu(expanded = held, onDismissRequest = { held = false }) {
                actions.forEach { action -> HoldMenuItem(action.label, action.tag, action.icon, close = { held = false }, onClick = action.run) }
            }
        }
        if (siteIcon) SiteIcon(url, Modifier.padding(start = PANEL_TEXT_INSET))
        Column(
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.weight(1f).padding(start = PANEL_TEXT_INSET, top = 8.dp, bottom = 8.dp),
        ) {
            Text(name, style = MaterialTheme.typography.bodyMedium.titleDirection(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val second = details(host.takeIf { it != name }, detail)
            if (second.isNotEmpty()) {
                Text(
                    second,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    // Two lines, so large text still shows how far a download has got.
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (checked != null) return@Row SelectionMark(checked)
        extra?.invoke()
        Box {
            var menu by remember { mutableStateOf(false) }
            IconButton(onClick = { if (deleteMenu != null) menu = true else onDelete() }, modifier = Modifier.padding(end = PANEL_ICON_INSET)) {
                Icon(deleteIcon, stringResource(deleteLabel, name))
            }
            if (deleteMenu != null) DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) { deleteMenu { menu = false } }
        }
    }
}

/**
 * The Profile's downloads with where each stands. The running ones are asked again every second while the list shows.
 * A tap opens a finished file. The row's button stops a running download, or offers to take a
 * finished one off the list or delete its file. A running file from the web can be paused, and a
 * paused or failed one has "Resume" or "Retry".
 */
@Composable
private fun DownloadList(library: LibraryUi, contentPadding: PaddingValues) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var statuses by remember { mutableStateOf(emptyMap<Long, DownloadStatus>()) }
    var cantOpen by remember { mutableStateOf(false) }
    var cantDelete by remember { mutableStateOf(false) }
    // Counts the retries and pauses, so the list is asked again after one.
    var retries by remember { mutableIntStateOf(0) }
    LaunchedEffect(library.downloads, retries, library.downloadsRetried) {
        statuses = library.downloadStatuses(library.downloads)
        // Only a running download changes by itself: a finished, failed or gone one changes after
        // a tap or a retry, which asks about the whole list again. Asking each second about only
        // the running ones spares a query per file.
        while (statuses.values.any { it is DownloadStatus.Running }) {
            delay(1_000)
            statuses = statuses + library.downloadStatuses(library.downloads.filter { statuses[it.id] is DownloadStatus.Running })
        }
    }
    // Finds a file by the words of its name and address, in any order, as the history's search does.
    var query by rememberDraft(LocalKeepDrafts.current) { "" }
    val words = SearchText.words(query)
    val shown = if (words.isEmpty()) library.downloads else library.downloads.filter { download -> SearchText.fold(download.fileName + "\n" + download.url).let { text -> words.all(text::contains) } }
    if (library.downloads.isNotEmpty()) PanelSearchField(query, { query = it }, R.string.search_downloads, "downloads-search")
    PanelList(items = shown, key = { it.id }, dayOf = Download::startedAt, emptyText = if (words.isEmpty()) R.string.downloads_empty else R.string.downloads_no_match, contentPadding = contentPadding) { download ->
        val status = statuses[download.id]
        val running = status is DownloadStatus.Running
        val paused = status.failure == Failure.Paused
        val state = when (status) {
            is DownloadStatus.Running ->
                status.fraction?.let { stringResource(R.string.download_running_percent, (it * 100).toInt()) } ?: stringResource(R.string.download_running)
            is DownloadStatus.Done -> Formatter.formatShortFileSize(context, status.bytes)
            is DownloadStatus.Failed -> stringResource(
                when (status.why) {
                    Failure.Paused -> R.string.download_paused
                    Failure.NoSpace -> R.string.download_no_space
                    Failure.Network -> R.string.download_connection_lost
                    Failure.Unknown -> R.string.download_failed
                },
            )
            DownloadStatus.Gone -> stringResource(R.string.download_gone)
            null -> null
        }
        // A running file says how much of how much it has, and a stopped one how much it keeps,
        // which Resume or Retry goes on from.
        val got = when (status) {
            is DownloadStatus.Running -> status.written.takeIf { it > 0 }?.let { written ->
                val so = Formatter.formatShortFileSize(context, written)
                if (status.size > 0) stringResource(R.string.download_of_size, so, Formatter.formatShortFileSize(context, status.size)) else stringResource(R.string.download_so_far, so)
            }
            is DownloadStatus.Failed -> status.written.takeIf { it > 0 }?.let { written ->
                val so = Formatter.formatShortFileSize(context, written)
                if (status.size > 0) stringResource(R.string.download_of_size, so, Formatter.formatShortFileSize(context, status.size)) else stringResource(R.string.download_so_far, so)
            }
            else -> null
        }
        PanelRow(
            title = download.fileName,
            url = download.url,
            detail = details(state, got, DateUtils.formatDateTime(context, download.startedAt, DateUtils.FORMAT_SHOW_TIME)),
            deleteLabel = if (running) R.string.cancel_download else R.string.remove_download,
            deleteIcon = if (running) Icons.Filled.Close else Icons.Filled.Delete,
            enabled = status is DownloadStatus.Done,
            onOpen = { if (!library.openDownload(download)) cantOpen = true },
            onDelete = { library.removeDownload(download) },
            deleteMenu = if (status !is DownloadStatus.Done || download.fileUri == null) null else { close ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.remove_from_list)) },
                    onClick = { close(); library.removeDownload(download) },
                    modifier = Modifier.testTag("remove-from-list"),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.delete_file)) },
                    onClick = {
                        close()
                        scope.launch { if (!library.deleteDownload(download)) cantDelete = true }
                    },
                    modifier = Modifier.testTag("delete-file"),
                )
            },
            extra = when {
                running && download.webFile && download.fileUri != null -> {
                    {
                        IconButton(onClick = { library.pauseDownload(download); retries++ }, modifier = Modifier.testTag("pause-download")) {
                            Icon(JrnyIcons.Pause, stringResource(R.string.pause_download, download.fileName))
                        }
                    }
                }
                status is DownloadStatus.Failed -> {
                    {
                        IconButton(onClick = { library.retryDownload(download); retries++ }, modifier = Modifier.testTag("retry-download")) {
                            if (paused) {
                                Icon(Icons.Filled.PlayArrow, stringResource(R.string.resume_download, download.fileName))
                            } else {
                                Icon(Icons.Filled.Refresh, stringResource(R.string.retry_download, download.fileName))
                            }
                        }
                    }
                }
                else -> null
            },
        )
    }
    if (cantOpen || cantDelete) {
        AlertDialog(
            onDismissRequest = { cantOpen = false; cantDelete = false },
            text = { Text(stringResource(if (cantOpen) R.string.cant_open_file else R.string.download_cant_delete)) },
            confirmButton = { TextButton(onClick = { cantOpen = false; cantDelete = false }) { Text(stringResource(R.string.ok)) } },
        )
    }
}

/** The panel's column is at most this wide, centered. */
private val PANEL_MAX_WIDTH = 720.dp

/** Between the panel's column and the edges of its place. */
private val PANEL_GUTTER = 8.dp

/** Where text starts inside the column. */
val PANEL_TEXT_INSET = 16.dp

/** Where a 48dp icon-button slot starts or ends inside the column, so its icon sits 16dp in. */
val PANEL_ICON_INSET = 4.dp
