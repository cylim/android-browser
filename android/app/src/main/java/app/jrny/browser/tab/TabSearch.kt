package app.jrny.browser.tab

import app.jrny.browser.library.PageCandidate
import app.jrny.browser.library.PageRanking
import app.jrny.browser.library.SearchText

/**
 * Finding open Tabs by what is typed (SPEC, "Tab search"): by their page's title and address,
 * matched as [PageRanking] matches pages.
 */
object TabSearch {

    /** [tabs] whose page matches [query], best match first, else in their order. */
    fun find(query: String, tabs: List<SavedTab>): List<SavedTab> {
        val typed = SearchText.fold(query.trim())
        if (typed.isEmpty()) return emptyList()
        return tabs
            .mapNotNull { tab -> match(typed, tab)?.let { tab to it } }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    /** [tabs] whose page matches [query], in their order. */
    fun filter(query: String, tabs: List<SavedTab>): List<SavedTab> {
        val typed = SearchText.fold(query.trim())
        return if (typed.isEmpty()) tabs else tabs.filter { match(typed, it) != null }
    }

    private fun match(typed: String, tab: SavedTab): PageRanking.Match? =
        tab.url?.let { PageRanking.matchOf(typed, PageCandidate(it, tab.pageTitle.orEmpty(), visits = 0, lastVisited = null, bookmarked = false)) }

    /** From this many Tabs on, the Tab list has a field to search them. */
    const val LIST_SEARCH_MIN_TABS = 8
}
