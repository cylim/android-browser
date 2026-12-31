package app.jrny.browser.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.library.Visit

/**
 * The visits picked in History while it selects several at once (SPEC, "History"), by their
 * ids. [ids] is null while it doesn't select. A screen reader hears each visit's row as a checkbox.
 */
@Stable
class VisitSelection {
    var ids: Set<Long>? by mutableStateOf(null)
        private set

    val active: Boolean get() = ids != null

    fun start(first: Visit) {
        ids = setOf(first.id)
    }

    fun toggle(visit: Visit) {
        ids = ids?.let { if (visit.id in it) it - visit.id else it + visit.id }
    }

    fun pick(visits: List<Visit>) {
        ids = visits.mapTo(mutableSetOf()) { it.id }
    }

    fun end() {
        ids = null
    }

    /** Whether [visit] is picked, or null while nothing is being selected. */
    fun checked(visit: Visit): Boolean? = ids?.let { visit.id in it }
}

/**
 * Above the history while it selects: how many visits are picked, "Done", "Select all" for every
 * visit the list shows, and "Remove", which asks first, as the visits can't come back. Back ends it.
 */
@Composable
fun VisitSelectionBar(selection: VisitSelection, visits: List<Visit>, onRemove: (List<Visit>) -> Unit) {
    val picked = visits.filter { selection.checked(it) == true }
    var asking by remember { mutableStateOf(false) }
    BackHandler(onBack = selection::end)
    Column(Modifier.fillMaxWidth().testTag("visit-selection-bar")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                pluralStringResource(R.plurals.visits_selected, picked.size, picked.size),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = PANEL_TEXT_INSET)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("visits-selected"),
            )
            TextButton(onClick = selection::end, modifier = Modifier.testTag("end-visit-selection")) { Text(stringResource(R.string.done)) }
        }
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton(onClick = { selection.pick(visits) }, enabled = picked.size < visits.size, modifier = Modifier.testTag("select-all-visits")) {
                Text(stringResource(R.string.select_all))
            }
            TextButton(onClick = { asking = true }, enabled = picked.isNotEmpty(), modifier = Modifier.testTag("remove-selected-visits")) {
                Text(stringResource(R.string.remove_selected))
            }
        }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            // The question is the dialog's title, as the site's question is.
            title = { Text(pluralStringResource(R.plurals.remove_visits_question, picked.size, picked.size)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        asking = false
                        onRemove(picked)
                        selection.end()
                    },
                    modifier = Modifier.testTag("confirm-remove-visits"),
                ) { Text(stringResource(R.string.remove_selected)) }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
