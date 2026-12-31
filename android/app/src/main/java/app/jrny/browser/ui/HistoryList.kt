package app.jrny.browser.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import app.jrny.browser.tab.displayHost
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.library.Visit
import app.jrny.browser.tab.ClosedTab
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.DropdownMenuItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A row of a list by day, as the history and the downloads: a day's heading, or an item under it. */
sealed interface DayRow<out T> {
    /** The day [date], in the device's time zone. */
    data class Day(val date: LocalDate) : DayRow<Nothing>

    data class Item<out T>(val item: T) : DayRow<T>
}

/** How long from [now] until the next day starts in [zone], at least a second. */
fun millisToNextDay(now: Instant, zone: ZoneId): Long {
    val next = now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()
    return maxOf(1_000L, next.toEpochMilli() - now.toEpochMilli())
}

/** [items], newest first by [at], with a [DayRow.Day] before the first item of each day in [zone]. */
fun <T> dayRows(items: List<T>, zone: ZoneId, at: (T) -> Long): List<DayRow<T>> {
    var day: LocalDate? = null
    return buildList {
        items.forEach { item ->
            val date = Instant.ofEpochMilli(at(item)).atZone(zone).toLocalDate()
            if (date != day) add(DayRow.Day(date))
            day = date
            add(DayRow.Item(item))
        }
    }
}

/** Today in [zone], which moves on at midnight while the list stays open, so "Today" and "Yesterday" do too. */
@Composable
internal fun rememberToday(zone: ZoneId): LocalDate {
    val today by produceState(LocalDate.now(zone), zone) {
        while (true) {
            delay(millisToNextDay(Instant.now(), zone))
            value = LocalDate.now(zone)
        }
    }
    return today
}

/**
 * What the history panel shows: the text searched for, and the visits that match, read
 * [HISTORY_PAGE] more at a time as the list nears its end. [visits] is null until the first read.
 */
class HistoryState {
    var query by mutableStateOf("")
    var limit by mutableIntStateOf(HISTORY_PAGE)
    var visits: List<Visit>? by mutableStateOf(null)

    /** [visits] under their days, worked out beside the main thread, as 50,000 visits take a while. */
    var days: List<DayRow<Visit>> by mutableStateOf(emptyList())

    /** True when the history has visits, or a search is under way: "Clear history" is offered then. */
    val hasHistory: Boolean get() = query.isNotEmpty() || !visits.isNullOrEmpty()
}

/**
 * Follows [LibraryUi.history] for the search and limit in a [HistoryState]. A new search starts
 * again at one page; a higher limit reads on from where the list ends. The list keeps what it
 * shows until the next read arrives.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
fun rememberHistoryState(library: LibraryUi): HistoryState {
    val state = remember { HistoryState() }
    val source = library.history
    LaunchedEffect(source) {
        snapshotFlow { state.query }
            .flatMapLatest { text -> source(text, snapshotFlow { state.limit }).rereadAtMostEvery(HISTORY_REREAD_MS) }
            .distinctUntilChanged()
            .collect { visits ->
                state.days = withContext(Dispatchers.Default) { dayRows(visits, ZoneId.systemDefault(), Visit::visitedAt) }
                state.visits = visits
            }
    }
    return state
}

/**
 * The Profile's history (SPEC, "Browsing features"): a search field, "Recently closed" while
 * nothing is searched for, then every kept visit under the day it was made, newest first, each
 * with its time. Choosing a visit opens it in the shown Tab.
 */
@Composable
fun HistoryList(
    state: HistoryState,
    recentlyClosed: List<ClosedTab>,
    /** The Profile's Tabs open on other devices (SPEC, "Sync"), newest device first. */
    otherTabs: List<app.jrny.browser.sync.DeviceTabs>,
    onOpen: (String) -> Unit,
    /** Removes visits, one or several picked together. */
    onDeleteVisits: (List<Visit>) -> Unit,
    onDeletePage: (Visit) -> Unit,
    /** Removes every visit to a site and its subdomains, once the person has said so. */
    onDeleteSite: (String) -> Unit = {},
    onReopen: (ClosedTab) -> Unit,
    contentPadding: PaddingValues,
    /** What a held visit or other device's Tab offers. */
    actions: PageActions = PageActions(),
    /** A page shows in a Private Tab: the panel closes. */
    onShown: () -> Unit = {},
) {
    val visits = state.visits ?: return
    val zone = ZoneId.systemDefault()
    val selection = remember { VisitSelection() }
    var removingSite by rememberSaveable { mutableStateOf<String?>(null) }
    removingSite?.let { site ->
        RemoveSiteDialog(site, onRemove = { removingSite = null; onDeleteSite(site) }, onDismiss = { removingSite = null })
    }
    // While it selects, only visits are listed: they are what can be picked.
    val closed = recentlyClosed.takeIf { state.query.isEmpty() && !selection.active }.orEmpty()
    val others = otherTabs.takeIf { state.query.isEmpty() && !selection.active }.orEmpty()
    val days = state.days
    val today = rememberToday(zone)
    val list = rememberLazyListState()
    // Near the end of what was read, and the database may hold more: read the next page.
    LaunchedEffect(list, visits.size) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (visits.size >= state.limit && last >= list.layoutInfo.totalItemsCount - HISTORY_PAGE / 4) state.limit += HISTORY_PAGE
        }
    }
    PanelSearchField(state.query, { state.query = it; state.limit = HISTORY_PAGE }, R.string.search_history, "history-search")
    if (selection.active) VisitSelectionBar(selection, visits, onDeleteVisits)
    if (visits.isEmpty() && closed.isEmpty() && others.isEmpty()) {
        Text(
            stringResource(if (state.query.isEmpty()) R.string.history_empty else R.string.history_no_match),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = PANEL_TEXT_INSET, vertical = 48.dp).testTag("history-empty"),
        )
        return
    }
    LazyColumn(state = list, contentPadding = contentPadding, modifier = Modifier.testTag("panel-list")) {
        others.forEachIndexed { index, device ->
            item(key = "heading-device-$index") {
                val name = device.device.ifBlank { stringResource(R.string.sync_another_device) }
                // Two devices of one name, as a phone set up again beside its old file, are told apart by when they synced.
                PanelHeading(
                    if (others.count { it.device == device.device } > 1) stringResource(R.string.sync_other_tabs_when, name, ago(device.writtenAt)) else stringResource(R.string.sync_other_tabs, name),
                    tag = "other-tabs-heading",
                )
            }
            items(device.tabs.size, key = { "device-$index-$it" }) { at ->
                val tab = device.tabs[at]
                PanelRow(
                    title = tab.title,
                    url = tab.url,
                    detail = null,
                    deleteLabel = R.string.open_app,
                    deleteIcon = Icons.AutoMirrored.Filled.ArrowForward,
                    onOpen = { onOpen(tab.url) },
                    onDelete = { onOpen(tab.url) },
                    actions = pageRowActions(tab.url, tab.title, actions, onShown),
                    siteIcon = true,
                )
            }
        }
        if (closed.isNotEmpty()) {
            item(key = "heading-closed") { PanelHeading(stringResource(R.string.recently_closed)) }
            items(closed, key = { "closed-${it.id}" }) { tab ->
                PanelRow(
                    title = tab.title,
                    url = tab.url,
                    detail = null,
                    deleteLabel = R.string.reopen_tab,
                    deleteIcon = Icons.Filled.Add,
                    onOpen = { onReopen(tab) },
                    onDelete = { onReopen(tab) },
                    siteIcon = true,
                )
            }
        }
        items(
            days,
            key = {
                when (it) {
                    is DayRow.Day -> "day-${it.date}"
                    is DayRow.Item -> it.item.id
                }
            },
        ) { row ->
            when (row) {
                is DayRow.Day -> PanelHeading(dayName(row.date, today, zone))
                is DayRow.Item -> PanelRow(
                    title = row.item.title,
                    url = row.item.url,
                    detail = DateUtils.formatDateTime(LocalContext.current, row.item.visitedAt, DateUtils.FORMAT_SHOW_TIME),
                    deleteLabel = R.string.delete_from_history,
                    siteIcon = true,
                    onOpen = { onOpen(row.item.url) },
                    onDelete = { onDeleteVisits(listOf(row.item)) },
                    actions = pageRowActions(row.item.url, row.item.title, actions, onShown) +
                        RowAction(R.string.select_visits, "row-select-visits", Icons.Filled.Check) { selection.start(row.item) },
                    deleteMenu = { close ->
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.remove_visit)) },
                            onClick = { close(); onDeleteVisits(listOf(row.item)) },
                            modifier = Modifier.testTag("remove-visit"),
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.remove_page_visits)) },
                            onClick = { close(); onDeletePage(row.item) },
                            modifier = Modifier.testTag("remove-page-visits"),
                        )
                        displayHost(row.item.url).takeIf { it.isNotEmpty() }?.let { site ->
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.remove_site_visits)) },
                                onClick = { close(); removingSite = site },
                                modifier = Modifier.testTag("remove-site-visits"),
                            )
                        }
                        // The keyboard reaches this button, and picks several visits from here.
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.select_visits)) },
                            onClick = { close(); selection.start(row.item) },
                            modifier = Modifier.testTag("select-visits"),
                        )
                    },
                    checked = selection.checked(row.item),
                    onToggle = { selection.toggle(row.item) },
                )
            }
        }
    }
}

/** The one question before every visit to [site] goes: it can't be undone. */
@Composable
private fun RemoveSiteDialog(site: String, onRemove: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("remove-site-dialog"),
        title = { Text(stringResource(R.string.remove_site_visits_title, site)) },
        // An IP address has no subdomains to name.
        text = { Text(stringResource(if (isIpAddress(site)) R.string.remove_address_visits_body else R.string.remove_site_visits_body, site)) },
        confirmButton = {
            TextButton(onClick = onRemove, modifier = Modifier.testTag("confirm-remove-site")) { Text(stringResource(R.string.remove_selected)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** "Today", "Yesterday", or the date with its weekday, and its year when it isn't this year. */
@Composable
internal fun dayName(date: LocalDate, today: LocalDate, zone: ZoneId): String {
    return when (date) {
        today -> stringResource(R.string.history_today)
        today.minusDays(1) -> stringResource(R.string.history_yesterday)
        else -> DateUtils.formatDateTime(
            LocalContext.current,
            date.atStartOfDay(zone).toInstant().toEpochMilli(),
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_MONTH,
        )
    }
}

/** A heading in a panel's list, on the panel's text line. */
@Composable
internal fun PanelHeading(text: String, tag: String = "history-heading") {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        // Two lines, so "Tabs on <device>, synced <time>" keeps its time at a large font size.
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .padding(start = PANEL_TEXT_INSET, end = PANEL_TEXT_INSET, top = 24.dp, bottom = 8.dp)
            .semantics { heading() }
            .testTag(tag),
    )
}

/** A field at the top of a panel that narrows its list as the person types. Its button clears it. */
@Composable
internal fun PanelSearchField(query: String, onChange: (String) -> Unit, placeholder: Int, tag: String) {
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        placeholder = { Text(stringResource(placeholder)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = if (query.isEmpty()) null else {
            {
                IconButton(onClick = { onChange("") }, modifier = Modifier.testTag("$tag-clear")) {
                    Icon(Icons.Filled.Close, stringResource(R.string.clear_search))
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp).leftOutOfAutofill().testTag(tag),
    )
}

/** How many visits the history list reads at a time. */
const val HISTORY_PAGE = 200

/** How long the open history waits after a read before it reads the visits that came meanwhile. */
private const val HISTORY_REREAD_MS = 500L

/**
 * The reads of [this] Room flow, which reads again on each write to its table, a visit or a
 * title, at most one each [ms]: it waits after each, and Room keeps one signal for the writes
 * meanwhile. A new search or page count starts a new flow at once.
 */
private fun <T> Flow<T>.rereadAtMostEvery(ms: Long): Flow<T> = flow {
    collect {
        emit(it)
        delay(ms)
    }
}

/** Whether [host] is an IPv4 or IPv6 address rather than a name. */
internal fun isIpAddress(host: String): Boolean = ':' in host || host.split('.').let { parts -> parts.size == 4 && parts.all { it.isNotEmpty() && it.all(Char::isDigit) } }
