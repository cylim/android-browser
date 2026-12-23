package app.jrny.browser.library

import app.jrny.browser.data.RecordedVisit
import app.jrny.browser.profile.ProfileId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Writes one page's visits into [profile]'s history, as its Tab reports them (Tab's onVisited and
 * onPageSeen). A visit stays unconfirmed until its page is seen: it got a title, or finished
 * loading. If the next visit comes first, it was only a redirect's stop on the way, and leaves
 * the history again.
 */
class VisitRecorder(private val history: HistoryRepository, private val scope: CoroutineScope, private val profile: ProfileId) {
    private var unconfirmed: Pair<RecordedVisit, String>? = null

    // A visit is written before its title, and before the visit after it: one at a time, in the
    // order the Tab reported them. Without this, a title could arrive before its row.
    private val order = Mutex()

    fun visited(url: String) {
        scope.launch {
            order.withLock {
                unconfirmed?.let { (recorded, _) -> history.takeBack(recorded) }
                unconfirmed = history.record(profile, url)?.let { it to url }
            }
        }
    }

    fun seen(url: String, title: String) {
        scope.launch {
            order.withLock {
                history.setTitle(profile, url, title)
                if (unconfirmed?.second == url) unconfirmed = null
            }
        }
    }
}
