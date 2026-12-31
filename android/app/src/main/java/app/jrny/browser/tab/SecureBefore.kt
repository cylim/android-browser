package app.jrny.browser.tab

import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import java.net.URI

/**
 * Whether a Profile reached a site over https before, so that an http address of it opens over
 * https only (SPEC, "Secure connections"). The engine's HTTPS-First tries https first, and falls
 * back to http by itself when the site doesn't answer, also when someone on the network blocks
 * its https. The Profile's history says where it went over https; a Private Tab asks its
 * Profile's history, and keeps nothing of its own.
 */
object SecureBefore {
    /** Whether the Profile's history has a page at an https origin. Repositories sets it. */
    @Volatile
    var inHistory: suspend (ProfileId, String) -> Boolean = { _, _ -> false }

    private val scope = MainScope()

    /**
     * The https origin, `https://host[:port]`, that the engine tries for the http [address] of a
     * site on the web; null for any other address and for a device on this phone or the person's
     * own network, which the engine doesn't try over https.
     */
    fun httpsOriginOf(address: String): String? {
        val uri = runCatching { URI(address) }.getOrNull() ?: return null
        if (!uri.scheme.equals("http", ignoreCase = true)) return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        if (host == "localhost" || host.endsWith(".localhost") || LocalNetwork.isLocal(host)) return null
        // An address by number: the engine tries none of those that stay on a network.
        if (host.startsWith("[") || host.all { it.isDigit() || it == '.' }) return null
        val port = uri.port.takeIf { it != -1 && it != 80 }?.let { ":$it" }.orEmpty()
        return "https://$host$port"
    }

    /** Gives [then], on the main thread, whether [profile]'s Profile reached [origin] over https before. */
    fun check(profile: WebProfile, origin: String, then: (Boolean) -> Unit) {
        val id = WebProfile.ownerOf(profile) ?: return then(false)
        scope.launch { then(runCatching { inHistory(id, origin) }.getOrDefault(false)) }
    }
}
