package app.jrny.browser.tab

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import app.jrny.browser.profile.WebProfile
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.HistoryDelegate
import java.util.WeakHashMap

/**
 * What a Tab tells the engine about visited links (SPEC, "Browsing features"): only its own
 * Profile's history answers when a page loads, and a Private Tab neither asks nor tells.
 */
internal object VisitedLinks {
    /** Each Tab's sessions, with the store they are of. Only the main thread uses it. */
    private val sessions = WeakHashMap<GeckoSession, Pair<String, Boolean>>()

    /** Notes that [session] shows pages of [profile]'s store. */
    fun opened(session: GeckoSession, profile: WebProfile) {
        sessions[session] = profile.name to profile.isPrivate
    }

    /**
     * Whether every open session is [profile]'s, none a Private Tab's or another Profile's. Told
     * of a visit, the engine repaints the link in every open page that shows it, in any store,
     * so it is told only then. Otherwise pages show the visit once they load again.
     */
    fun onlyOpenIn(profile: WebProfile): Boolean =
        sessions.all { (session, store) -> !session.isOpen || store == (profile.name to profile.isPrivate) }

    /**
     * Whether each of [urls] is visited, from [visitedOf], the Profile's history, read off the main
     * thread by its repository. Without [visitedOf], or should the read fail or the Tab end
     * first, none is.
     */
    fun answer(scope: CoroutineScope, urls: Array<String>, visitedOf: (suspend (List<String>) -> Set<String>)?): GeckoResult<BooleanArray> {
        if (visitedOf == null || urls.isEmpty()) return GeckoResult.fromValue(BooleanArray(urls.size))
        val result = GeckoResult<BooleanArray>()
        // ATOMIC: the body runs even when the Tab ends first, so the engine always gets an answer.
        scope.launch(start = CoroutineStart.ATOMIC) {
            var visited = emptySet<String>()
            try {
                visited = visitedOf(urls.toList())
            } catch (_: Exception) {
                // A cancelled or failed read: every link shows as not visited.
            } finally {
                result.complete(BooleanArray(urls.size) { urls[it] in visited })
            }
        }
        return result
    }

    /**
     * Whether a visit the engine reports with [flags] is a page the history keeps: one shown in
     * the Tab, not a frame, a redirect's stop or an error page.
     */
    fun isPage(flags: Int): Boolean =
        flags and HistoryDelegate.VISIT_TOP_LEVEL != 0 &&
            flags and (HistoryDelegate.VISIT_REDIRECT_SOURCE or HistoryDelegate.VISIT_REDIRECT_SOURCE_PERMANENT or HistoryDelegate.VISIT_UNRECOVERABLE_ERROR) == 0
}
