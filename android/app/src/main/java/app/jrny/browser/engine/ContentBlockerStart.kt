package app.jrny.browser.engine

import android.os.Handler
import android.os.Looper
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult

/**
 * Holds web pages at the first start after Okapi's install, until uBlock Origin holds their
 * requests itself (SPEC, "uBlock Origin, installed by default"). At every later start the engine
 * starts it before any page, and it holds each request until its lists are ready. At the first
 * start it is still being installed, so a page would load unblocked: here a page waits until the
 * engine has installed it and its background page runs, which is when it starts holding
 * requests, or until its install failed, and never longer than [MAX_WAIT_MS] after [hold].
 *
 * Use it on the main thread, where GeckoView calls it too.
 */
object ContentBlockerStart {
    /** The longest pages wait, from [hold]. */
    const val MAX_WAIT_MS = 5_000L

    private val main = Handler(Looper.getMainLooper())
    private var holding = false
    private val waiting = mutableListOf<GeckoResult<AllowOrDeny>>()
    private val timeUp = Runnable { release() }

    /** Pages wait from now on, until [release], or for [MAX_WAIT_MS] at most. */
    fun hold() {
        if (holding) return
        holding = true
        main.postDelayed(timeUp, MAX_WAIT_MS)
    }

    /** uBlock Origin holds requests itself, or never will this run: every page waiting loads. */
    fun release() {
        if (!holding) return
        holding = false
        main.removeCallbacks(timeUp)
        val held = waiting.toList()
        waiting.clear()
        held.forEach { it.complete(AllowOrDeny.ALLOW) }
    }

    /**
     * A page's load: allowed at once, or once pages no longer wait. [waits] hears true when it
     * waits, and false once it goes on.
     */
    fun allow(waits: (Boolean) -> Unit): GeckoResult<AllowOrDeny> {
        if (!holding) return GeckoResult.allow()
        val held = GeckoResult<AllowOrDeny>()
        waiting += held
        waits(true)
        return held.map { answer ->
            waits(false)
            answer
        }
    }
}
