package app.jrny.browser.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.tab.DangerousSite

/**
 * What Safe Browsing reports a stopped site for (SPEC, "Error pages"), opened by "Details" on its
 * error page. "Visit anyway" takes no tap for a moment ([ArmedButton]) and lets the site through
 * for this one load only.
 */
@Composable
fun DangerDialog(site: DangerousSite, onVisit: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("danger-dialog"),
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.danger_title, site.host),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                Text(
                    stringResource(dangerTextOf(site.danger)),
                    modifier = Modifier.padding(bottom = 8.dp).testTag("danger-reason"),
                )
                Text(stringResource(R.string.danger_once), modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            ArmedButton(site, onClick = onVisit, modifier = Modifier.testTag("danger-visit")) {
                Text(stringResource(R.string.danger_visit), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("danger-cancel")) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/** What Safe Browsing reports a site for, in the person's words. */
internal fun dangerTextOf(danger: DangerousSite.Danger): Int = when (danger) {
    DangerousSite.Danger.Deceptive -> R.string.danger_phishing
    DangerousSite.Danger.Malware -> R.string.danger_malware
    DangerousSite.Danger.Unwanted -> R.string.danger_unwanted
}
