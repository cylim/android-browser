package app.jrny.browser.tab

/**
 * Keeps a page from trapping the person in its dialogs (SPEC, "Page dialogs"). When a site's
 * alerts, questions or text prompts come one right after another, or a page that came back with
 * its Tab shows one, the dialog offers to stop them. Once the person takes the offer, that site's
 * dialogs are dismissed at once until the Tab starts a page of another site.
 *
 * GeckoView never hands the app its own "prevent more dialogs" checkbox, so Okapi counts the
 * dialogs itself. [now] is a clock in milliseconds.
 */
internal class DialogGuard(private val now: () -> Long) {
    /** The site of the last dialog, and how many came from it in a row. */
    private var site: String? = null
    private var inRow = 0

    /** When the last dialog was answered, or null while none was. */
    private var lastEnded: Long? = null

    /** The site whose dialogs are dismissed at once, or null. */
    private var blocked: String? = null

    /** True when [site]'s dialogs are dismissed without showing. */
    fun refuses(site: String): Boolean = site == blocked

    /**
     * A dialog from [site] shows now. Returns true when it offers to stop the site's dialogs: it
     * is the third or later to come within [QUICK_MS] of the one before it was answered, or it
     * comes from a [restored] page.
     */
    fun shows(site: String, restored: Boolean): Boolean {
        val ended = lastEnded
        val quick = site == this.site && ended != null && now() - ended <= QUICK_MS
        inRow = if (quick) inRow + 1 else 1
        this.site = site
        lastEnded = null
        return restored || inRow >= IN_ROW
    }

    /** The dialog that showed has been answered or withdrawn. */
    fun ended() {
        lastEnded = now()
    }

    /** The person stopped [site]'s dialogs. */
    fun block(site: String) {
        blocked = site
    }

    /** A page of [site] starts in the Tab: another site may show dialogs again. */
    fun pageStarted(site: String) {
        if (site != blocked) blocked = null
    }

    private companion object {
        const val IN_ROW = 3
        const val QUICK_MS = 3_000L
    }
}
