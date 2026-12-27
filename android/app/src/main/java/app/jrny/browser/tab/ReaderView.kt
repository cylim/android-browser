package app.jrny.browser.tab

import app.jrny.browser.address.WebAddress
import app.jrny.browser.engine.closeShown
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.settings.ReaderStyle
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
    /** Each paragraph's text, by its element's id in [html], for Listen to read aloud (SPEC, "Listen"). */
    val say: List<Said> = emptyList(),
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** The article in [answer], the page's JSON, or null when it holds none. */
        fun parse(answer: String): Article? =
            runCatching { json.decodeFromString<Article>(answer) }.getOrNull()?.takeIf { it.html.isNotBlank() }
                ?.let { article -> article.copy(say = article.say.filter(Said::valid).take(MAX_SAY)) }

        /** The most paragraphs Listen reads of one article. */
        const val MAX_SAY = 5_000
    }

    /** What Listen says, in order: the title, then the paragraphs. Empty when the article has none to say. */
    fun spoken(): List<Said> =
        if (say.isEmpty()) emptyList() else listOfNotNull(Said(ReaderPage.TITLE_ID, title).takeIf { title.isNotBlank() }) + say

    /** As JSON, which [parse] reads back: how the reading list keeps a copy. */
    fun toJson(): String = json.encodeToString(serializer(), this)
}

/** A paragraph of an article: the [id] of its element on the reader page, and its [text]. */
@Serializable
data class Said(val id: String, val text: String) {
    /** An id the reader page can point at (the extension keeps no other) and some text to say. */
    fun valid(): Boolean = ID.matches(id) && text.isNotBlank()

    private companion object {
        val ID = Regex("[\\w.:-]{1,64}")
    }
}

/**
 * How the reader page looks: its colors, as CSS colors (`#rrggbb`), its text in a [sans] serif
 * font or not, and its text's [size] in percent of the usual (SPEC, "Reader view").
 */
data class ReaderLook(
    val background: String,
    val text: String,
    val secondary: String,
    val link: String,
    val sans: Boolean = false,
    val size: Int = 100,
)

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
    /** The article shown, or null for a saved page, which shows as it was (SPEC, "Saved pages"). */
    val article: Article?,
    val session: GeckoSession,
    shownWith: ReaderLook,
    /** The document shown with a look. A saved page has one look, its own. */
    private val document: (ReaderLook) -> String,
) {
    /** How the article shows now. */
    var look = shownWith
        private set

    /** The `data:` address of the reader page now shown: the only page the session may load. */
    private var page = page(look)

    private fun page(look: ReaderLook) = ReaderPage.dataUri(document(look))

    /** The id of the paragraph Listen says, which the page marks and scrolls to (SPEC, "Listen"), or null. */
    var marked: String? = null
        private set

    private fun show() = session.load(GeckoSession.Loader().uri(page + marked?.let { "#$it" }.orEmpty()).flags(GeckoSession.LOAD_FLAGS_FORCE_ALLOW_DATA_URI))

    /**
     * Marks the element [id] and scrolls to it: the page's address goes to `#id` in the same
     * document, which its style marks as the `:target`, with no script.
     */
    fun mark(id: String) {
        if (article == null || id == marked) return
        marked = id
        show()
    }

    /**
     * Listen stopped: no paragraph stays marked. The address goes to an id no element has, so the
     * page stays where it is scrolled to.
     */
    fun unmark() {
        if (marked == null) return
        marked = null
        session.load(GeckoSession.Loader().uri("$page#okapi-unmarked").flags(GeckoSession.LOAD_FLAGS_FORCE_ALLOW_DATA_URI))
    }

    /** Shows the article with [look], as the person changed it, from its top. */
    fun restyle(look: ReaderLook) {
        if (look == this.look || article == null) return
        this.look = look
        page = page(look)
        show()
    }

    fun close() = session.closeShown()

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
            look: ReaderLook,
            note: String? = null,
            onLink: (String) -> Unit,
        ): ReaderView = open(runtime, profile, address, article, look, onLink) { shown -> ReaderPage.html(article, address, shown, note) }

        /**
         * Opens [page], the page saved of [address], in a new session of [profile]'s store, as
         * an article is: no scripts, an opaque origin, its policy first, and nothing loaded but
         * itself, with [note] above it (SPEC, "Saved pages").
         */
        fun openSaved(
            runtime: GeckoRuntime,
            profile: WebProfile,
            address: String,
            page: app.jrny.browser.library.SavedPage,
            look: ReaderLook,
            note: String,
            onLink: (String) -> Unit,
        ): ReaderView = open(runtime, profile, address, null, look, onLink) { page.html(note) }

        private fun open(
            runtime: GeckoRuntime,
            profile: WebProfile,
            address: String,
            article: Article?,
            look: ReaderLook,
            onLink: (String) -> Unit,
            document: (ReaderLook) -> String,
        ): ReaderView {
            val settings = GeckoSessionSettings.Builder()
                .contextId(profile.name)
                .usePrivateMode(profile.isPrivate)
                .useTrackingProtection(false)
                .allowJavascript(false)
                .build()
            val session = GeckoSession(settings)
            VisitedLinks.opened(session, profile)
            val reader = ReaderView(address, article, session, look, document)
            session.navigationDelegate = object : NavigationDelegate {
                override fun onLoadRequest(session: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
                    // The page itself, or a place in it: Listen's paragraph or a footnote. A data:
                    // address holds no '#', so what comes before one is the page's.
                    if (request.uri.substringBefore('#') == reader.page) return GeckoResult.allow()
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
            reader.show()
            return reader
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

    /** The page for [article], from [address], with [look], and with Okapi's [note] first. */
    fun html(article: Article, address: String, look: ReaderLook, note: String? = null): String {
        val dir = if (article.dir == "rtl") "rtl" else "ltr"
        val lang = article.lang.takeIf { LANG.matches(it) }?.let { " lang=\"$it\"" }.orEmpty()
        val site = article.siteName.ifBlank { WebAddress.hostOf(address).removePrefix("www.") }
        return buildString {
            append("<!DOCTYPE html><html dir=\"$dir\"$lang><head>")
            append("<meta http-equiv=\"Content-Security-Policy\" content=\"${policy(address)}\">")
            append("<meta charset=\"utf-8\"><meta name=\"referrer\" content=\"no-referrer\">")
            append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
            append("<title>").append(escape(article.title)).append("</title>")
            append("<style>").append(style(look)).append("</style></head><body><main>")
            if (note != null) append("<p class=\"note\" id=\"okapi-note\">").append(escape(note)).append("</p>")
            append("<p class=\"site\">").append(escape(site)).append("</p>")
            if (article.title.isNotBlank()) append("<h1 class=\"title\" id=\"$TITLE_ID\">").append(escape(article.title)).append("</h1>")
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

    /** The id of the article's title on the reader page, which Listen says first. */
    const val TITLE_ID = "okapi-title"

    private val LANG = Regex("[A-Za-z]{1,8}(-[A-Za-z0-9]{1,8})*")
    private val COLOR = Regex("#[0-9a-fA-F]{6}")

    // Settings → Text size scales every page's text, this one's too (SPEC, "Text size"), and the
    // reader's own size scales it again.
    private fun style(look: ReaderLook): String {
        fun c(value: String) = value.takeIf { COLOR.matches(it) } ?: "inherit"
        fun px(size: Int) = size * look.size.coerceIn(ReaderStyle.MIN_SIZE, ReaderStyle.MAX_SIZE) / 100
        val body = if (look.sans) "sans-serif" else "serif"
        return """
            html { background: ${c(look.background)}; color: ${c(look.text)}; }
            body { margin: 0; padding: 24px 16px 48px; font: ${px(18)}px/1.6 $body; overflow-wrap: break-word; }
            main { max-width: 38em; margin: 0 auto; }
            .note { border-block-end: 1px solid ${c(look.secondary)}; padding-block-end: 16px; font: ${px(15)}px/1.4 sans-serif; margin: 0 0 24px; }
            .site, .byline { color: ${c(look.secondary)}; font: ${px(15)}px/1.4 sans-serif; margin: 0 0 8px; }
            .title { font: bold ${px(28)}px/1.25 sans-serif; margin: 0 0 8px; }
            article { margin-top: 24px; }
            a { color: ${c(look.link)}; }
            img { max-width: 100%; height: auto; }
            figure { margin: 16px 0; }
            figcaption { color: ${c(look.secondary)}; font-size: ${px(15)}px; }
            pre { overflow-x: auto; white-space: pre-wrap; }
            blockquote { margin: 16px 0; padding-inline-start: 16px; border-inline-start: 3px solid ${c(look.secondary)}; }
            table { border-collapse: collapse; display: block; overflow-x: auto; }
            td, th { border: 1px solid ${c(look.secondary)}; padding: 4px 8px; }
            :target { background: color-mix(in srgb, ${c(look.link)} 18%, transparent); border-radius: 4px; scroll-margin-block: 30vh; }
        """.trimIndent()
    }
}
