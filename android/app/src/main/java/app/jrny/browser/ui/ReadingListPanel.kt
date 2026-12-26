package app.jrny.browser.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.library.ReadingItem
import app.jrny.browser.tab.displayHost

/**
 * The Active Profile's reading list, in the page's place (SPEC, "Reading list"): "Unread", then
 * "Read", each newest first. A tap opens the page in the shown Tab and marks it read; the row's
 * buttons mark it read or unread and remove it.
 */
@Composable
fun ReadingListPanel(
    items: List<ReadingItem>,
    profileName: String,
    onOpen: (ReadingItem) -> Unit,
    onSetRead: (ReadingItem, Boolean) -> Unit,
    onDelete: (ReadingItem) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    /** What a held page offers. */
    actions: PageActions = PageActions(),
) {
    PanelFrame(tag = "panel-ReadingList", title = stringResource(R.string.reading_list), subtitle = profileName, onClose = onClose, modifier = modifier) {
        if (items.isEmpty()) {
            Text(
                stringResource(R.string.reading_list_empty),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = PANEL_TEXT_INSET, vertical = 48.dp).testTag("reading-list-empty"),
            )
            return@PanelFrame
        }
        val (read, unread) = items.partition { it.isRead }
        LazyColumn(contentPadding = contentPadding, modifier = Modifier.testTag("panel-list")) {
            for ((label, group) in listOf(R.string.reading_list_unread to unread, R.string.reading_list_read to read)) {
                if (group.isEmpty()) continue
                item(key = "label-$label") {
                    Text(
                        stringResource(label),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = PANEL_TEXT_INSET, end = PANEL_TEXT_INSET, top = 16.dp, bottom = 8.dp).semantics { heading() },
                    )
                }
                items(group, key = { it.id }) { item ->
                    val name = item.title.ifBlank { displayHost(item.url).ifEmpty { item.url } }
                    PanelRow(
                        title = item.title,
                        url = item.url,
                        detail = when {
                            item.savedPage -> stringResource(R.string.reading_list_saved_page)
                            item.savedCopy -> stringResource(R.string.reading_list_saved_copy)
                            else -> null
                        },
                        deleteLabel = R.string.reading_list_remove,
                        onOpen = { onOpen(item) },
                        onDelete = { onDelete(item) },
                        actions = pageRowActions(item.url, item.title, actions, onClose),
                        extra = {
                            IconButton(onClick = { onSetRead(item, !item.isRead) }, modifier = Modifier.testTag("reading-mark")) {
                                Icon(
                                    if (item.isRead) JrnyIcons.MarkUnread else Icons.Filled.CheckCircle,
                                    stringResource(if (item.isRead) R.string.reading_list_mark_unread else R.string.reading_list_mark_read, name),
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}
