package app.jrny.browser.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.settings.CustomSearch
import app.jrny.browser.settings.SearchEngine
import app.jrny.browser.settings.Settings
import app.jrny.browser.settings.SiteSearch
import kotlinx.coroutines.launch

/**
 * The search engines to choose from in Settings: the built-in ones, then the person's own, each
 * with its keyword and an edit button, then a way to add one (ADR 0015), and the shown page's
 * own engine when its page names one ([siteSearch]). Deleting the chosen engine chooses Google.
 */
@Composable
fun SearchEngineChoices(settings: Settings, update: ((Settings) -> Settings) -> Unit, siteSearch: SiteSearch? = null) {
    // Null while no engine is being edited; [Editing.engine] is null for a new one.
    var editing by remember { mutableStateOf<Editing?>(null) }
    editing?.let { (current, start) ->
        CustomSearchDialog(
            current = current,
            start = start,
            others = (SearchEngine.entries + settings.customSearches).filter { it.key != current?.key },
            onUse = { engine ->
                update { it.withOwnSearch(current, engine) }
                editing = null
            },
            onDelete = current?.let { gone ->
                {
                    update { s ->
                        s.copy(
                            customSearches = s.customSearches.filter { it.key != gone.key },
                            searchEngine = if (s.searchEngine.key == gone.key) SearchEngine.Google else s.searchEngine,
                        )
                    }
                    editing = null
                }
            },
            onDismiss = { editing = null },
        )
    }
    Column(Modifier.selectableGroup()) {
        SearchEngine.entries.forEach { engine ->
            EngineRow(engine.label, engine.keyword, selected = settings.searchEngine == engine, tag = "engine-${engine.name}") {
                update { it.copy(searchEngine = engine) }
            }
        }
        settings.customSearches.forEach { engine ->
            EngineRow(
                engine.label,
                engine.keyword,
                selected = settings.searchEngine.key == engine.key,
                tag = "engine-own-${engine.keyword}",
                onEdit = { editing = Editing(engine) },
            ) { update { it.copy(searchEngine = engine) } }
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button) { editing = Editing(null) }
            .padding(horizontal = PANEL_TEXT_INSET)
            .testTag("engine-add"),
    ) {
        Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.custom_search_add), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp))
    }
    if (siteSearch != null) SiteSearchRow(siteSearch, settings) { editing = Editing(null, start = it) }
    Text(
        stringResource(R.string.search_keyword_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = PANEL_TEXT_INSET, vertical = 8.dp),
    )
}

/** [engine] being edited, or a new one, filled in from [start] when the person adds a site's own. */
private data class Editing(val engine: CustomSearch?, val start: CustomSearch? = null)

/**
 * "Add Wiki, the search of example.com", with the name the page's link gives its engine, or "Add
 * the search of example.com" for none, while the shown page names its own engine and the person
 * has none for that site yet. The site's own name always shows, as a page can name its engine
 * anything. Only a tap fetches the engine, which then opens in the dialog to check.
 */
@Composable
private fun SiteSearchRow(search: SiteSearch, settings: Settings, onFound: (CustomSearch) -> Unit) {
    val name by produceState<String?>(null, search.site) { value = search.find() }
    val named = name ?: return
    if (search.addedTo(settings.customSearches)) return
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val failed = stringResource(R.string.custom_search_site_failed, search.site)
    var loading by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, enabled = !loading) {
                loading = true
                scope.launch {
                    val engine = search.load()
                    loading = false
                    if (engine != null) onFound(engine) else Toast.makeText(context, failed, Toast.LENGTH_LONG).show()
                }
            }
            .padding(horizontal = PANEL_TEXT_INSET)
            .testTag("engine-add-site"),
    ) {
        Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        val label = if (named.isEmpty()) stringResource(R.string.custom_search_add_site, search.site) else stringResource(R.string.custom_search_add_named, named, search.site)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp))
    }
}

/** These settings with [engine] in [replaced]'s place, or added when [replaced] is null, and chosen in its place if that was. */
private fun Settings.withOwnSearch(replaced: CustomSearch?, engine: CustomSearch): Settings {
    val others = customSearches.filter { it.key == replaced?.key || it.key != engine.key }
    val own = if (replaced != null && others.any { it.key == replaced.key }) {
        others.map { if (it.key == replaced.key) engine else it }
    } else {
        others + engine
    }
    return copy(customSearches = own, searchEngine = if (replaced != null && searchEngine.key == replaced.key) engine else searchEngine)
}

/**
 * One engine to choose, its keyword under its name, and for the person's own an edit button before
 * the radio button, so every radio button stays in one column.
 */
@Composable
private fun EngineRow(label: String, keyword: String, selected: Boolean, tag: String, onEdit: (() -> Unit)? = null, onChoose: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onChoose)
            .padding(horizontal = PANEL_TEXT_INSET)
            .testTag(tag),
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            // Isolated left to right, so right to left text shows "@google", not "google@".
            Text("\u2066$keyword\u2069", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onEdit != null) {
            IconButton(onClick = onEdit, modifier = Modifier.testTag("$tag-edit")) {
                Icon(Icons.Filled.Edit, stringResource(R.string.edit_search_engine, label))
            }
        }
        RadioButton(selected = selected, onClick = null, modifier = Modifier.testTag("$tag-radio"))
    }
}
