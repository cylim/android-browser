package app.jrny.browser.window

/**
 * The Custom Tab and web app windows open now, oldest first. Each keeps live pages, so at most
 * [MAX] are open: a new one closes the oldest. Their live pages count toward the live Tab limit
 * with the browser's Tabs (SPEC, "Tabs"). Use it on the main thread.
 */
object OpenWindows {
    const val MAX = 3

    private val open = mutableListOf<PageWindowActivity>()

    private val pagesWentLive = mutableListOf<() -> Unit>()

    fun opened(window: PageWindowActivity) {
        open += window
        while (open.size > MAX) open.removeAt(0).finish()
    }

    fun closed(window: PageWindowActivity) {
        open -= window
    }

    /** How many pages the windows keep live. */
    val livePages: Int get() = open.sumOf { it.livePages }

    /** [listener] hears each time a window's pages go live, as the browser keeps to the limit. */
    fun listen(listener: () -> Unit) {
        pagesWentLive += listener
    }

    fun stopListening(listener: () -> Unit) {
        pagesWentLive -= listener
    }

    /** A window's pages went live. */
    fun pagesLive() = pagesWentLive.toList().forEach { it() }

    /** Unloads the pages of each window not on screen, which load again when it is shown. */
    fun unloadHidden() = open.forEach(PageWindowActivity::unloadIfHidden)

    /** The live pages of each window of [profile], to end and load again when its cookies are cleared. */
    fun tabsOf(profile: app.jrny.browser.profile.ProfileId): List<app.jrny.browser.tab.Tab> =
        open.flatMap { window -> window.pages?.takeIf { it.profile.id == profile }?.tabs.orEmpty() }

    /** Closes the windows of [profiles]: Okapi is closing, and they are cleared. */
    fun close(profiles: Set<app.jrny.browser.profile.ProfileId>) =
        open.filter { it.profileId in profiles }.forEach(PageWindowActivity::finish)

    /** How many are open, for tests. */
    val count: Int get() = open.size
}
