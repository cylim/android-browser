package app.jrny.browser.ui

import android.content.Context
import android.graphics.Bitmap
import app.jrny.browser.download.FetchedImage
import app.jrny.browser.engine.await
import app.jrny.browser.tab.Tab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * "Share as image" (SPEC, "Share, Copy link and Print"): the whole page, not only what the screen
 * shows, as one PNG for Android's share sheet. The engine draws the page at its full size, so a
 * page larger than [MAX_PIXELS] is refused before anything is drawn, and memory stays bounded.
 * A Private Tab never offers it, as Android's screenshots of its window are blocked too.
 */
object PageImage {
    /** The most pixels one image may have: 40 MB while it is drawn, about five phone screens. */
    const val MAX_PIXELS = 10_000_000L

    enum class Failure { TooLarge, Failed }

    /**
     * Takes [tab]'s whole page as one image and hands it to the share sheet. Returns why it
     * couldn't, or null. Call it on the main thread.
     */
    suspend fun share(context: Context, tab: Tab): Failure? {
        if (tab.reader != null || tab.crashed) return Failure.Failed
        val view = SessionViews.viewOf(tab.session) ?: return Failure.Failed
        val (width, height) = tab.pageSize() ?: return Failure.Failed
        if (width * height > MAX_PIXELS) return Failure.TooLarge
        val bitmap = view.captureFullPage().await() ?: return Failure.Failed
        // A page that grew between the two is refused too: a long image would only get longer.
        if (bitmap.width.toLong() * bitmap.height > MAX_PIXELS) {
            bitmap.recycle()
            return Failure.TooLarge
        }
        val png = try {
            withContext(Dispatchers.Default) { png(bitmap) }
        } finally {
            bitmap.recycle()
        }
        Sharing.shareImage(context, FetchedImage(png, "image/png"))
        return null
    }

    private fun png(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}
