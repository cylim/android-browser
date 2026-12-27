package app.jrny.browser.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import app.jrny.browser.library.SearchText

/**
 * What the person typed in the Settings search (SPEC, "Settings"). A row shows while every word of
 * [query] is in its title or its explanation, case and accents aside as in other searches
 * ([SearchText]); the section headings hide while searching. [found] counts the rows shown since
 * this query was typed, so the panel can say that none matches.
 */
class SettingsFilter(val query: String) {
    private val words = SearchText.fold(query).split(' ').filter { it.isNotBlank() }

    val searching: Boolean get() = words.isNotEmpty()

    var found = 0
        private set

    /** Whether a row with [texts] shows. Counts it in [found] when it does. */
    fun matches(vararg texts: String?): Boolean {
        if (!searching) return true
        val row = SearchText.fold(texts.filterNotNull().joinToString("\n"))
        return words.all { it in row }.also { if (it) found++ }
    }
}

/** The Settings search the rows below it follow. Outside Settings nothing is searched, so every row shows. */
val LocalSettingsFilter = staticCompositionLocalOf { SettingsFilter("") }

/** [content] while the Settings search finds one of [texts], or nothing is searched. */
@Composable
fun Searchable(vararg texts: String, content: @Composable () -> Unit) {
    if (LocalSettingsFilter.current.matches(*texts)) content()
}
