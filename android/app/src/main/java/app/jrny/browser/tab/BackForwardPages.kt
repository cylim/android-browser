package app.jrny.browser.tab

import app.jrny.browser.data.TabPagesDao
import app.jrny.browser.profile.ProfileId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.GeckoSession

/**
 * Keeps each normal Tab's Back and Forward pages on disk, as [KeptHistory] trims them, so they
 * come back after Android kills the app (SPEC, "Tabs"). A Private Tab has no row, so it keeps none.
 * A burst of changes while a page loads writes only the last, a moment later.
 */
class BackForwardPages(private val dao: TabPagesDao, private val scope: CoroutineScope) {

    private val pending = mutableMapOf<TabId, Pair<ProfileId, Job>>()

    /** [id]'s pages changed to [state]: kept a moment later, unless they change again. */
    fun changed(id: TabId, profile: ProfileId, state: GeckoSession.SessionState) {
        if (id.value < 0) return
        pending.remove(id)?.second?.cancel()
        val job = scope.launch {
            delay(WRITE_AFTER_MS)
            write(id, state)
            if (pending[id]?.second === coroutineContext[Job]) pending.remove(id)
        }
        pending[id] = profile to job
    }

    /** Keeps [state] for [id] now, as the app goes to the background or the Tab unloads. */
    fun keepNow(id: TabId, state: GeckoSession.SessionState?) {
        if (id.value < 0) return
        pending.remove(id)?.second?.cancel()
        if (state != null) scope.launch { write(id, state) }
    }

    /** [id]'s kept pages, or null. */
    suspend fun of(id: TabId): GeckoSession.SessionState? =
        dao.pages(id.value)?.let { withContext(Dispatchers.Default) { GeckoSession.SessionState.fromString(it) } }

    /** Forgets the pages of every Tab of [profile], with its history. Changes still on their way are dropped. */
    suspend fun clear(profile: ProfileId) {
        drop(profile)
        dao.clear(profile.toLong())
    }

    /** Drops the changes of [profile]'s Tabs still on their way to disk. */
    fun drop(profile: ProfileId) {
        pending.entries.filter { it.value.first == profile }.forEach { it.value.second.cancel() }
        pending.entries.removeAll { it.value.first == profile }
    }

    private suspend fun write(id: TabId, state: GeckoSession.SessionState) {
        val kept = withContext(Dispatchers.Default) { KeptHistory.of(state.toString()) }
        if (kept == null) dao.forget(id.value) else dao.keep(id.value, kept)
    }

    private fun ProfileId.toLong() = value.toLong()

    private companion object {
        const val WRITE_AFTER_MS = 1_000L
    }
}
