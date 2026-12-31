package app.jrny.browser.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.jrny.browser.R
import app.jrny.browser.library.AddressChange
import app.jrny.browser.library.Bookmark
import app.jrny.browser.library.BookmarkAddress
import kotlinx.coroutines.launch

/**
 * Asks for a bookmark's new address, with its present one selected, so typing replaces it. Text
 * the address field would search for isn't taken, and an address the Profile has a bookmark of
 * already is refused with a word why. Its name, place and Pinned Tab stay.
 */
@Composable
internal fun BookmarkAddressDialog(bookmark: Bookmark, setAddress: suspend (Bookmark, String) -> AddressChange, onDone: () -> Unit) {
    var address by rememberDraft(LocalKeepDrafts.current, TextFieldValue.Saver) { TextFieldValue(bookmark.url, TextRange(0, bookmark.url.length)) }
    var taken by remember { mutableStateOf(false) }
    val valid = BookmarkAddress.parse(address.text) != null
    val scope = rememberCoroutineScope()
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestFocus() }
    fun save() {
        if (!valid) return
        scope.launch { if (setAddress(bookmark, address.text) == AddressChange.Done) onDone() else taken = true }
    }
    val error = when {
        taken -> R.string.bookmark_address_taken
        address.text.isNotBlank() && !valid -> R.string.bookmark_address_invalid
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDone,
        properties = DialogProperties(decorFitsSystemWindows = false),
        modifier = Modifier.safeDrawingPadding().padding(vertical = 8.dp).testTag("address-dialog"),
        title = {
            DialogHidesStatusBar()
            Text(stringResource(R.string.edit_address_title))
        },
        text = {
            OutlinedTextField(
                value = address,
                onValueChange = {
                    address = it
                    taken = false
                },
                label = { Text(stringResource(R.string.bookmark_address)) },
                singleLine = true,
                isError = error != null,
                supportingText = error?.let { { Text(stringResource(it), modifier = Modifier.testTag("address-error")) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.fillMaxWidth().focusRequester(field).leftOutOfAutofill().testTag("address-field"),
            )
        },
        confirmButton = {
            TextButton(onClick = { save() }, enabled = valid && !taken, modifier = Modifier.testTag("confirm-address")) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.cancel)) } },
    )
}
