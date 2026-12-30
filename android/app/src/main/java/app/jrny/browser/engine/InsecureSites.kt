package app.jrny.browser.engine

import android.os.Handler
import android.os.Looper
import app.jrny.browser.profile.PageHold
import app.jrny.browser.profile.WebProfile
import org.json.JSONObject
import org.mozilla.geckoview.WebExtension
import java.math.BigInteger
import java.util.Locale

/**
 * Engine calls for one Profile's store that GeckoView 162 has none for, made by the built-in
 * extension's background script with a privileged API of its own (`assets/okapi/engine`): an
 * http site while "Only secure connections" is on (SPEC, "Secure connections"), a refused
 * certificate ([CertificateExceptions]), clearing one site's data (SPEC, "Connection security"),
 * and an extension's frame in a page (SPEC, "Extensions").
 *
 * Use it on the main thread, where GeckoView calls it too.
 */
object InsecureSites {
    private var port: WebExtension.Port? = null
    private var nextId = 1
    private val pending = mutableMapOf<Int, (JSONObject?) -> Unit>()
    /** Requests made before the background script connected, sent once it does. */
    private val beforeConnecting = mutableListOf<() -> Unit>()

    private val portDelegate = object : WebExtension.PortDelegate {
        override fun onPortMessage(message: Any, port: WebExtension.Port) {
            val reply = message as? JSONObject ?: return
            pending.remove(reply.optInt("id"))?.invoke(reply)
        }

        override fun onDisconnect(port: WebExtension.Port) {
            if (port != this@InsecureSites.port) return
            this@InsecureSites.port = null
            val waiting = pending.values.toList()
            pending.clear()
            waiting.forEach { it(null) }
        }
    }

    /** Takes the background script's connection, once the built-in [extension] is installed. */
    fun listen(extension: WebExtension) {
        extension.setMessageDelegate(object : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) {
                this@InsecureSites.port = port
                port.setDelegate(portDelegate)
                val waiting = beforeConnecting.toList()
                beforeConnecting.clear()
                waiting.forEach { it() }
            }
        }, NATIVE_APP)
    }

    /**
     * Lets the site of [url] load over http in [profile]'s store until the app's process ends.
     * [then] gets true once it may, or false when the engine couldn't be told.
     */
    fun allow(url: String, profile: WebProfile, then: (Boolean) -> Unit) =
        ask("allowInsecure", profile, { it?.optBoolean("ok") == true }, then) { put("url", url) }

    /**
     * Lets [certificate], base64 DER, through for [host] on [port] in [profile]'s store until the
     * app's process ends ([CertificateExceptions]). [then] gets true once it may, or false when
     * the engine couldn't be told or refused, as for a host with HSTS.
     */
    fun allowCertificate(host: String, port: Int, profile: WebProfile, certificate: String, then: (Boolean) -> Unit) =
        ask("allowCertificate", profile, { it?.optBoolean("ok") == true }, then) {
            put("host", host)
            put("port", port)
            put("certificate", certificate)
        }

    /**
     * Connects to [host] on [port] from [profile]'s store, without cookies and without sending a
     * request, to read the certificate the site shows ([CertificateExceptions]). [then] gets the
     * engine's answer: `certificate` (base64 DER), `overridable` and `hsts`, or null when it
     * couldn't connect.
     */
    fun inspectCertificate(host: String, port: Int, profile: WebProfile, then: (JSONObject?) -> Unit) =
        ask("inspectCertificate", profile, { reply -> reply?.optJSONObject("result")?.takeIf { reply.optBoolean("ok") } }, then) {
            put("host", host)
            put("port", port)
        }

    /**
     * Clears the cookies and storage of [host]'s site, its subdomains included, in [profile]'s
     * store only. [then] gets true once they are gone, or false when the engine couldn't be told
     * or hasn't answered within [Engine.CLEAR_WAIT_MS]. A page asked for meanwhile waits ([PageHold]).
     */
    fun clearSiteData(host: String, profile: WebProfile, then: (Boolean) -> Unit) {
        PageHold.hold(profile)
        var answered = false
        val answer = { cleared: Boolean ->
            if (!answered) {
                answered = true
                try {
                    then(cleared)
                } finally {
                    PageHold.unhold(profile)
                }
            }
        }
        Handler(Looper.getMainLooper()).postDelayed({ answer(false) }, Engine.CLEAR_WAIT_MS)
        ask("clearSiteData", profile, { it?.optBoolean("ok") == true }, answer) { put("host", host) }
    }

    /**
     * The sites, by registrable domain and in order, that keep cookies or site storage in
     * [profile]'s store, as the engine's cookie service and quota manager have them; null when
     * the engine couldn't be asked.
     */
    fun sitesWithData(profile: WebProfile, then: (List<String>?) -> Unit) =
        ask("sitesWithData", profile, { reply ->
            reply?.takeIf { it.optBoolean("ok") }?.optJSONArray("result")?.let { sites -> List(sites.length()) { sites.optString(it) }.filter(String::isNotEmpty) }
        }, then) {}

    /**
     * How many cookies [profile]'s store holds, as the engine's cookie service has them, in memory
     * for a private store; null when the engine couldn't be asked. Tests read through it what no
     * page can reach, such as an ended private store.
     */
    fun cookieCount(profile: WebProfile, then: (Int?) -> Unit) =
        ask("cookieCount", profile, { reply -> reply?.takeIf { it.optBoolean("ok") }?.optInt("result") }, then) {}

    /**
     * Deletes everything the session context [contextId] keeps, as GeckoView's
     * `clearDataForSessionContext` does, and gives [then] true once the engine has finished every
     * part of it, or false when the engine couldn't be told or a part failed.
     */
    fun clearContext(contextId: String, then: (Boolean) -> Unit) {
        val line = port ?: return then(false)
        val id = nextId++
        pending[id] = { then(it?.optBoolean("ok") == true) }
        line.postMessage(JSONObject().put("type", "clearContext").put("id", id).put("contextId", engineContextId(contextId)))
    }

    /**
     * Gives [then] true once the extension [id] runs its background page, waiting for it to start
     * and, at the app's start, for the built-in extension to connect; false when it never will.
     */
    fun backgroundStarted(id: String, then: (Boolean) -> Unit) {
        val line = port ?: return run { beforeConnecting += { backgroundStarted(id, then) } }
        val reply = nextId++
        pending[reply] = { then(it?.optBoolean("ok") == true && it.optBoolean("result")) }
        line.postMessage(JSONObject().put("type", "backgroundStarted").put("id", reply).put("extension", id))
    }

    /**
     * Gives [then] true when an extension's script may put the extension's page at [url] into the
     * page at [source] as a frame: only a page its `web_accessible_resources` let that page load,
     * or any of its pages into one of its own. False when the engine couldn't be asked.
     */
    fun webAccessible(url: String, source: String, then: (Boolean) -> Unit) {
        val line = port ?: return then(false)
        val reply = nextId++
        pending[reply] = { then(it?.optBoolean("ok") == true && it.optBoolean("result")) }
        line.postMessage(JSONObject().put("type", "webAccessible").put("id", reply).put("url", url).put("source", source))
    }

    /**
     * Forgets the engine's own memory of the client certificates the session context [contextId]
     * chose for its sites, refusals included, which the engine's wipe of the context leaves
     * (SPEC, "Client certificates"). Nothing happens before the built-in extension runs, and then
     * the engine has remembered nothing yet.
     */
    fun forgetClientCertificates(contextId: String) {
        val line = port ?: return
        line.postMessage(JSONObject().put("type", "forgetClientCertificates").put("id", nextId++).put("contextId", engineContextId(contextId)))
    }

    /** Sends the background script a request of [type] for [profile]'s store, and [then] what [read] makes of its reply. */
    private fun <T> ask(type: String, profile: WebProfile, read: (JSONObject?) -> T, then: (T) -> Unit, fill: JSONObject.() -> Unit) {
        val line = port ?: return then(read(null))
        val id = nextId++
        pending[id] = { then(read(it)) }
        line.postMessage(
            JSONObject()
                .put("type", type)
                .put("id", id)
                .put("contextId", engineContextId(profile.name))
                .put("private", profile.isPrivate)
                .apply(fill),
        )
    }

    /**
     * The name the engine itself gives the session context [contextId], as GeckoView's
     * `StorageController.createSafeSessionContextId` makes it: "gvctx" and the id's bytes in hex.
     */
    internal fun engineContextId(contextId: String): String =
        String.format(Locale.ROOT, "gvctx%x", BigInteger(contextId.toByteArray())).lowercase(Locale.ROOT)

    /** The name the background script connects to (`runtime.connectNative`). */
    private const val NATIVE_APP = "okapi_engine"
}
