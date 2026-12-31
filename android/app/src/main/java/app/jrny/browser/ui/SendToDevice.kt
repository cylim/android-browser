package app.jrny.browser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.sync.SyncDevice

/** The other devices that sync, each with when it last synced, to send the shown page to one of them as a Tab (SPEC, "Sync"). */
@Composable
fun SendToDeviceDialog(devices: List<SyncDevice>, onSend: (SyncDevice) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.send_to_device)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                devices.forEach { device ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { onSend(device) }
                            .padding(vertical = 8.dp)
                            .testTag("send-to-${device.id}"),
                    ) {
                        Icon(JrnyIcons.Devices, contentDescription = null, modifier = Modifier.padding(end = 16.dp))
                        Column {
                            // In the text color, not the dialog's grey for body text, so it reads as a choice to tap.
                            Text(device.name.ifBlank { stringResource(R.string.sync_another_device) }, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                            // When it last synced, so a device that no longer does, or two of one name, can be told apart.
                            Text(syncedAgo(device.lastSynced), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        modifier = Modifier.testTag("send-to-device-dialog"),
    )
}
