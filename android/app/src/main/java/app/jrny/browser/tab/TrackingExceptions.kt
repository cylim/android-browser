package app.jrny.browser.tab

import org.json.JSONException
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission

/**
 * The engine's exception from its fingerprinter and cryptominer lists for one site (SPEC,
 * "Fingerprinters and cryptominers"). GeckoView hands it over for the page's own address, but
 * the engine looks it up under the site's host and port over https, whatever the page's scheme
 * (Gecko's ContentBlockingAllowList::RecomputePrincipal). So an http page needs both.
 */
object TrackingExceptions {
    /** [exception] for the page's own address, and for an http page also the one the engine reads. */
    fun forSite(exception: ContentPermission): List<ContentPermission> {
        if (!exception.uri.startsWith(HTTP)) return listOf(exception)
        val overHttps = try {
            val json = exception.toJson()
            json.put("uri", HTTPS + exception.uri.removePrefix(HTTP))
            // The principal's address is its "0" field, in GeckoView's own serialized form.
            json.put("principal", json.getString("principal").replace("\"0\":\"$HTTP", "\"0\":\"$HTTPS"))
            // toJson gives the Profile's context id as it is, and fromJson wants it as the engine keeps it.
            exception.contextId?.let { id -> json.put("contextId", "gvctx" + id.toByteArray().joinToString("") { "%02x".format(it) }) }
            ContentPermission.fromJson(json)
        } catch (_: JSONException) {
            null
        }
        return listOfNotNull(exception, overHttps)
    }

    private const val HTTP = "http://"
    private const val HTTPS = "https://"
}
