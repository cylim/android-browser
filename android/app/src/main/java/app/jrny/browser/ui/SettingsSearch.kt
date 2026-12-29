package app.jrny.browser.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.layout.Layout
import app.jrny.browser.library.SearchText

/**
 * What the person typed in the Settings search (SPEC, "Settings"). A row shows while every word of
 * [query] is in its title, its explanation or the title of its section ([section]), case and
 * accents aside as in other searches ([SearchText]). [found] counts the rows shown since this
 * query was typed, so the panel can say that none matches and a section can show its heading
 * above the rows it found. A section's filter ([inSection]) counts in its panel's too ([panel]).
 */
class SettingsFilter(val query: String, private val section: String? = null, private val panel: SettingsFilter? = null) {
    private val words = SearchText.fold(query).split(' ').filter { it.isNotBlank() }

    val searching: Boolean get() = words.isNotEmpty()

    var found = 0
        private set

    /** Whether a row with [texts] shows. Counts it in [found] when it does. */
    fun matches(vararg texts: String?): Boolean {
        if (!searching) return true
        val row = SearchText.fold((texts.toList() + section).filterNotNull().joinToString("\n"))
        return words.all { it in row }.also { if (it) counted() }
    }

    private fun counted() {
        found++
        panel?.counted()
    }

    /** The filter for the rows of the section called [title]. */
    fun inSection(title: String) = SettingsFilter(query, title, this)
}

/** The Settings search the rows below it follow. Outside Settings nothing is searched, so every row shows. */
val LocalSettingsFilter = staticCompositionLocalOf { SettingsFilter("") }

/** [content] while the Settings search finds one of [texts], or nothing is searched. */
@Composable
fun Searchable(vararg texts: String, content: @Composable () -> Unit) {
    if (LocalSettingsFilter.current.matches(*texts)) content()
}

/**
 * A section of Settings called [title], with its heading over its rows ([content]). Its title is
 * searched with each row, so "Safety" finds every row of Safety. While searching, the heading
 * shows only when a row of the section is found, so each row found says where it belongs.
 */
@Composable
fun SettingsSection(title: String, content: @Composable () -> Unit) {
    val panel = LocalSettingsFilter.current
    val filter = remember(panel, title) { panel.inSection(title) }
    CompositionLocalProvider(LocalSettingsFilter provides filter) {
        Layout(
            content = {
                Column { content() }
                // Composed after the rows, so it knows whether any showed, and placed above them.
                if (!filter.searching || filter.found > 0) Section(title)
            },
        ) { measurables, constraints ->
            val loose = constraints.copy(minHeight = 0)
            val rows = measurables[0].measure(loose)
            val heading = measurables.getOrNull(1)?.measure(loose)
            val headingHeight = heading?.height ?: 0
            val width = maxOf(rows.width, heading?.width ?: 0).coerceIn(constraints.minWidth, constraints.maxWidth)
            layout(width, headingHeight + rows.height) {
                heading?.placeRelative(0, 0)
                rows.placeRelative(0, headingHeight)
            }
        }
    }
}
