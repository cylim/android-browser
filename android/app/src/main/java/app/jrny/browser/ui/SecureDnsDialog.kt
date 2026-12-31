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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.settings.DnsProvider
import app.jrny.browser.settings.SecureDns

/** What the Settings row says Secure DNS uses: Off, a provider's name, or the custom address's host. */
@Composable
internal fun secureDnsLabel(dns: SecureDns): String = when (dns.provider) {
    DnsProvider.Off -> stringResource(R.string.secure_dns_off)
    DnsProvider.Custom -> dns.address?.let { java.net.URI(it).host } ?: stringResource(R.string.secure_dns_off)
    else -> dns.provider.label
}

/**
 * Chooses who answers the engine's DNS questions over https, or none (SPEC, "Secure DNS"). A
 * custom resolver needs an `https` address; "Only use secure DNS" leaves out the network's own
 * resolver.
 */
@Composable
internal fun SecureDnsDialog(current: SecureDns, onChoose: (SecureDns) -> Unit, onDismiss: () -> Unit) {
    var provider by remember { mutableStateOf(current.provider) }
    var custom by remember { mutableStateOf(current.customAddress) }
    var strict by remember { mutableStateOf(current.strict) }
    val chosen = SecureDns(provider, custom.trim(), strict)
    val customWrong = provider == DnsProvider.Custom && chosen.address == null
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("secure-dns-dialog"),
        title = { Text(stringResource(R.string.secure_dns)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.secure_dns_dialog_body), style = MaterialTheme.typography.bodyMedium)
                Column(Modifier.selectableGroup().padding(top = 8.dp)) {
                    DnsProvider.entries.forEach { option ->
                        val label = when (option) {
                            DnsProvider.Off -> stringResource(R.string.secure_dns_off)
                            DnsProvider.Custom -> stringResource(R.string.secure_dns_custom)
                            else -> option.label
                        }
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(selected = provider == option, role = Role.RadioButton) { provider = option }
                                .testTag("dns-${option.name}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RadioButton(selected = provider == option, onClick = null)
                            Text(label)
                        }
                    }
                }
                if (provider == DnsProvider.Custom) {
                    OutlinedTextField(
                        value = custom,
                        onValueChange = { custom = it },
                        modifier = Modifier.fillMaxWidth().leftOutOfAutofill().testTag("dns-custom-field"),
                        singleLine = true,
                        label = { Text(stringResource(R.string.secure_dns_custom_address)) },
                        placeholder = { Text("https://dns.example/dns-query") },
                        isError = customWrong && custom.isNotBlank(),
                        supportingText = { Text(stringResource(R.string.secure_dns_custom_hint)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                }
                if (provider != DnsProvider.Off) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .leftOutOfAutofill().toggleable(value = strict, role = Role.Checkbox) { strict = it }
                            .testTag("dns-strict"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(checked = strict, onCheckedChange = null)
                        Column {
                            Text(stringResource(R.string.secure_dns_strict))
                            Text(stringResource(R.string.secure_dns_strict_explanation), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onChoose(chosen) }, enabled = !customWrong, modifier = Modifier.testTag("dns-save")) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
