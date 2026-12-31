package app.jrny.browser.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.settings.SearchChoice
import app.jrny.browser.settings.Suggestion
import app.jrny.browser.tab.displayHost

/**
 * What the address field offers while the person types: the other search engines, for this one
 * search, then the Active Profile's open Tabs, under "Switch to Tab", then pages from its
 * bookmarks and history, then searches. Rows are 56dp; the icon starts 16dp in, on the layout's
 * text line, and the text follows 16dp after it. Each row's end button puts its text or address
 * into the field to go on typing, and a page from the history is removed from it with a long press.
 *
 * The list starts at the field: below it, or over a bar at the bottom, upward from the bar. What
 * is known at once comes first, and the search engine's rows, which can take seconds, join at the
 * far end, so no row moves under the finger. Held to less room than it needs, it ends on a whole
 * row ([endsOnWholeRow]).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SuggestionList(
    suggestions: List<Suggestion>,
    onChoose: (Suggestion) -> Unit,
    modifier: Modifier = Modifier,
    /** Puts the suggestion's text, or its address, into the field. */
    onFillIn: (Suggestion) -> Unit = {},
    /** Removes a page of the history from it, or null where nothing is (a Private Tab). */
    onForget: ((Suggestion) -> Unit)? = null,
    /** The engines a tap searches what is typed with, this once. Empty when what is typed isn't a search. */
    engines: List<SearchChoice> = emptyList(),
    onSearchWith: (SearchChoice) -> Unit = {},
    /** The list sits on a bar at the bottom, and starts there. */
    fromBottom: Boolean = false,
) {
    val state = rememberLazyListState()
    LazyColumn(modifier.endsOnWholeRow(state).testTag("suggestions"), state = state, reverseLayout = fromBottom) {
        // Next to the field, as they are known as soon as the text is.
        if (engines.isNotEmpty()) {
            val heading: @Composable () -> Unit = {
                Text(
                    stringResource(R.string.search_this_time_with),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp).semantics { heading() },
                )
            }
            val chips: @Composable () -> Unit = {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("search-engines"),
                ) {
                    items(engines, key = { it.key }) { engine ->
                        AssistChip(
                            onClick = { onSearchWith(engine) },
                            label = { Text(engine.label, maxLines = 1) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("search-with-${engine.keyword}"),
                        )
                    }
                }
            }
            // The heading stays above its engines when the list starts at the bottom.
            if (fromBottom) {
                item { chips() }
                item { heading() }
            } else {
                item { heading() }
                item { chips() }
            }
        }
        items(suggestions) { suggestion ->
            val page = suggestion.url
            val search = suggestion.engine?.let { stringResource(R.string.search_engine_for, it.label, suggestion.text) }
                ?: stringResource(R.string.search_for, suggestion.text)
            val switchLabel = stringResource(R.string.switch_to_tab)
            val siteLabel = stringResource(R.string.open_as_site)
            val forget = onForget?.takeIf { suggestion.kind == Suggestion.Kind.History }
            val forgetLabel = stringResource(R.string.remove_page_visits)
            var menu by remember(suggestion) { mutableStateOf(false) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .combinedClickable(role = Role.Button, onLongClick = forget?.let { { menu = true } }) { onChoose(suggestion) }
                    // A search says so to a screen reader; a page is read as its title and site,
                    // and an open Tab as "Switch to Tab" too.
                    .semantics(mergeDescendants = true) {
                        if (page == null) contentDescription = search
                        if (forget != null) customActions = listOf(CustomAccessibilityAction(forgetLabel) { forget(suggestion); true })
                    }
                    .padding(start = 16.dp)
                    .testTag("suggestion"),
            ) {
                Icon(
                    when (suggestion.kind) {
                        Suggestion.Kind.Search -> Icons.Filled.Search
                        Suggestion.Kind.Bookmark -> Icons.Filled.Star
                        Suggestion.Kind.History -> JrnyIcons.History
                        Suggestion.Kind.OpenTab -> JrnyIcons.Tab
                        Suggestion.Kind.Site -> JrnyIcons.Link
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(verticalArrangement = Arrangement.Center, modifier = Modifier.weight(1f).padding(start = 16.dp, top = 8.dp, bottom = 8.dp)) {
                    Text(suggestion.text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val host = displayHost(page).takeIf { it != suggestion.text }.orEmpty()
                    val under = when {
                        suggestion.kind == Suggestion.Kind.OpenTab -> details(switchLabel, host)
                        suggestion.kind == Suggestion.Kind.Site -> siteLabel
                        suggestion.engine != null -> suggestion.engine.label
                        else -> host
                    }
                    if (under.isNotEmpty()) {
                        Text(
                            under,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                // An open Tab is shown, not typed on.
                if (suggestion.kind != Suggestion.Kind.OpenTab) {
                    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
                    IconButton(onClick = { onFillIn(suggestion) }, modifier = Modifier.padding(end = 4.dp).testTag("suggestion-fill-in")) {
                        Icon(
                            JrnyIcons.FillIn,
                            stringResource(R.string.fill_in, page ?: suggestion.text),
                            modifier = if (mirrored) Modifier.scale(scaleX = -1f, scaleY = 1f) else Modifier,
                        )
                    }
                } else {
                    Box(Modifier.padding(end = 16.dp))
                }
                if (forget != null) {
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(forgetLabel) },
                            onClick = {
                                menu = false
                                forget(suggestion)
                            },
                            modifier = Modifier.testTag("suggestion-forget"),
                        )
                    }
                }
            }
        }
    }
}
