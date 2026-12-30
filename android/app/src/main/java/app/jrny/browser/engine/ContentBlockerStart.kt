package app.jrny.browser.engine

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult

/**
 * Holds web pages at the first start after Okapi's install, until uBlock Origin holds their
 * requests itself (SPEC, "uBlock Origin, installed by default"). At every later start the engine
 * starts it before any page, and it holds each request until its lists are ready. At the first
 * start it is still being installed, so a page would load unblocked: here a page waits until the
 * engine has installed it and its background page runs, which is when it starts holding
 * requests, or until its install failed.
 *
 * A page never loads unblocked on its own: after [SLOW_MS] the Tab says that it waits, and
 * loads it without blocking only if the person asks ([letGo]).
 *
 * Use it on the main thread, where GeckoView calls it too.
 */
object ContentBlockerStart {
    /** How long pages wait before the Tab says so and offers to load without blocking. */
    const val SLOW_MS = 5_000L

    private val main = Handler(Looper.getMainLooper())
    private var holding = false
    private val waiting = mutableListOf<GeckoResult<AllowOrDeny>>()
    private val tooLong = Runnable { slow = true }

    /** True once pages have waited [SLOW_MS], until [release]. */
    var slow by mutableStateOf(false)
        private set

    /**
     * True once uBlock Origin's install failed in this run, so pages load their ads and trackers,
     * until the person closes the bar that says so. It isn't told again in the same run.
     */
    var installFailed by mutableStateOf(false)
        private set

    /** Pages wait from now on, until [release]. */
    fun hold() {
        if (holding) return
        holding = true
        main.postDelayed(tooLong, SLOW_MS)
    }

    /** uBlock Origin holds requests itself, or never will this run: every page waiting loads. */
    fun release() {
        if (!holding) return
        holding = false
        slow = false
        main.removeCallbacks(tooLong)
        val held = waiting.toList()
        waiting.clear()
        held.forEach { it.complete(AllowOrDeny.ALLOW) }
    }

    /** uBlock Origin's install failed: pages load, and a bar says that they load unblocked. */
    fun failed() {
        installFailed = true
        release()
    }

    /** The person closed the bar that says the install failed. */
    fun closeFailureNote() {
        installFailed = false
    }

    /** The person chose to load a waiting page without blocking: only that one goes on. */
    fun letGo(held: GeckoResult<AllowOrDeny>) {
        if (waiting.remove(held)) held.complete(AllowOrDeny.ALLOW)
    }

    /**
     * A page's load: allowed at once, or once pages no longer wait. [waits] hears the load that
     * waits, for [letGo], with true, and the same load with false once it goes on.
     */
    fun allow(waits: (held: GeckoResult<AllowOrDeny>, waiting: Boolean) -> Unit): GeckoResult<AllowOrDeny> {
        if (!holding) return GeckoResult.allow()
        val held = GeckoResult<AllowOrDeny>()
        waiting += held
        waits(held, true)
        return held.map { answer ->
            waits(held, false)
            answer
        }
    }
}
