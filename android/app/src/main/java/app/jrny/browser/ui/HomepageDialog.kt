package app.jrny.browser.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.address.WebAddress
import app.jrny.browser.settings.Settings

/** What the Settings row says of the home page: its site, or Off. */
@Composable
internal fun homepageLabel(homepage: String?): String =
    homepage?.let(WebAddress::hostOf)?.removePrefix("www.")?.ifEmpty { null } ?: stringResource(R.string.setting_off)

/**
 * Sets the address Home page in the page menu opens, or none when the field is left empty
 * (SPEC, "Home page"). Only a web address saves: text that would be a search doesn't.
 */
@Composable
internal fun HomepageDialog(current: String?, onChoose: (String?) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(current.orEmpty()) }
    val address = Settings.homepage(text)
    val wrong = text.isNotBlank() && address == null
    val save = { if (!wrong) onChoose(address) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("homepage-dialog"),
        title = { Text(stringResource(R.string.homepage)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.homepage_body), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).leftOutOfAutofill().testTag("homepage-field"),
                    singleLine = true,
                    label = { Text(stringResource(R.string.bookmark_address)) },
                    placeholder = { Text("example.com") },
                    isError = wrong,
                    supportingText = if (wrong) ({ Text(stringResource(R.string.bookmark_address_invalid)) }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = save, enabled = !wrong, modifier = Modifier.testTag("homepage-save")) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
