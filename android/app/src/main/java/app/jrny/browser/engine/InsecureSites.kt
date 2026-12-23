package app.jrny.browser.engine

import app.jrny.browser.profile.WebProfile
import org.json.JSONObject
import org.mozilla.geckoview.WebExtension
import java.math.BigInteger
import java.util.Locale

/**
 * Lets one site open over http while "Only secure connections" is on (SPEC, "Secure
 * connections"). GeckoView 162 has no call for that, so the built-in extension's background
 * script does it, with a privileged API of its own (`assets/okapi/engine`): it gives the site the
 * engine's own HTTPS-Only exception, for one Profile's store, until the app's process ends.
 *
 * Use it on the main thread, where GeckoView calls it too.
 */
object InsecureSites {
    private var port: WebExtension.Port? = null
    private var nextId = 1
    private val pending = mutableMapOf<Int, (Boolean) -> Unit>()

    private val portDelegate = object : WebExtension.PortDelegate {
        override fun onPortMessage(message: Any, port: WebExtension.Port) {
            val reply = message as? JSONObject ?: return
            pending.remove(reply.optInt("id"))?.invoke(reply.optBoolean("ok"))
        }

        override fun onDisconnect(port: WebExtension.Port) {
            if (port != this@InsecureSites.port) return
            this@InsecureSites.port = null
            val waiting = pending.values.toList()
            pending.clear()
            waiting.forEach { it(false) }
        }
    }

    /** Takes the background script's connection, once the built-in [extension] is installed. */
    fun listen(extension: WebExtension) {
        extension.setMessageDelegate(object : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) {
                this@InsecureSites.port = port
                port.setDelegate(portDelegate)
            }
        }, NATIVE_APP)
    }

    /**
     * Lets the site of [url] load over http in [profile]'s store until the app's process ends.
     * [then] gets true once it may, or false when the engine couldn't be told.
     */
    fun allow(url: String, profile: WebProfile, then: (Boolean) -> Unit) {
        val line = port ?: return then(false)
        val id = nextId++
        pending[id] = then
        line.postMessage(
            JSONObject()
                .put("type", "allowInsecure")
                .put("id", id)
                .put("url", url)
                .put("contextId", engineContextId(profile.name))
                .put("private", profile.isPrivate),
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
