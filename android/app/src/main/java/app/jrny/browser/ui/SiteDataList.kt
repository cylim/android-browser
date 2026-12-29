package app.jrny.browser.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.jrny.browser.R

/**
 * The sites that keep cookies or site data in the Profile, under a heading, each with Clear
 * (SPEC, "Site permissions and Site settings"). [onClear] asks first, as the connection sheet does.
 */
fun LazyListScope.siteDataItems(sites: List<String>, onClear: (String) -> Unit) {
    if (sites.isEmpty()) return
    item(key = "site-data-heading") {
        Text(
            stringResource(R.string.site_data_sites),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = PANEL_TEXT_INSET, end = PANEL_TEXT_INSET, top = 24.dp, bottom = 8.dp).semantics { heading() },
        )
    }
    items(sites, key = { "site-data:$it" }) { site ->
        val clear = stringResource(R.string.clear_site_data_of, site)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = PANEL_TEXT_INSET, end = 8.dp).testTag("site-data-$site"),
        ) {
            Text(
                labelsInOrder(site),
                style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { onClear(site) }, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = clear }.testTag("clear-site-data-$site")) {
                Text(stringResource(R.string.clear))
            }
        }
    }
}

/** Asks before [site]'s cookies and site data go from the Profile, as the connection sheet does. */
@Composable
fun ClearSiteDataDialog(site: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("clear-site-data-dialog"),
        title = { Text(stringResource(R.string.clear_site_data_title, site)) },
        text = { Text(stringResource(R.string.clear_site_data_body, site)) },
        confirmButton = { TextButton(onClick = onConfirm, modifier = Modifier.testTag("confirm-clear-site-data")) { Text(stringResource(R.string.clear)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
