package app.jrny.browser.ui

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.engine.LanguageModel
import app.jrny.browser.engine.TranslationLanguage
import app.jrny.browser.engine.Translations
import app.jrny.browser.tab.PageTranslation
import kotlinx.coroutines.launch
import java.util.Locale

/** A language's name in the person's language, for a BCP 47 code such as `fr` or `zh-Hans`. */
fun languageName(code: String): String =
    Locale.forLanguageTag(code).getDisplayName(Locale.getDefault()).ifBlank { code }.replaceFirstChar { it.titlecase(Locale.getDefault()) }

/**
 * Over a page in another language than the person's (SPEC, "Translate pages"): which language it
 * is in, and "Translate". [onTranslate] translates at once when the models are on the device, and
 * otherwise asks first with their size.
 */
@Composable
fun TranslateOfferPrompt(language: String, onTranslate: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    PagePrompt(
        text = stringResource(R.string.translate_offer, languageName(language)),
        action = stringResource(R.string.translate),
        onAction = onTranslate,
        onDismiss = onDismiss,
        tag = "translate-offer",
        modifier = modifier,
    )
}

/** Over a translated page, or one being translated: from and to which language, and "Show original". */
@Composable
fun TranslatedPrompt(from: String, to: String, done: Boolean, failed: Boolean, onShowOriginal: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    PagePrompt(
        text = when {
            failed -> stringResource(R.string.translate_failed)
            done -> stringResource(R.string.translate_translated, languageName(from), languageName(to))
            else -> stringResource(R.string.translate_translating, languageName(from), languageName(to))
        },
        action = stringResource(R.string.translate_show_original),
        onAction = onShowOriginal,
        onDismiss = onDismiss,
        tag = "translated",
        modifier = modifier,
    )
}

/**
 * Starts translating the page the person asked for: at once when the models for [from] to [to]
 * are on the device, else [ask] opens [TranslateDialog], which shows their size first. Nothing
 * downloads before the person taps Translate there.
 */
suspend fun translateOrAsk(translation: PageTranslation, from: String, to: String, ask: () -> Unit) {
    if (Translations.downloadSize(from, to) == 0L) translation.translate(from, to) else ask()
}

/**
 * Translate page (SPEC, "Translate pages"): the languages to translate from and to, which start
 * as the page's and the person's, the size of the models that would download, and Translate.
 */
@Composable
fun TranslateDialog(
    page: String?,
    person: String?,
    onTranslate: (from: String, to: String) -> Unit,
    onDismiss: () -> Unit,
    /** The languages always translated, or null in a Private Tab, which can't change them. */
    alwaysTranslate: Set<String>? = null,
    onAlwaysTranslate: (language: String, always: Boolean) -> Unit = { _, _ -> },
    /** The page's site and whether its Profile never translates it, or null in a Private Tab, which keeps nothing. */
    neverTranslate: Pair<String, Boolean>? = null,
    onNeverTranslate: (never: Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    var languages by remember { mutableStateOf<Pair<List<TranslationLanguage>, List<TranslationLanguage>>?>(null) }
    var supported by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var from by remember { mutableStateOf(page) }
    var to by remember { mutableStateOf(person ?: Locale.getDefault().toLanguageTag()) }
    var size by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) {
        supported = Translations.supported()
        val found = if (supported) Translations.languages() else null
        failed = supported && found == null
        languages = found
        // The page's language may be one the engine has no models for; then the person picks one.
        if (found != null) {
            if (found.first.none { it.code == from }) from = null
            if (found.second.none { it.code == to }) to = found.second.firstOrNull { it.code == "en" }?.code ?: found.second.firstOrNull()?.code ?: to
        }
    }
    LaunchedEffect(from, to, languages) {
        size = null
        val source = from ?: return@LaunchedEffect
        if (languages != null && source != to) size = Translations.downloadSize(source, to)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("translate-dialog"),
        title = { Text(stringResource(R.string.translate_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val found = languages
                when {
                    !supported -> Text(stringResource(R.string.translate_unsupported))
                    failed -> Text(stringResource(R.string.translations_error))
                    found == null -> Text(stringResource(R.string.translations_loading))
                    else -> {
                        LanguagePicker(R.string.translate_from, from, found.first, "translate-from") { from = it }
                        LanguagePicker(R.string.translate_to, to, found.second, "translate-to") { to = it }
                        val bytes = size
                        Text(
                            if (bytes != null && bytes > 0) {
                                stringResource(R.string.translate_download, Formatter.formatShortFileSize(context, bytes))
                            } else {
                                stringResource(R.string.translate_on_device)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 16.dp).testTag("translate-size"),
                        )
                        val source = from
                        if (alwaysTranslate != null && source != null) {
                            CheckRow(
                                stringResource(R.string.translate_always, languageName(source)),
                                stringResource(R.string.translate_always_explanation),
                                source in alwaysTranslate,
                                "translate-always",
                            ) { onAlwaysTranslate(source, it) }
                        }
                        neverTranslate?.let { (site, never) ->
                            var checked by remember { mutableStateOf(never) }
                            CheckRow(
                                stringResource(R.string.translate_never_site, site),
                                stringResource(R.string.translate_never_site_explanation),
                                checked,
                                "translate-never-site",
                            ) {
                                checked = it
                                onNeverTranslate(it)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val source = from
            TextButton(
                onClick = { if (source != null) onTranslate(source, to) },
                enabled = languages != null && source != null && source != to && size != null,
                modifier = Modifier.testTag("confirm-translate"),
            ) { Text(stringResource(R.string.translate)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * A checkbox row of at least 56dp with its [title] over its [explanation], such as "Always
 * translate <language>" or "Never translate <site>" (SPEC, "Translate pages").
 */
@Composable
private fun CheckRow(title: String, explanation: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .heightIn(min = 56.dp)
            // No rounded clip: the text starts at the row's edge, and a corner would cut its letters.
            .leftOutOfAutofill().toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .testTag(tag),
    ) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                explanation,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(start = 8.dp))
    }
}

/** A 56dp row naming [label]'s language, which opens a list of [choices] to pick another. */
@Composable
private fun LanguagePicker(label: Int, chosen: String?, choices: List<TranslationLanguage>, tag: String, onChoose: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = choices.firstOrNull { it.code == chosen }?.name ?: chosen?.let(::languageName).orEmpty()
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(role = Role.DropdownList) { open = true }
                .testTag(tag),
        ) {
            // 4dp above and below, so two pickers keep 8dp apart when large text grows them.
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(name, style = MaterialTheme.typography.bodyLarge)
            }
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { language ->
                DropdownMenuItem(
                    text = { Text(language.name) },
                    onClick = {
                        open = false
                        onChoose(language.code)
                    },
                    modifier = Modifier.testTag("$tag-${language.code}"),
                )
            }
        }
    }
}

/**
 * Settings → Translations (SPEC, "Translate pages"): every language the engine translates, with
 * the size of its models, which can be downloaded ahead or deleted. The models belong to the
 * engine, so every Profile shares them. "Delete all" also takes what a translation downloaded
 * for one direction only, which the list doesn't count as the language's.
 */
@Composable
fun TranslationsPanel(
    onBack: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    /** The languages always translated, each with a button that ends it. */
    alwaysTranslate: Set<String> = emptySet(),
    onStopAlways: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var models by remember { mutableStateOf<List<LanguageModel>?>(null) }
    var supported by remember { mutableStateOf(true) }
    var loaded by remember { mutableStateOf(false) }
    // The languages whose download or deletion is under way.
    var busy by remember { mutableStateOf(emptySet<String>()) }
    suspend fun refresh() {
        models = Translations.models()
        loaded = true
    }
    LaunchedEffect(Unit) {
        supported = Translations.supported()
        if (supported) refresh() else loaded = true
    }
    fun change(code: String?, work: suspend () -> Unit) {
        val key = code ?: ""
        if (key in busy) return
        busy = busy + key
        scope.launch {
            work()
            refresh()
            busy = busy - key
        }
    }
    PanelFrame(
        tag = "panel-Translations",
        title = stringResource(R.string.translations),
        subtitle = null,
        onClose = onClose,
        onBack = onBack,
        modifier = modifier,
        action = {
            if (models != null) {
                TextButton(onClick = { change(null) { Translations.delete(null) } }, enabled = "" !in busy, modifier = Modifier.testTag("translations-delete-all")) {
                    Text(stringResource(R.string.translations_delete_all))
                }
            }
        },
    ) {
        val list = models
        LazyColumn(contentPadding = contentPadding, modifier = Modifier.testTag("panel-list")) {
            item(key = "note") {
                Text(
                    stringResource(
                        when {
                            !supported -> R.string.translate_unsupported
                            loaded && list == null -> R.string.translations_error
                            !loaded -> R.string.translations_loading
                            else -> R.string.translations_panel_note
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.padding(horizontal = PANEL_TEXT_INSET, vertical = 12.dp).testTag("translations-note"),
                )
            }
            if (alwaysTranslate.isNotEmpty()) {
                item(key = "always") {
                    Text(
                        stringResource(R.string.translations_always),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = PANEL_TEXT_INSET, end = PANEL_TEXT_INSET, top = 8.dp, bottom = 8.dp).semantics { heading() },
                    )
                }
                items(alwaysTranslate.sortedBy(::languageName), key = { "always-$it" }) { code ->
                    val name = languageName(code)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = PANEL_TEXT_INSET).testTag("always-$code"),
                    ) {
                        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onStopAlways(code) }, modifier = Modifier.testTag("always-stop")) {
                            Icon(Icons.Filled.Close, stringResource(R.string.translations_always_stop, name))
                        }
                    }
                }
                item(key = "models") {
                    Text(
                        stringResource(R.string.translations),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = PANEL_TEXT_INSET, end = PANEL_TEXT_INSET, top = 16.dp, bottom = 8.dp).semantics { heading() },
                    )
                }
            }
            items(list.orEmpty(), key = { it.language.code }) { model ->
                val size = Formatter.formatShortFileSize(context, model.size)
                val name = model.language.name
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = PANEL_TEXT_INSET).testTag("translation-${model.language.code}"),
                ) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (model.downloaded) stringResource(R.string.translations_downloaded, size) else stringResource(R.string.translations_size, size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val code = model.language.code
                    if (code in busy) {
                        // 48dp, as the button it stands in for.
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(24.dp).testTag("translation-busy"), strokeWidth = 2.dp)
                        }
                    } else if (model.downloaded) {
                        IconButton(onClick = { change(code) { Translations.delete(code) } }, enabled = code !in busy, modifier = Modifier.testTag("translation-delete")) {
                            Icon(Icons.Filled.Delete, stringResource(R.string.translations_delete, name))
                        }
                    } else {
                        IconButton(onClick = { change(code) { Translations.download(code) } }, enabled = code !in busy, modifier = Modifier.testTag("translation-download")) {
                            Icon(JrnyIcons.Download, stringResource(R.string.translations_download, name))
                        }
                    }
                }
            }
        }
    }
}
