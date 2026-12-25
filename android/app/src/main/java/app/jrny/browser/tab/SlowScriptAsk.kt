package app.jrny.browser.tab

import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.SlowScriptResponse

/**
 * A script of the page at [site] has run so long that the page stopped responding (SPEC, "Page
 * dialogs"). The person chooses to [keepWaiting], and the engine asks again if it still runs
 * 10 seconds later, or to [stop] it. Answered once; dismissing the dialog stops it.
 *
 * The engine keeps reporting the same script while the question is open, and each report gets
 * this one [result].
 */
class SlowScriptAsk internal constructor(val site: String) {
    internal val result = GeckoResult<SlowScriptResponse>()
    private var answered = false

    fun keepWaiting() = answer(SlowScriptResponse.CONTINUE)

    fun stop() = answer(SlowScriptResponse.STOP)

    private fun answer(response: SlowScriptResponse) {
        if (answered) return
        answered = true
        result.complete(response)
    }
}
