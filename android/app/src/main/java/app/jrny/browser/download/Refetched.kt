package app.jrny.browser.download

import android.content.Context
import app.jrny.browser.engine.Engine
import app.jrny.browser.profile.WebProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.WebResponse

/**
 * A download fetched again for a retry (SPEC, "Browsing features"), and the session that holds
 * its [response]. Close it once the body is read.
 */
class Refetched(private val session: GeckoSession, val response: WebResponse) {
    fun close() = session.close()

    /**
     * How the body fits the file that has [offset] bytes: true when it is what follows them (206
     * from [offset]), false when it is the whole file again (200), null when it is neither.
     */
    fun follows(offset: Long): Boolean? = when (response.statusCode) {
        206 -> header("Content-Range")?.trim()?.startsWith("bytes $offset-")?.takeIf { it && offset > 0 }
        200 -> false
        else -> null
    }

    /** The whole file's size: the total of a 206's Content-Range, or a 200's Content-Length; -1 when unknown. */
    val size: Long
        get() = when (response.statusCode) {
            206 -> header("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull()
            // An encoded body's Content-Length counts the encoded bytes, not those written.
            else -> header("Content-Length")?.trim()?.toLongOrNull()?.takeIf { header("Content-Encoding")?.trim()?.let { it.isEmpty() || it.equals("identity", ignoreCase = true) } ?: true }
        } ?: -1

    private fun header(name: String) = response.headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    companion object {
        /**
         * Loads [url] in a session nobody sees, in [profile]'s own store, so the site gets the
         * Profile's cookies as it did the first time, and waits for the file the site sends. With
         * [offset] bytes written and a [validator] from the site, it asks only for the rest
         * (`Range` with `If-Range`, so a changed file comes whole). Null when the site sends a
         * page or nothing instead, as for a form's file or an address that has expired.
         */
        suspend fun fetch(context: Context, profile: WebProfile, url: String, offset: Long, validator: String?): Refetched? {
            val settings = GeckoSessionSettings.Builder()
                .contextId(profile.name)
                .usePrivateMode(profile.isPrivate)
                .useTrackingProtection(false)
                .build()
            val session = GeckoSession(settings)
            val file = CompletableDeferred<WebResponse>()
            val stopped = CompletableDeferred<Unit>()
            session.contentDelegate = object : GeckoSession.ContentDelegate {
                override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                    file.complete(response)
                }
            }
            session.progressDelegate = object : GeckoSession.ProgressDelegate {
                // A new session first shows its own empty page, which stops at once. Only the
                // stop of the site's own load means the site sent no file.
                private var started = false

                override fun onPageStart(session: GeckoSession, url: String) {
                    if (url != "about:blank") started = true
                }

                override fun onPageStop(session: GeckoSession, success: Boolean) {
                    if (started) stopped.complete(Unit)
                }
            }
            session.open(Engine.runtime(context))
            val headers = if (offset > 0 && validator != null) mapOf("Range" to "bytes=$offset-", "If-Range" to validator) else emptyMap()
            session.load(
                GeckoSession.Loader().uri(url).additionalHeaders(headers).headerFilter(GeckoSession.HEADER_FILTER_UNRESTRICTED_UNSAFE),
            )
            val response = withTimeoutOrNull(WAIT_MS) {
                select {
                    file.onAwait { it }
                    // A load that stopped without a file may still hand one over a moment later.
                    stopped.onAwait { withTimeoutOrNull(AFTER_STOP_MS) { file.await() } }
                }
            }
            if (response == null) {
                session.close()
                return null
            }
            return Refetched(session, response)
        }

        private const val WAIT_MS = 60_000L
        private const val AFTER_STOP_MS = 2_000L
    }
}
