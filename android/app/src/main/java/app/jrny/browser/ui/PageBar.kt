package app.jrny.browser.ui

/**
 * The bars that can float over a page, in the order the window picks them: it shows one at a
 * time, the first of those present. A bar with "Undo" comes first, so nothing a page or Okapi
 * raises meanwhile takes its place before its time is up, and a tap meant for "Undo" can't land
 * on another bar's action. Only the person's own newer action replaces it, with its own "Undo"
 * (BrowserState keeps one at a time). The others wait and show after it.
 */
enum class PageBar(val undo: Boolean = false) {
    /** A Tab closed, Tabs moved or a Pinned Tab unpinned. */
    Undo(undo = true),

    /** A page bookmarked and its Tab pinned. */
    Bookmarked(undo = true),
    /** The page waits for uBlock Origin at the first start, long: it can load without blocking. */
    ContentBlockerWait,
    PushHint,
    DownloadStarted,
    FileSaved,
    Handoff,
    BlockedPopup,

    /** The page's sign-in offers a passkey, which Okapi can't use. */
    PasskeyNotice,

    /** Nothing saves the sign-in the page sent: Android has no password manager. */
    SignInNotice,

    /** A page saved for the reading list, or not. */
    Note,
    OpenedBehind,
    IncomingLink,
    RuleOffer,
    RuleSaved,

    /**
     * Listen's controls, while it reads. A passing bar above shows over them for its time. The
     * offers below wait for an answer, and the person asked for Listen, so its bar comes first.
     */
    Listen,

    /** uBlock Origin couldn't be installed in this run: pages load unblocked. */
    ContentBlockerFailed,
    Translation,
    Update,
    CookieOffer,
    UpdateOffer,
    ;

    companion object {
        fun shown(present: Set<PageBar>): PageBar? = entries.firstOrNull { it in present }
    }
}
