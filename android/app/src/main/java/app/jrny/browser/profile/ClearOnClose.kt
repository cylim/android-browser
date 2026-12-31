package app.jrny.browser.profile

import android.content.Context
import app.jrny.browser.Repositories
import app.jrny.browser.download.Downloader
import app.jrny.browser.download.unlistDownloads
import app.jrny.browser.icons.SiteIconStore
import app.jrny.browser.push.WebPush
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Holds back each page asked for in a store while that store, or one site in it, is being cleared:
 * the engine drops the answer to a request sent before a clear ended (SPEC, "Clear browsing data").
 * At the app's start it holds back every Profile's own store until it is known which are being
 * cleared (SPEC, "Clear when Okapi closes"), but no Private Tab's, which is new. Main thread only.
 */
object PageHold {
    /** True from the app's start until the Profiles to clear are known. */
    private var reading = false
    private val clearing = mutableMapOf<String, Int>()
    private val waiting = mutableListOf<Pair<WebProfile, () -> Unit>>()

    private fun held(store: WebProfile) = reading && !store.isPrivate || (clearing[store.name] ?: 0) > 0

    /** Runs [load] now, or once [store] isn't held. */
    fun after(store: WebProfile, load: () -> Unit) {
        if (held(store)) waiting += store to load else load()
    }

    fun startReading() {
        reading = true
    }

    fun doneReading() {
        reading = false
        release()
    }

    fun hold(store: WebProfile) {
        clearing[store.name] = (clearing[store.name] ?: 0) + 1
    }

    fun unhold(store: WebProfile) {
        val left = (clearing[store.name] ?: 1) - 1
        if (left > 0) clearing[store.name] = left else clearing.remove(store.name)
        release()
    }

    private fun release() {
        val free = waiting.filter { !held(it.first) }
        waiting -= free.toSet()
        free.forEach { it.second() }
    }
}

/**
 * "Clear when Okapi closes" (SPEC): each time Okapi closes, a Profile with it on loses its Tabs,
 * its web data and its history. Okapi closes when the person closes its window, from the page
 * menu or by swiping it out of the recent apps, which clears at once ([clearSoon]), or when
 * Android ends it, which the next start clears before any page of the Profile loads ([atStart]).
 * Bookmarks, the reading list and Site settings stay.
 */
class ClearOnClose(
    private val context: Context,
    private val repositories: Repositories,
    private val downloader: Downloader,
    private val siteIcons: SiteIconStore,
    private val webPush: () -> WebPush,
    /** Lives as long as the process, so a clear begun as the window closes goes on. */
    private val scope: CoroutineScope,
) {
    /**
     * At the app's start, before any page loads: holds back every Profile's own pages until it
     * is known which Profiles to clear, then those until they are cleared.
     */
    fun atStart() {
        PageHold.startReading()
        scope.launch {
            val ids = runCatching { repositories.profiles.clearOnCloseIds() }.getOrDefault(emptyList())
            ids.forEach { PageHold.hold(WebProfile.of(it)) }
            PageHold.doneReading()
            ids.forEach { id ->
                try {
                    clear(id)
                } finally {
                    PageHold.unhold(WebProfile.of(id))
                }
            }
        }
    }

    /** Clears [ids] now, as the window closes. Their pages are held back until each is cleared. */
    fun clearSoon(ids: Collection<ProfileId>) {
        ids.forEach { PageHold.hold(WebProfile.of(it)) }
        scope.launch {
            ids.forEach { id ->
                try {
                    clear(id)
                } finally {
                    PageHold.unhold(WebProfile.of(id))
                }
            }
        }
    }

    /**
     * The Tabs close first, so none loads its page again; the engine's wipe comes last, and
     * pages of the Profile wait for it. Doing it twice does no harm, so a clear cut short is
     * simply done again at the next start.
     */
    private suspend fun clear(id: ProfileId) {
        repositories.tabs.closeAll(id)
        repositories.closedTabs.clear(id)
        repositories.history.clear(id)
        unlistDownloads(repositories.downloads, downloader, id, since = Long.MIN_VALUE)
        siteIcons.keepOnly(id, repositories.bookmarks.bookmarks(id).first().map { it.url })
        webPush().stop(id)
        suspendCancellableCoroutine { handed -> WebProfile.of(id).clear(context) { handed.resume(Unit) } }
    }
}
