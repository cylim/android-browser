package app.jrny.browser.tab

import java.security.Principal
import org.mozilla.geckoview.GeckoSession.PromptDelegate

/**
 * A site at [host] asks for a certificate that identifies the person, as an employer's or a
 * government's sign-in may (SPEC, "Client certificates"). The person picks one of the
 * certificates installed on the device in Android's own chooser, or none, and [choose] passes
 * its name (its alias) to the engine, which reads the key from Android itself.
 *
 * The page's connections can ask several times at once, and every request waits for the one
 * answer.
 */
class ClientCertificateAsk internal constructor(
    val host: String,
    /** The authorities whose certificates the site takes, or null for any. */
    val issuers: Array<Principal>?,
    /** A Private Tab asks: Android's chooser isn't told the site. */
    val private: Boolean,
    private val store: String,
    first: PromptAnswer<PromptDelegate.CertificateRequest>,
) {
    private val waiting = mutableListOf(first)
    private var answered = false

    /** True once Android's chooser was opened for it, so a window made again doesn't open it twice. */
    var opened: Boolean = false

    internal fun alsoAnswers(request: PromptAnswer<PromptDelegate.CertificateRequest>) {
        when {
            !answered -> waiting += request
            refused -> request.confirm { it.confirm(null) }
            else -> request.dismiss()
        }
    }

    /** True once the person chose no certificate. */
    var refused: Boolean = false
        private set

    /**
     * The certificate the person chose, by its alias, or null for none. None is an answer too:
     * the engine goes on without a certificate. A dismissed request never reaches the engine's
     * callback, so the site's connection would wait forever.
     */
    fun choose(alias: String?) {
        if (answered) return
        answered = true
        refused = alias == null
        if (alias != null) ClientCertificates.remember(store, host, alias)
        waiting.forEach { request -> request.confirm { it.confirm(alias) } }
        waiting.clear()
    }

    /**
     * The page or its Tab went before the person answered: the requests get no answer, so the
     * engine keeps none for the site, and the connections end with the page.
     */
    fun drop() {
        if (answered) return
        answered = true
        waiting.forEach { it.dismiss() }
        waiting.clear()
    }
}

/**
 * The certificate each Profile's store chose for each host, so the person isn't asked again on
 * every connection. Kept in memory only: it goes when the store is cleared, as when a Private
 * Tab's session ends or the Profile's data is cleared, and when the app ends. A store never sees
 * another's choice. Main thread only.
 */
object ClientCertificates {
    private val chosen = mutableMapOf<String, MutableMap<String, String>>()

    internal fun remember(store: String, host: String, alias: String) {
        chosen.getOrPut(store) { mutableMapOf() }[host] = alias
    }

    /** The alias [store] chose for [host], or null. */
    internal fun chosen(store: String, host: String): String? = chosen[store]?.get(host)

    /** Forgets every choice of [store]. */
    fun forget(store: String) {
        chosen.remove(store)
    }
}
