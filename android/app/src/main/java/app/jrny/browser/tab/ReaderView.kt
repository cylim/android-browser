package app.jrny.browser.tab

import app.jrny.browser.address.WebAddress
import app.jrny.browser.profile.WebProfile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.NavigationDelegate
import org.mozilla.geckoview.GeckoSessionSettings
import java.util.Base64

/**
 * A page's article as the built-in extension's `reader.js` hands it over: what Mozilla's
 * Readability found, its HTML already cleaned to elements that run and load nothing but images.
 * The page wrote all of it, so none of it is trusted (SPEC, "Reader view").
 */
@Serializable
data class Article(
    val title: String = "",
    val byline: String = "",
    val siteName: String = "",
    val lang: String = "",
    val dir: String = "ltr",
    val html: String = "",
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** The article in [answer], the page's JSON, or null when it holds none. */
        fun parse(answer: String): Article? =
            runCatching { json.decodeFromString<Article>(answer) }.getOrNull()?.takeIf { it.html.isNotBlank() }
    }

    /** As JSON, which [parse] reads back: how the reading list keeps a copy. */
    fun toJson(): String = json.encodeToString(serializer(), this)
}

/** The browser's theme colors for the reader page, as CSS colors (`#rrggbb`). */
data class ReaderColors(val background: String, val text: String, val secondary: String, val link: String)

/**
 * Reader view of one page: its [article] shown in a session of its own over the Tab's page, which
 * stays loaded beneath it, so closing Reader view shows the page as it was (SPEC, "Reader view").
 *
 * The article is untrusted, so the session keeps it apart three ways: it runs no scripts
 * (`allowJavascript(false)`); its page is a `data:` document, whose origin is opaque, with a
 * Content Security Policy that allows only images and its own style; and it loads nothing but that
 * page. A link the person taps goes to [onLink], for the Tab to load. The session uses the Tab's
 * store, so in a Private Tab its images stay in memory, and nothing goes into the history.
 */
class ReaderView private constructor(
    /** The address of the page the article is from, which the address field keeps showing. */
    val address: String,
    val article: Article,
    val session: GeckoSession,
) {
    fun close() = session.close()

    companion object {
        /**
         * Opens [article], from the page at [address], in a new session of [profile]'s store,
         * with [note] above it when it isn't the page's own article now.
         */
        fun open(
            runtime: GeckoRuntime,
            profile: WebProfile,
            address: String,
            article: Article,
            colors: ReaderColors,
            note: String? = null,
            onLink: (String) -> Unit,
        ): ReaderView {
            val page = ReaderPage.dataUri(ReaderPage.html(article, address, colors, note))
            val settings = GeckoSessionSettings.Builder()
                .contextId(profile.name)
                .usePrivateMode(profile.isPrivate)
                .useTrackingProtection(false)
                .allowJavascript(false)
                .build()
            val session = GeckoSession(settings)
            session.navigationDelegate = object : NavigationDelegate {
                override fun onLoadRequest(session: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
                    if (request.uri == page) return GeckoResult.allow()
                    // Only the person's tap leaves the article, and only for a web page, which
                    // loads in the Tab. A page can't navigate here by itself: it runs no scripts.
                    if (request.hasUserGesture && !request.isRedirect && WebAddress.isWebAddress(request.uri)) onLink(request.uri)
                    return GeckoResult.deny()
                }

                override fun onSubframeLoadRequest(session: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> =
                    GeckoResult.deny()

                override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? = null
            }
            session.open(runtime)
            session.load(GeckoSession.Loader().uri(page).flags(GeckoSession.LOAD_FLAGS_FORCE_ALLOW_DATA_URI))
            return ReaderView(address, article, session)
        }
    }
}

/** The reader page: a whole HTML document Okapi writes around an [Article] (SPEC, "Reader view"). */
object ReaderPage {
    /**
     * The policy the reader page holds itself to, from its first element: no scripts, frames,
     * forms, fonts or fetches; images only from the web, over `https` unless the page itself was
     * on `http`, or written into the page; and only its own style.
     */
    fun policy(address: String): String {
        val images = if (address.startsWith("http:", ignoreCase = true)) "http: https: data:" else "https: data:"
        return "default-src 'none'; img-src $images; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"
    }

    /** The page for [article], from [address], in the browser's [colors], with Okapi's [note] first. */
    fun html(article: Article, address: String, colors: ReaderColors, note: String? = null): String {
        val dir = if (article.dir == "rtl") "rtl" else "ltr"
        val lang = article.lang.takeIf { LANG.matches(it) }?.let { " lang=\"$it\"" }.orEmpty()
        val site = article.siteName.ifBlank { WebAddress.hostOf(address).removePrefix("www.") }
        return buildString {
            append("<!DOCTYPE html><html dir=\"$dir\"$lang><head>")
            append("<meta http-equiv=\"Content-Security-Policy\" content=\"${policy(address)}\">")
            append("<meta charset=\"utf-8\"><meta name=\"referrer\" content=\"no-referrer\">")
            append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
            append("<title>").append(escape(article.title)).append("</title>")
            append("<style>").append(style(colors)).append("</style></head><body><main>")
            if (note != null) append("<p class=\"note\" id=\"okapi-note\">").append(escape(note)).append("</p>")
            append("<p class=\"site\">").append(escape(site)).append("</p>")
            if (article.title.isNotBlank()) append("<h1 class=\"title\">").append(escape(article.title)).append("</h1>")
            if (article.byline.isNotBlank()) append("<p class=\"byline\">").append(escape(article.byline)).append("</p>")
            append("<article>").append(article.html).append("</article></main></body></html>")
        }
    }

    /** [html] as the `data:` address the reader session loads. */
    fun dataUri(html: String): String =
        "data:text/html;charset=utf-8;base64," + Base64.getEncoder().encodeToString(html.toByteArray())

    /** [text] safe between HTML tags and inside a quoted attribute. */
    fun escape(text: String): String = buildString(text.length) {
        for (c in text) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(c)
        }
    }

    private val LANG = Regex("[A-Za-z]{1,8}(-[A-Za-z0-9]{1,8})*")
    private val COLOR = Regex("#[0-9a-fA-F]{6}")

    // Text size comes from the engine, which scales every page's text as Settings say (SPEC, "Text size").
    private fun style(colors: ReaderColors): String {
        fun c(value: String) = value.takeIf { COLOR.matches(it) } ?: "inherit"
        return """
            html { background: ${c(colors.background)}; color: ${c(colors.text)}; }
            body { margin: 0; padding: 24px 16px 48px; font: 18px/1.6 serif; overflow-wrap: break-word; }
            main { max-width: 38em; margin: 0 auto; }
            .note { border-block-end: 1px solid ${c(colors.secondary)}; padding-block-end: 16px; font: 15px/1.4 sans-serif; margin: 0 0 24px; }
            .site, .byline { color: ${c(colors.secondary)}; font: 15px/1.4 sans-serif; margin: 0 0 8px; }
            .title { font: bold 28px/1.25 sans-serif; margin: 0 0 8px; }
            article { margin-top: 24px; }
            a { color: ${c(colors.link)}; }
            img { max-width: 100%; height: auto; }
            figure { margin: 16px 0; }
            figcaption { color: ${c(colors.secondary)}; font-size: 15px; }
            pre { overflow-x: auto; white-space: pre-wrap; }
            blockquote { margin: 16px 0; padding-inline-start: 16px; border-inline-start: 3px solid ${c(colors.secondary)}; }
            table { border-collapse: collapse; display: block; overflow-x: auto; }
            td, th { border: 1px solid ${c(colors.secondary)}; padding: 4px 8px; }
        """.trimIndent()
    }
}
