package app.jrny.browser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import app.jrny.browser.R

/**
 * The label over the Inactive Tabs (SPEC, "Inactive Tabs"): how many there are, a tap that shows
 * or hides them, and "Close all".
 */
@Composable
fun InactiveLabel(count: Int, expanded: Boolean, onToggle: () -> Unit, onCloseAll: () -> Unit) {
    val state = stringResource(if (expanded) R.string.folder_expanded else R.string.folder_collapsed)
    SectionLabel(
        pluralStringResource(R.plurals.inactive_tabs, count, count),
        modifier = Modifier
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = state }
            .testTag("inactive-label"),
    ) {
        Icon(
            if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onCloseAll, modifier = Modifier.padding(end = LIST_ICON_INSET).testTag("close-inactive")) {
            Text(stringResource(R.string.close_all))
        }
    }
}
