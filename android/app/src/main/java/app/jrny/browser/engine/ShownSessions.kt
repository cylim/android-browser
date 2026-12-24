package app.jrny.browser.engine

import org.mozilla.geckoview.GeckoSession

/**
 * Closes a session that a page view may still show, taking it out of a screen reader's reach
 * first. A screen reader asks the view for the page's nodes on the main thread, and GeckoView 162
 * answers with a native call that can wait for good on a closed session: closing a page right
 * after a TalkBack tap froze the app. `GeckoView.releaseSession` would detach it too, but the
 * layout lets the view go only after the session has closed. Call it on the main thread.
 */
fun GeckoSession.closeShown() {
    accessibility.setView(null)
    close()
}
