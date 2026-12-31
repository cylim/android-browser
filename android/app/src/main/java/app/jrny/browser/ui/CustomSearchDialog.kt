package app.jrny.browser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.settings.CustomSearch
import app.jrny.browser.settings.SearchChoice

/**
 * Asks for one of the person's own search engines (SPEC, "Browsing features"), starting from
 * [current], or a new one when it is null: its search address, its keyword, and, if they want
 * suggestions from it, its suggestions address on the same site (ADR 0015). "Use" takes only an
 * engine [CustomSearch.of] takes, under a keyword none of [others] has. [onDelete] is null for a
 * new engine. A new engine can [start] filled in, from a site's own description.
 */
@Composable
fun CustomSearchDialog(
    current: CustomSearch?,
    others: List<SearchChoice>,
    onUse: (CustomSearch) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
    start: CustomSearch? = null,
) {
    val filled = current ?: start
    var address by rememberSaveable { mutableStateOf(filled?.searchTemplate.orEmpty()) }
    var keyword by rememberSaveable { mutableStateOf(filled?.keyword.orEmpty()) }
    var suggest by rememberSaveable { mutableStateOf(filled?.suggestTemplate.orEmpty()) }
    val plain = CustomSearch.parse(address)
    // A blank keyword is the first word of the site's name.
    val word = keyword.trim().ifEmpty { plain?.keyword.orEmpty() }
    val taken = others.any { it.keyword.equals(word, ignoreCase = true) }
    val badKeyword = keyword.isNotBlank() && !CustomSearch.isKeyword(keyword.trim())
    val engine = CustomSearch.of(address, word, suggest).takeIf { !taken }
    val badSuggest = suggest.isNotBlank() && plain != null && !badKeyword && !taken && engine == null
    val uri = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("custom-search-dialog"),
        title = { Text(stringResource(R.string.custom_search_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text(stringResource(R.string.custom_search_address)) },
                    supportingText = { Text(stringResource(R.string.custom_search_explanation)) },
                    isError = address.isNotBlank() && plain == null,
                    keyboardOptions = uri,
                    modifier = Modifier.fillMaxWidth().leftOutOfAutofill().testTag("custom-search-address"),
                )
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    label = { Text(stringResource(R.string.search_keyword)) },
                    placeholder = plain?.let { { Text(it.keyword) } },
                    supportingText = {
                        Text(stringResource(if (taken) R.string.search_keyword_taken else R.string.search_keyword_explanation))
                    },
                    isError = badKeyword || taken,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().leftOutOfAutofill().testTag("custom-search-keyword"),
                )
                OutlinedTextField(
                    value = suggest,
                    onValueChange = { suggest = it },
                    label = { Text(stringResource(R.string.custom_suggest_address)) },
                    supportingText = { Text(stringResource(R.string.custom_suggest_explanation)) },
                    isError = badSuggest,
                    keyboardOptions = uri,
                    modifier = Modifier.fillMaxWidth().leftOutOfAutofill().testTag("custom-search-suggest"),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { engine?.let(onUse) }, enabled = engine != null, modifier = Modifier.testTag("custom-search-use")) {
                Text(stringResource(R.string.custom_search_use))
            }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete, modifier = Modifier.testTag("custom-search-delete")) {
                        Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}
