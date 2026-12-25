package app.jrny.browser.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.jrny.browser.R

/**
 * Asks before "Close Tabs after 30 days" closes [count] Tabs at once (SPEC, "Inactive Tabs"):
 * Recently closed keeps only each Profile's latest 10, so the others can't come back.
 */
@Composable
fun CloseOldTabsDialog(count: Int, onClose: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("close-old-tabs-dialog"),
        title = { Text(stringResource(R.string.close_old_tabs_confirm_title)) },
        text = { Text(stringResource(R.string.close_old_tabs_confirm_body, count)) },
        confirmButton = {
            TextButton(onClick = onClose, modifier = Modifier.testTag("close-old-tabs-confirm")) { Text(stringResource(R.string.close_old_tabs_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
