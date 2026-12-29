package app.jrny.browser.engine

import android.content.Context
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoPreferenceController

/**
 * Whether Google's Safe Browsing lists have stopped updating (SPEC, "Browsing features"). The
 * engine writes the time of each update it got, and nothing else tells when updates fail, as
 * when the key it asks with stops working: the lists then grow old while Safe Browsing still
 * says it is on.
 */
object SafeBrowsingLists {
    /** The engine's time of the last update of each of Google's providers' lists, in milliseconds since 1970, as text. */
    val LAST_UPDATES = listOf("google4", "google5").map { "browser.safebrowsing.provider.$it.lastupdatetime" }

    /** How long the lists may go without an update before Settings says so: 3 days. */
    const val STALE_MS = 3 * 24 * 60 * 60 * 1000L

    /**
     * True when neither an update nor the app's first start is within [STALE_MS] of [now]:
     * a new install, whose first update is still to come, isn't stale.
     */
    fun stale(lastUpdate: Long?, firstStart: Long, now: Long): Boolean = now - maxOf(lastUpdate ?: 0L, firstStart) > STALE_MS

    /** The engine's time of the last update of either provider's lists, or null before the first. */
    @androidx.annotation.OptIn(markerClass = [ExperimentalGeckoViewApi::class])
    suspend fun lastUpdate(): Long? =
        LAST_UPDATES.mapNotNull { name -> (GeckoPreferenceController.getGeckoPref(name).await()?.value as? String)?.toLongOrNull() }.maxOrNull()

    /** Whether the lists are stale now, counting from the app's install on [context]. */
    suspend fun stale(context: Context): Boolean {
        Engine.runtime(context)
        val installed = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime }.getOrDefault(0L)
        return stale(lastUpdate(), installed, System.currentTimeMillis())
    }
}
