package app.jrny.browser.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.input.KeyboardType
import app.jrny.browser.R
import app.jrny.browser.settings.CustomSearch

/**
 * Asks for the address of the person's own search engine (SPEC, "Browsing features"), starting
 * from [current]. "Use" takes only an `https` address with `%s` where the search goes.
 */
@Composable
fun CustomSearchDialog(current: CustomSearch?, onUse: (CustomSearch) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(current?.searchTemplate.orEmpty()) }
    val parsed = CustomSearch.parse(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("custom-search-dialog"),
        title = { Text(stringResource(R.string.custom_search_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.custom_search_address)) },
                supportingText = { Text(stringResource(R.string.custom_search_explanation)) },
                isError = text.isNotBlank() && parsed == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().testTag("custom-search-address"),
            )
        },
        confirmButton = {
            TextButton(onClick = { parsed?.let(onUse) }, enabled = parsed != null, modifier = Modifier.testTag("custom-search-use")) {
                Text(stringResource(R.string.custom_search_use))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
