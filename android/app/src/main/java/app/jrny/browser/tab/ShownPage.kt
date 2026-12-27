package app.jrny.browser.tab

/** A session's delegate that knows the web page the session shows, for the page's own menus. */
fun interface ShownPage {
    /** The address of the page loaded now, or null while none is. */
    fun shownAddress(): String?
}
