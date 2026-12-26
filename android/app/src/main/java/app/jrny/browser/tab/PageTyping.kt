package app.jrny.browser.tab

import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.TextInputDelegate

/**
 * Tells [onTyping] whether a field of the session's page has the keyboard's focus: true when the
 * engine gives a field the focus, false when it takes it away. The keyboard itself stays the
 * engine's own delegate's work, so typing goes on as before.
 */
internal fun GeckoSession.followTyping(onTyping: (Boolean) -> Unit) {
    val engine = textInput.delegate
    textInput.setDelegate(object : TextInputDelegate {
        override fun restartInput(session: GeckoSession, reason: Int) {
            engine.restartInput(session, reason)
            when (reason) {
                TextInputDelegate.RESTART_REASON_FOCUS -> onTyping(true)
                TextInputDelegate.RESTART_REASON_BLUR -> onTyping(false)
            }
        }

        override fun showSoftInput(session: GeckoSession) = engine.showSoftInput(session)

        override fun hideSoftInput(session: GeckoSession) = engine.hideSoftInput(session)

        override fun updateSelection(session: GeckoSession, selStart: Int, selEnd: Int, compositionStart: Int, compositionEnd: Int) =
            engine.updateSelection(session, selStart, selEnd, compositionStart, compositionEnd)

        override fun updateExtractedText(session: GeckoSession, request: ExtractedTextRequest, text: ExtractedText) =
            engine.updateExtractedText(session, request, text)

        override fun updateCursorAnchorInfo(session: GeckoSession, info: CursorAnchorInfo) =
            engine.updateCursorAnchorInfo(session, info)
    })
}
