package app.jrny.browser.download

import android.content.Context
import app.jrny.browser.engine.Engine
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.tab.VisitedLinks
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse

/** What fetching a download again for a retry came to. */
sealed interface Refetch {
    /** The site sent the file. */
    class Got(val file: Refetched) : Refetch

    /** The site couldn't be reached, or didn't answer: the device may be offline. */
    data object Unreached : Refetch

    /** The site answered with a page, or with nothing, instead of the file. */
    data object NoFile : Refetch

    /** Another fetch of the same file runs, or wrote it meanwhile: nothing was asked. */
    data object Taken : Refetch
}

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
         * (`Range` with `If-Range`, so a changed file comes whole). [Refetch.NoFile] when the site
         * sends a page or nothing instead, as for a form's file or an address that has expired, and
         * [Refetch.Unreached] when the engine couldn't reach the site, as with no connection, or nothing came.
         */
        suspend fun fetch(context: Context, profile: WebProfile, url: String, offset: Long, validator: String?): Refetch {
            val settings = GeckoSessionSettings.Builder()
                .contextId(profile.name)
                .usePrivateMode(profile.isPrivate)
                .useTrackingProtection(false)
                .build()
            val session = GeckoSession(settings)
            VisitedLinks.opened(session, profile)
            val file = CompletableDeferred<WebResponse>()
            val stopped = CompletableDeferred<Unit>()
            val unreached = CompletableDeferred<Unit>()
            session.navigationDelegate = object : GeckoSession.NavigationDelegate {
                // The engine's error page. No connection, a host that isn't found or a proxy that
                // fails is a site not reached. A refused certificate, a dangerous site or a site
                // HTTPS-Only refuses over http sends no file, and the Tab a tap opens says why.
                override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
                    when {
                        // Its code is in the network category, but the Tab's page offers to continue over http.
                        error.code == WebRequestError.ERROR_HTTPS_ONLY -> stopped.complete(Unit)
                        error.category in UNREACHED -> unreached.complete(Unit)
                        else -> stopped.complete(Unit)
                    }
                    return null
                }
            }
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
            val result = withTimeoutOrNull(WAIT_MS) {
                select<Refetch> {
                    file.onAwait { Refetch.Got(Refetched(session, it)) }
                    unreached.onAwait { Refetch.Unreached }
                    // A load that stopped without a file may still hand one over a moment later.
                    stopped.onAwait { withTimeoutOrNull(AFTER_STOP_MS) { file.await() }?.let { Refetch.Got(Refetched(session, it)) } ?: Refetch.NoFile }
                }
            } ?: Refetch.Unreached
            if (result !is Refetch.Got) session.close()
            return result
        }

        private val UNREACHED = setOf(WebRequestError.ERROR_CATEGORY_NETWORK, WebRequestError.ERROR_CATEGORY_URI, WebRequestError.ERROR_CATEGORY_PROXY)
        private const val WAIT_MS = 60_000L
        private const val AFTER_STOP_MS = 2_000L
    }
}
