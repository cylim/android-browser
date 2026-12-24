package app.jrny.browser.window

import app.jrny.browser.site.SiteOrigin
import java.net.URI
import java.net.URISyntaxException

/**
 * A site's web app, from the manifest its page names, when the manifest asks for a window of its
 * own (SPEC, "Web apps"). Everything in it comes from the site, so it is checked here: the start
 * and the scope are on the page's own origin, the start is inside the scope, the name is short,
 * and colors are opaque.
 */
data class WebApp(
    /** The page the app opens at. */
    val start: String,
    /** The addresses that are the app's own: everything at or under this one. */
    val scope: String,
    val name: String,
    /** The color of its bar, or null for the app's own. */
    val themeColor: Int?,
    /** The color the window shows before the page has drawn, or null. */
    val backgroundColor: Int?,
    /** Its icon's address, the one closest to [ICON_PX] wide, or null for the site's icon. */
    val icon: String? = null,
) {
    /** Whether [url] is the app's own, so the window shows no address for it. */
    fun inScope(url: String?): Boolean {
        val address = parse(url) ?: return false
        val scope = parse(scope) ?: return false
        return SiteOrigin.of(url) == SiteOrigin.of(this.scope) && address.rawPath.orEmpty().ifEmpty { "/" }.startsWith(scope.rawPath.orEmpty().ifEmpty { "/" })
    }

    /** One of a manifest's icons: its address, its widths (0 for "any"), and whether it is a plain icon. */
    data class Icon(val src: String, val sizes: List<Int>, val purposeAny: Boolean)

    companion object {
        const val MAX_NAME = 64
        const val ICON_PX = 192

        /** The displays that ask for a window of the app's own. "browser" doesn't. */
        private val OWN_WINDOW = setOf("standalone", "fullscreen", "minimal-ui")

        /**
         * The web app the processed manifest of [page] describes, or null when it asks for no
         * window of its own or doesn't belong to [page]'s origin.
         */
        fun of(
            page: String?,
            startUrl: String?,
            scope: String?,
            name: String?,
            shortName: String?,
            display: String?,
            themeColor: String?,
            backgroundColor: String?,
            icons: List<Icon> = emptyList(),
        ): WebApp? {
            if (display?.lowercase() !in OWN_WINDOW) return null
            val origin = SiteOrigin.of(page) ?: return null
            val start = startUrl?.takeIf { SiteOrigin.of(it) == origin && parse(it) != null } ?: page ?: return null
            // A scope elsewhere, or one the start isn't in, falls back to the start's folder.
            val folder = start.substringBefore('?').substringBefore('#').substringBeforeLast('/') + "/"
            val shown = (name?.takeIf { it.isNotBlank() } ?: shortName?.takeIf { it.isNotBlank() } ?: origin.host).trim().take(MAX_NAME)
            val candidate = WebApp(start, scope ?: folder, shown, color(themeColor), color(backgroundColor), bestIcon(icons, origin))
            return if (SiteOrigin.of(scope) == origin && candidate.inScope(start)) candidate else candidate.copy(scope = folder)
        }

        /** The web app in the manifest the engine processed for [page] (`onWebAppManifest`), or null. */
        fun fromManifest(manifest: org.json.JSONObject, page: String?): WebApp? {
            fun text(key: String) = manifest.optString(key).takeIf { manifest.has(key) && it.isNotEmpty() }
            val list = manifest.optJSONArray("icons")
            val icons = (0 until (list?.length() ?: 0)).mapNotNull { index ->
                val icon = list?.optJSONObject(index) ?: return@mapNotNull null
                val src = icon.optString("src").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                fun strings(key: String): List<String> = icon.optJSONArray(key)?.let { array -> (0 until array.length()).map { array.optString(it) } }
                    ?: icon.optString(key).split(' ').filter(String::isNotEmpty)
                val sizes = strings("sizes").mapNotNull { size -> if (size == "any") 0 else size.substringBefore('x').toIntOrNull() }
                val purposes = strings("purpose")
                Icon(src, sizes, purposes.isEmpty() || "any" in purposes)
            }
            return of(page, text("start_url"), text("scope"), text("name"), text("short_name"), text("display"), text("theme_color"), text("background_color"), icons)
        }

        /** The plain icon on the site's origin closest to [ICON_PX] wide: a larger one before a smaller one. */
        private fun bestIcon(icons: List<Icon>, origin: SiteOrigin): String? {
            fun distance(size: Int) = when {
                size == 0 -> 0
                size >= ICON_PX -> size - ICON_PX
                else -> (ICON_PX - size) * 2
            }
            return icons.filter { it.purposeAny && SiteOrigin.of(it.src) == origin }
                .minByOrNull { icon -> icon.sizes.minOfOrNull(::distance) ?: Int.MAX_VALUE }
                ?.src
        }

        /**
         * A color as GeckoView hands over a manifest's (`#AARRGGBB`, or `#RRGGBB`), made opaque, or
         * null for any other text.
         */
        fun color(text: String?): Int? {
            val hex = text?.trim()?.takeIf { it.startsWith("#") }?.substring(1) ?: return null
            if ((hex.length != 6 && hex.length != 8) || !hex.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }) return null
            return hex.takeLast(6).toIntOrNull(16)?.let { it or 0xFF000000.toInt() }
        }

        private fun parse(url: String?): URI? = try {
            url?.let(::URI)?.takeIf { it.scheme == "https" || it.scheme == "http" }
        } catch (_: URISyntaxException) {
            null
        }
    }
}
