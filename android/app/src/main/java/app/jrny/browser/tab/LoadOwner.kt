package app.jrny.browser.tab

/**
 * Whose a load is that the Tab sends again in place of one the engine reported, such as without
 * its tracking parameters or over https (SPEC, "Tracking parameters", "Secure connections"). Only
 * the person's load may raise a question for what it fetches, such as an extension's install.
 */
internal object LoadOwner {
    /**
     * The person's when they tapped it, or while their own load waits and the load is that one,
     * which Okapi started for them, or its redirect. A load the page's script starts by itself
     * isn't, even while the person's load waits.
     */
    fun isPersons(gesture: Boolean, redirect: Boolean, direct: Boolean, personsLoadWaits: Boolean): Boolean =
        gesture || (personsLoadWaits && (redirect || direct))
}
