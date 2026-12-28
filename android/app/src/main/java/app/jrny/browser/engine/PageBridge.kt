package app.jrny.browser.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import app.jrny.browser.tab.PasswordField
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.coroutines.resume

/** A file fetched from a page: its bytes and its MIME type, which may be empty. */
class PageFile(val bytes: ByteArray, val mimeType: String)

/**
 * Okapi's line to the page shown in one GeckoSession, through the built-in extension's content
 * script (`assets/okapi/page.js`). It runs in the top frame of every page, apart from the page's
 * own scripts, so the page can't send anything over it. Okapi uses it to:
 * - hear the page's site icon ([onIcon]);
 * - darken a page without a dark theme ([dark]);
 * - fetch a file as the page would, with its Profile's cookies ([fetch]);
 * - measure the video the page shows fullscreen ([measureFullscreenVideo]);
 * - scroll a page that comes back to where it was ([scrollTo]);
 * - zoom the page as its site's choice says ([zoom]);
 * - tell whether the page has an article, and hand it over cleaned, for Reader view ([readerable], [article]);
 * - copy the page as it is shown, for "Save page" ([savePage]);
 * - hear a link the person middle-clicked or Ctrl+clicked with a mouse ([onOpenBehind]);
 * - hear whether the page has a password field, and the person types in one ([onPasswordField]);
 * - hide the notices of the common cookie consent tools, answering nothing ([hideCookieNotices]);
 * - hear the checkout fields of the form the person is in, and fill them, for Android Autofill ([PageFields]);
 * - hear that the person entered a sign-in field that offers a passkey ([onPasskeyField]);
 * - in debug builds only, run a test's script in the content script's world ([evaluate]).
 *
 * Use it on the main thread, where GeckoView calls it too.
 */
class PageBridge(
    private val onIcon: (page: String, icon: Bitmap) -> Unit = { _, _ -> },
    /** The zoom, in percent, for the page at an address, which each page gets as it starts (SPEC, "Zoom"). */
    private val zoomFor: (page: String) -> Int = { 100 },
    /** The person middle-clicked or Ctrl+clicked a link to this address with a mouse, to open it behind. */
    private val onOpenBehind: (address: String) -> Unit = {},
    /** The page's password field, as it changes; a new page starts with none. */
    private val onPasswordField: (PasswordField) -> Unit = {},
    /** Whether the page at an address gets its cookie notices hidden, which each page hears as it starts (SPEC, "Cookie notices"). */
    private val cookieNoticesFor: (page: String) -> Boolean = { false },
    /** The person entered a sign-in field that offers a passkey, which Okapi can't use (SPEC, "Passkeys"). */
    private val onPasskeyField: () -> Unit = {},
) {
    private var port: WebExtension.Port? = null
    /** The session whose pages the bridge listens to, from [attach] until [detach]. */
    private var attached: GeckoSession? = null
    private var nextId = 1
    /** What waits for the page's replies to each request, by id: each reply, or null when none will come. */
    private val pending = mutableMapOf<Int, (reply: JSONObject?) -> Unit>()
    private val waitingForPort = mutableListOf<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    /** Whether pages are darkened when they have no dark theme of their own. */
    var dark: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            port?.postMessage(JSONObject().put("type", "dark").put("on", value))
        }

    private val portDelegate = object : WebExtension.PortDelegate {
        override fun onPortMessage(message: Any, port: WebExtension.Port) {
            if (port == this@PageBridge.port) (message as? JSONObject)?.let(::receive)
        }

        override fun onDisconnect(port: WebExtension.Port) {
            if (port != this@PageBridge.port) return
            this@PageBridge.port = null
            endAll()
        }
    }

    private val messageDelegate = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            // Only the page itself: the content script runs in no frame.
            if (!port.sender.isTopLevel) return port.disconnect()
            // The page before has gone, and its port closes with it ([detach] says why it isn't
            // closed from here). Its messages are ignored from now on.
            if (this@PageBridge.port != null) endAll()
            this@PageBridge.port = port
            attached?.let { PageFields.report(it, null) }
            onPasswordField(PasswordField.None)
            port.setDelegate(portDelegate)
            port.postMessage(JSONObject().put("type", "dark").put("on", dark))
            // The engine keeps a session's zoom from page to page, so every page gets its own.
            port.sender.url.takeIf { it.isNotEmpty() }?.let {
                zoom(zoomFor(it))
                hideCookieNotices(cookieNoticesFor(it))
            }
            val waiting = waitingForPort.toList()
            waitingForPort.clear()
            waiting.forEach { it() }
        }
    }

    /** Listens to the pages [session] shows, from now on. */
    fun attach(session: GeckoSession) {
        attached = session
        Engine.withBridge { extension -> if (attached == session) session.webExtensionController.setMessageDelegate(extension, messageDelegate, NATIVE_APP) }
        // Each extension's button can say something for this page alone, such as its badge.
        Extensions.hearButtons(session)
    }

    /**
     * Forgets the page: what it was asked for gets no answer. Call it as the session closes or
     * has died. The page's port closes with its page, so it isn't closed from here: GeckoView
     * 162 shuts a port down again when its own "disconnect" was already on the way, and the app
     * crashes (`WebExtension.Port.disconnectFromExtension`).
     */
    fun detach() {
        // GeckoView 162 keeps a closed session that a page view showed for good (closeShown), so
        // the session lets go of the bridge, and the bridge's Tab with it.
        attached?.let { session -> Engine.withBridge { session.webExtensionController.setMessageDelegate(it, null, NATIVE_APP) } }
        attached?.let { PageFields.report(it, null) }
        attached = null
        port = null
        endAll()
        waitingForPort.clear()
    }

    /**
     * Fetches [url] as the page would, with its Profile's cookies, or null when it can't be had:
     * the page is gone, the site refused, or the file is larger than [maxBytes].
     */
    suspend fun fetch(url: String, maxBytes: Int = MAX_FETCH_BYTES): PageFile? {
        val bytes = ByteArrayOutputStream()
        return request(JSONObject().put("type", "fetch").put("url", url).put("max", maxBytes)) { reply, finish ->
            if (reply.optString("type") != "fetched" || !reply.optBoolean("ok")) return@request finish(null)
            val piece = runCatching { Base64.getDecoder().decode(reply.optString("data")) }.getOrNull()
            if (piece == null || bytes.size() + piece.size > maxBytes) return@request finish(null)
            bytes.write(piece)
            if (reply.optBoolean("last")) finish(PageFile(bytes.toByteArray(), reply.optString("mime").substringBefore(';').trim().lowercase()))
        }
    }

    /**
     * The page as it is shown, from `save.js`, as JSON: its style and pictures written in, its
     * scripts and frames left out, at most [maxChars] characters of it with all it took in. Null
     * when the page is larger, isn't a web page, or is gone (SPEC, "Saved pages").
     */
    suspend fun savePage(maxChars: Int): String? {
        val json = StringBuilder()
        return request(JSONObject().put("type", "savePage").put("max", maxChars)) { reply, finish ->
            if (reply.optString("type") != "saved" || !reply.optBoolean("ok")) return@request finish(null)
            json.append(reply.optString("data"))
            // The page's head and body, its title and its attributes: a little more than its limit.
            if (json.length > maxChars + maxChars / 8) return@request finish(null)
            if (reply.optBoolean("last")) finish(json.toString())
        }
    }

    /**
     * The width and height of the video the page shows fullscreen, or of the first video inside
     * the fullscreen element, or null when there is none it can see, as in another site's frame.
     */
    suspend fun measureFullscreenVideo(): Pair<Int, Int>? {
        val value = ask(JSONObject().put("type", "measureVideo")) ?: return null
        // [width, height], or null when there is no video.
        val size = runCatching { JSONArray(value) }.getOrNull() ?: return null
        val width = size.optInt(0)
        val height = size.optInt(1)
        return if (size.length() == 2 && width > 0 && height > 0) width to height else null
    }

    /** Zooms the page to [percent], as the engine's full zoom. */
    fun zoom(percent: Int) {
        port?.postMessage(JSONObject().put("type", "zoom").put("zoom", percent / 100.0))
    }

    /** Hides the shown page's cookie notices, or shows them again (`cookies.js`). */
    fun hideCookieNotices(hide: Boolean) {
        port?.postMessage(JSONObject().put("type", "cookieNotices").put("hide", hide))
    }

    /** Whether the page looks like an article that Reader view can show (`reader.js`). */
    suspend fun readerable(): Boolean = ask(JSONObject().put("type", "readerable")) == "true"

    /**
     * The page's article as Readability finds it, its HTML already cleaned by `reader.js`, as
     * JSON, or null when the page has none or is gone (SPEC, "Reader view").
     */
    suspend fun article(): String? = ask(JSONObject().put("type", "article"))?.takeIf { it != "null" }

    /** The whole page's width and height in device pixels, or null when there is no page. */
    suspend fun pageSize(): Pair<Long, Long>? {
        val size = ask(JSONObject().put("type", "pageSize"))?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return null
        return (size.optLong(0) to size.optLong(1)).takeIf { size.length() == 2 && it.first > 0 && it.second > 0 }
    }

    /**
     * The address of the OpenSearch description the page names, and the name its link gives it,
     * or null when it names none or is gone.
     */
    suspend fun searchDescription(): Pair<String, String>? {
        val found = ask(JSONObject().put("type", "searchEngine"))?.let { runCatching { org.json.JSONTokener(it).nextValue() as? JSONArray }.getOrNull() } ?: return null
        val address = found.opt(0) as? String ?: return null
        return address to (found.opt(1) as? String).orEmpty()
    }

    /**
     * Whether a form of the page sends a body to [url], by its `method` or a button's
     * `formmethod`, and the referrer policy the page's `<meta name="referrer">` sets, or "". Null
     * when the page doesn't answer.
     */
    suspend fun leaving(url: String): Pair<Boolean, String>? = ask(JSONObject().put("type", "leaving").put("url", url))
        ?.let { runCatching { org.json.JSONArray(it).let { facts -> facts.getBoolean(0) to facts.optString(1) } }.getOrNull() }

    /** Scrolls the page to [y] CSS pixels from its top. False when there is no page to scroll. */

    suspend fun scrollTo(y: Int): Boolean = ask(JSONObject().put("type", "scrollTo").put("y", y)) != null

    /**
     * Runs [script] in the content script's world, which sees the page's DOM but not its own
     * scripts, and gives its result as JSON, or null when there is no page to run it in. Only
     * debug builds can: the release extension has no way to run code it is sent (`src/debug/assets`).
     */
    suspend fun evaluate(script: String): String? = ask(JSONObject().put("type", "eval").put("code", script))

    /** Sends [question] and waits for the page's answer, as JSON, or null. */
    private suspend fun ask(question: JSONObject): String? = request(question) { reply, finish ->
        finish(if (reply.optString("type") == "answer" && reply.optBoolean("ok")) reply.optString("value", "null") else null)
    }

    /**
     * Sends [message] with a new id and waits for its result, which [onReply] makes from the
     * page's replies and hands to `finish`. Null when the page goes, or never listens.
     */
    private suspend fun <T> request(message: JSONObject, onReply: (reply: JSONObject, finish: (T?) -> Unit) -> Unit): T? =
        suspendCancellableCoroutine { done ->
            val id = nextId++
            fun finish(result: T?) {
                pending.remove(id)
                if (done.isActive) done.resume(result)
            }
            pending[id] = { reply -> if (reply == null) finish(null) else onReply(reply, ::finish) }
            done.invokeOnCancellation { main.post { pending.remove(id) } }
            send(message.put("id", id)) { finish(null) }
        }

    /** Sends [message] once the page is listening, or runs [failed] when no page comes in time. */
    private fun send(message: JSONObject, failed: () -> Unit) {
        port?.let { return it.postMessage(message) }
        var sent = false
        val attempt = {
            if (!sent) {
                sent = true
                port?.postMessage(message) ?: failed()
            }
        }
        waitingForPort += attempt
        main.postDelayed({
            if (!sent) {
                waitingForPort.remove(attempt)
                attempt()
            }
        }, PORT_WAIT_MS)
    }

    private fun receive(message: JSONObject) {
        when (message.optString("type")) {
            "icon" -> {
                val page = message.optString("page")
                val data = message.optString("data")
                val icon = decodeDataImage(data) ?: return
                onIcon(page, icon)
            }
            "openBehind" -> onOpenBehind(message.optString("url"))
            "password" -> PasswordField.of(message.optString("state"))?.let(onPasswordField)
            "fields" -> fields(message)
            "passkey" -> onPasskeyField()
            "fetched", "answer", "saved" -> pending[message.optInt("id")]?.invoke(message)
        }
    }

    /** The page's fields, for Android Autofill, filled only while the page that sent them is shown. */
    private fun fields(message: JSONObject) {
        val session = attached ?: return
        val from = port ?: return
        // With its scheme: Android 10 reads a site without one as no site at all, and the
        // password manager would then be told no site for the form.
        // A frame's fields, such as a payment provider's card form, are its own site's: the
        // origin the background read from the engine for that frame (fields.js).
        val page = android.net.Uri.parse(if (message.has("origin")) message.optString("origin") else from.sender.url)
        if (message.has("origin") && page.scheme !in setOf("http", "https")) return
        val site = page.host?.let { "${page.scheme}://$it" }.orEmpty()
        // The page fills only the fields it told as this set.
        val set = message.optInt("set")
        PageFields.report(session, PageFields.parse(message, site) { values ->
            if (port == from && values.isNotEmpty()) {
                val fill = JSONObject()
                values.forEach { (index, value) -> fill.put(index.toString(), value) }
                from.postMessage(JSONObject().put("type", "fill").put("values", fill).put("set", set))
            }
        })
    }

    private fun endAll() {
        val waiting = pending.values.toList()
        pending.clear()
        waiting.forEach { it(null) }
    }

    companion object {
        /** Where the built-in extension lives in the app's assets. */
        const val LOCATION = "resource://android/assets/okapi/"
        const val ID = "bridge@okapi.jrny.app"

        /** The name the content script connects to (`runtime.connectNative`). */
        private const val NATIVE_APP = "okapi"

        /** How long a request waits for the page's content script to start. */
        private const val PORT_WAIT_MS = 5_000L

        const val MAX_FETCH_BYTES = 25 * 1024 * 1024

        /** The largest side an icon is decoded at, in pixels. Larger images are scaled down on the way. */
        private const val MAX_ICON_SIDE = 256

        /** The image in a `data:image/...;base64,...` address, or null. */
        fun decodeDataImage(data: String): Bitmap? {
            if (!data.startsWith("data:image/", ignoreCase = true)) return null
            val comma = data.indexOf(',')
            if (comma < 0 || !data.substring(0, comma).endsWith(";base64", ignoreCase = true)) return null
            val bytes = runCatching { Base64.getDecoder().decode(data.substring(comma + 1)) }.getOrNull() ?: return null
            // A small file can still be a huge picture: it is read at no more than an icon needs.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_ICON_SIDE) sample *= 2
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }
}
