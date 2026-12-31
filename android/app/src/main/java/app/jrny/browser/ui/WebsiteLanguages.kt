package app.jrny.browser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.library.SearchText
import app.jrny.browser.settings.Settings
import java.util.Locale

/** The device's languages, first one first, as language tags without their regions. */
internal fun deviceLanguages(): List<String> {
    val list = android.os.LocaleList.getDefault()
    return Settings.websiteLanguages((0 until list.size()).map { list[it].language })
}

/** What the Settings row says: the languages sites are asked for, or that they are the device's. */
@Composable
internal fun websiteLanguagesLabel(chosen: List<String>): String =
    if (chosen.isEmpty()) stringResource(R.string.website_languages_device) else chosen.joinToString { languageName(Locale.forLanguageTag(it)) }

/**
 * Chooses the languages sites are asked for, in order (SPEC, "Languages for websites"). It starts
 * from the device's, and each change is kept at once. "Use device languages" goes back to them,
 * which is the default.
 */
@Composable
internal fun WebsiteLanguagesDialog(chosen: List<String>, onChange: (List<String>) -> Unit, onDismiss: () -> Unit) {
    var adding by remember { mutableStateOf(false) }
    val shown = chosen.ifEmpty { remember { deviceLanguages() } }
    val here = LocalConfiguration.current.locales[0]
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("website-languages-dialog"),
        title = { Text(stringResource(if (adding) R.string.website_languages_add else R.string.website_languages)) },
        text = {
            if (adding) {
                // Every language Android names, in the app's own language's order, less those chosen.
                val all = remember(shown, here) {
                    Locale.getAvailableLocales().map { it.language }.filter { it.isNotEmpty() && it !in shown }.distinct()
                        .map { it to languageName(Locale.forLanguageTag(it)) }.sortedWith(compareBy(java.text.Collator.getInstance(here)) { it.second })
                }
                // Found by its own name or by its name in the app's language: "fr", "Français" or "French".
                var typed by remember { mutableStateOf("") }
                val found = remember(all, typed, here) {
                    val wanted = SearchText.fold(typed.trim())
                    if (wanted.isEmpty()) all else all.filter { (tag, name) ->
                        listOf(tag, name, Locale.forLanguageTag(tag).getDisplayLanguage(here)).any { wanted in SearchText.fold(it) }
                    }
                }
                Column {
                    OutlinedTextField(
                        typed,
                        onValueChange = { typed = it },
                        label = { Text(stringResource(R.string.website_languages_search)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).leftOutOfAutofill().testTag("website-language-search"),
                    )
                    LazyColumn(Modifier.testTag("website-language-choices")) {
                        items(found, key = { it.first }) { (tag, name) ->
                            Text(
                                name,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable(role = Role.Button) {
                                        onChange(Settings.websiteLanguages(shown + tag))
                                        adding = false
                                    }
                                    .padding(vertical = 12.dp)
                                    .testTag("website-language-$tag"),
                            )
                        }
                    }
                }
            } else {
                LazyColumn {
                    item { Text(stringResource(R.string.website_languages_explanation), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 8.dp)) }
                    items(shown, key = { it }) { tag ->
                        val name = languageName(Locale.forLanguageTag(tag))
                        val at = shown.indexOf(tag)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("website-language-row")) {
                            Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            if (at > 0) {
                                IconButton(onClick = { onChange(shown.toMutableList().apply { add(at - 1, removeAt(at)) }) }, modifier = Modifier.testTag("website-language-up-$tag")) {
                                    Icon(Icons.Filled.KeyboardArrowUp, stringResource(R.string.website_language_up, name))
                                }
                            }
                            // The last language stays: a site is always asked for one.
                            if (shown.size > 1) {
                                IconButton(onClick = { onChange(shown - tag) }, modifier = Modifier.testTag("website-language-remove-$tag")) {
                                    Icon(Icons.Filled.Close, stringResource(R.string.website_language_remove, name))
                                }
                            }
                        }
                    }
                    if (shown.size < Settings.MAX_WEBSITE_LANGUAGES) {
                        item {
                            TextButton(onClick = { adding = true }, modifier = Modifier.heightIn(min = 48.dp).testTag("website-language-add")) {
                                Text(stringResource(R.string.website_languages_add))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (adding) {
                TextButton(onClick = { adding = false }) { Text(stringResource(R.string.back)) }
            } else {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("website-languages-done")) { Text(stringResource(R.string.done)) }
            }
        },
        dismissButton = {
            if (!adding && chosen.isNotEmpty()) {
                TextButton(onClick = { onChange(emptyList()) }, modifier = Modifier.testTag("website-languages-reset")) { Text(stringResource(R.string.website_languages_reset)) }
            }
        },
    )
}
