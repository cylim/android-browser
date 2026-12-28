package app.jrny.browser.tab

/** A page of a Tab's back/forward list: its place in the list, its title and its address. */
data class HistoryPage(val index: Int, val title: String, val url: String)
