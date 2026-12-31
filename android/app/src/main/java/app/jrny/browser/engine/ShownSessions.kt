package app.jrny.browser.engine

import org.mozilla.geckoview.GeckoSession

/**
 * Closes a session that a page view may still show, taking it out of a screen reader's reach
 * first. A screen reader asks the view for the page's nodes on the main thread, and GeckoView 162
 * answers with a native call that can wait for good on a closed session: closing a page right
 * after a TalkBack tap froze the app. `GeckoView.releaseSession` would detach it too, but the
 * layout lets the view go only after the session has closed. Call it on the main thread.
 *
 * GeckoView 162 also keeps a closed session for good once its accessibility exists, which every
 * session a page view has shown has: the engine's native side holds it, screen reader or not.
 * So the closed session lets go of what the app gave it, and only GeckoView's own objects stay,
 * not the Tab, its window and its screen.
 */
fun GeckoSession.closeShown() {
    accessibility.setView(null)
    close()
    contentDelegate = null
    navigationDelegate = null
    progressDelegate = null
    promptDelegate = null
    permissionDelegate = null
    historyDelegate = null
    mediaDelegate = null
    mediaSessionDelegate = null
    scrollDelegate = null
    selectionActionDelegate = null
    contentBlockingDelegate = null
    autofillDelegate = null
    translationsSessionDelegate = null
    printDelegate = null
    textInput.setDelegate(null)
}
