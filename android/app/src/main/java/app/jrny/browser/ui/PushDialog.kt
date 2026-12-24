package app.jrny.browser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.push.Distributor

/** What the Settings row says push uses: Off, or the distributor's name. */
@Composable
internal fun pushLabel(chosen: String?, distributors: List<Distributor>): String =
    distributors.firstOrNull { it.packageName == chosen }?.label ?: stringResource(R.string.push_off)

/**
 * Turns push on with a distributor app, or off, and chooses the Profiles whose sites may push
 * (SPEC, "Push"). Says what the distributor's server learns. With no distributor installed, it
 * says to install one; Okapi suggests none of its own.
 */
@Composable
internal fun PushDialog(
    chosen: String?,
    distributors: List<Distributor>,
    profiles: List<Profile>,
    onChoose: (String?, Set<ProfileId>) -> Unit,
    onDismiss: () -> Unit,
) {
    var distributor by remember { mutableStateOf(chosen?.takeIf { name -> distributors.any { it.packageName == name } }) }
    var pushing by remember { mutableStateOf(profiles.filter { it.push }.map { it.id }.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("push-dialog"),
        title = { Text(stringResource(R.string.push)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.push_dialog_body), style = MaterialTheme.typography.bodyMedium)
                Column(Modifier.selectableGroup().padding(top = 8.dp)) {
                    (listOf<Distributor?>(null) + distributors).forEach { option ->
                        val name = option?.packageName
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(selected = distributor == name, role = Role.RadioButton) {
                                    distributor = name
                                    // Turned on, push starts in the Profiles chosen before, or in every one.
                                    if (name != null && pushing.isEmpty()) pushing = profiles.map { it.id }.toSet()
                                }
                                .testTag("push-${name ?: "off"}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RadioButton(selected = distributor == name, onClick = null)
                            Text(option?.label ?: stringResource(R.string.push_off))
                        }
                    }
                }
                if (distributors.isEmpty()) {
                    Text(stringResource(R.string.push_no_distributor), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("push-none"))
                }
                if (distributor != null) {
                    Text(stringResource(R.string.push_profiles), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
                    profiles.forEach { profile ->
                        val on = profile.id in pushing
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(value = on, role = Role.Checkbox) { pushing = if (it) pushing + profile.id else pushing - profile.id }
                                .testTag("push-profile-${profile.id.value}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Checkbox(checked = on, onCheckedChange = null)
                            Text(profile.name)
                        }
                    }
                    Text(
                        stringResource(R.string.push_locked),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp).testTag("push-locked"),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onChoose(distributor, pushing) }, modifier = Modifier.testTag("push-save")) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
