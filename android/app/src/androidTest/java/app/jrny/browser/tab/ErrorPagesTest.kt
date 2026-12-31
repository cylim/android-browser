package app.jrny.browser.tab

import android.util.Base64
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.ui.theme.accentOn
import app.jrny.browser.ui.theme.accentSurfaces
import app.jrny.browser.ui.theme.appColors
import org.mozilla.geckoview.WebRequestError

/** The page Okapi shows when a page can't be loaded (SPEC, "Error pages"). */
@RunWith(AndroidJUnit4::class)
class ErrorPagesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun html(address: String): String = String(Base64.decode(address.substringAfter(";base64,"), Base64.DEFAULT))

    /**
     * The engine can stop the page the person asked for as it reports the failure of the page
     * before. That page then loads again, whether the failure came before or after it started.
     */
    @Test
    fun aPageTheEngineDroppedWithThePageBeforesFailureLoadsAgain() {
        val gone = "http://127.0.0.1:9/gone"
        val next = app.jrny.browser.TestPages.page("<title>next</title>")
        val refused = WebRequestError(WebRequestError.ERROR_CONNECTION_REFUSED, WebRequestError.ERROR_CATEGORY_NETWORK)
        for (startedFirst in listOf(true, false)) {
            val tab = app.jrny.browser.TestPages.onMain {
                Tab(context, app.jrny.browser.profile.WebProfile.of(app.jrny.browser.profile.ProfileId("test-error-dropped-load")))
            }
            try {
                app.jrny.browser.TestPages.onMain {
                    val session = tab.session
                    val progress = session.progressDelegate!!
                    val pages = session.navigationDelegate!!
                    progress.onPageStart(session, gone)
                    tab.load(next)
                    // The engine drops it.
                    session.stop()
                    if (startedFirst) {
                        progress.onPageStop(session, false)
                        progress.onPageStart(session, next)
                    }
                    assertNull(pages.onLoadError(session, gone, refused))
                    assertNull(tab.loadError)
                    if (!startedFirst) progress.onPageStart(session, next)
                    progress.onPageStop(session, false)
                }
                app.jrny.browser.TestPages.await("the page, started first: $startedFirst", 15_000) { !tab.isLoading && tab.title == "next" }
            } finally {
                app.jrny.browser.TestPages.onMain { tab.destroy() }
            }
        }
    }

    /**
     * The engine can report a load's failure after the next page started, when a restored Tab's
     * reload fails as another load begins. That failure gets no error page, which would take the
     * newer page's place. The newer page's own failure still gets one.
     */
    @Test
    fun anOlderLoadsFailureReportedAfterTheNextPageStartedShowsNoErrorPage() {
        val gone = "http://127.0.0.1:9/gone"
        val next = "http://127.0.0.1:9/next"
        val refused = WebRequestError(WebRequestError.ERROR_CONNECTION_REFUSED, WebRequestError.ERROR_CATEGORY_NETWORK)
        val tab = app.jrny.browser.TestPages.onMain {
            Tab(context, app.jrny.browser.profile.WebProfile.of(app.jrny.browser.profile.ProfileId("test-error-older-load")))
        }
        try {
            app.jrny.browser.TestPages.onMain {
                val session = tab.session
                val progress = session.progressDelegate!!
                val pages = session.navigationDelegate!!
                progress.onPageStart(session, gone)
                progress.onPageStop(session, false)
                progress.onPageStart(session, next)
                assertNull(pages.onLoadError(session, gone, refused))
                assertNull(tab.loadError)
                assertTrue(tab.isLoading)
                assertTrue(pages.onLoadError(session, next, refused) != null)
                assertTrue(tab.loadError != null)
            }
        } finally {
            app.jrny.browser.TestPages.onMain { tab.destroy() }
        }
    }

    /** A refused certificate gets "Details", on a host the engine knows from HSTS too, and no other failure does. */
    @Test
    fun aRefusedCertificateHasDetailsOnAHostWithHstsToo() {
        fun refused(code: Int, category: Int = WebRequestError.ERROR_CATEGORY_SECURITY) =
            RefusedPage.of("https://nas.dev:8443/files", WebRequestError(code, category))
        assertEquals("nas.dev", refused(WebRequestError.ERROR_SECURITY_BAD_CERT)?.host)
        val hsts = refused(WebRequestError.ERROR_BAD_HSTS_CERT)
        assertEquals("nas.dev", hsts?.host)
        assertEquals(8443, hsts?.port)
        assertNull(refused(WebRequestError.ERROR_SECURITY_SSL))
        assertNull(refused(WebRequestError.ERROR_CONNECTION_REFUSED, WebRequestError.ERROR_CATEGORY_NETWORK))
    }

    @Test
    fun eachFailureIsToldInItsOwnWords() {
        fun kind(code: Int, category: Int = WebRequestError.ERROR_CATEGORY_NETWORK) = ErrorPages.kindOf(WebRequestError(code, category))
        assertEquals(ErrorPages.Kind.Dangerous, kind(WebRequestError.ERROR_SAFEBROWSING_PHISHING_URI, WebRequestError.ERROR_CATEGORY_SAFEBROWSING))
        assertEquals(ErrorPages.Kind.Insecure, kind(WebRequestError.ERROR_SECURITY_BAD_CERT, WebRequestError.ERROR_CATEGORY_SECURITY))
        assertEquals(ErrorPages.Kind.HttpOnly, kind(WebRequestError.ERROR_HTTPS_ONLY, WebRequestError.ERROR_CATEGORY_SECURITY))
        assertEquals(ErrorPages.Kind.NotFound, kind(WebRequestError.ERROR_UNKNOWN_HOST, WebRequestError.ERROR_CATEGORY_URI))
        // Offline, a name that can't be looked up, or a connection to one the engine remembers, is no connection, not a typo or a site that is down.
        assertEquals(ErrorPages.Kind.Offline, ErrorPages.kindOf(WebRequestError(WebRequestError.ERROR_UNKNOWN_HOST, WebRequestError.ERROR_CATEGORY_URI), online = false))
        assertEquals(ErrorPages.Kind.Offline, ErrorPages.kindOf(WebRequestError(WebRequestError.ERROR_CONNECTION_REFUSED, WebRequestError.ERROR_CATEGORY_NETWORK), online = false))
        // A certificate stays a certificate error.
        assertEquals(ErrorPages.Kind.Insecure, ErrorPages.kindOf(WebRequestError(WebRequestError.ERROR_SECURITY_BAD_CERT, WebRequestError.ERROR_CATEGORY_SECURITY), online = false))
        assertEquals(ErrorPages.Kind.Offline, kind(WebRequestError.ERROR_OFFLINE))
        // Online, a site that is slow or breaks off is told as such, not as no connection.
        assertEquals(ErrorPages.Kind.TimedOut, kind(WebRequestError.ERROR_NET_TIMEOUT))
        assertEquals(ErrorPages.Kind.TimedOut, kind(WebRequestError.ERROR_NET_INTERRUPT))
        assertEquals(ErrorPages.Kind.TimedOut, kind(WebRequestError.ERROR_NET_RESET))
        assertEquals(ErrorPages.Kind.Offline, ErrorPages.kindOf(WebRequestError(WebRequestError.ERROR_NET_TIMEOUT, WebRequestError.ERROR_CATEGORY_NETWORK), online = false))
        assertEquals(ErrorPages.Kind.Refused, kind(WebRequestError.ERROR_CONNECTION_REFUSED))
        // A secure connection that couldn't be set up isn't told as someone posing as the site.
        assertEquals(ErrorPages.Kind.SecureFailed, kind(WebRequestError.ERROR_SECURITY_SSL, WebRequestError.ERROR_CATEGORY_SECURITY))
        assertEquals(ErrorPages.Kind.Insecure, kind(WebRequestError.ERROR_BAD_HSTS_CERT, WebRequestError.ERROR_CATEGORY_SECURITY))
        assertEquals(ErrorPages.Kind.RedirectLoop, kind(WebRequestError.ERROR_REDIRECT_LOOP))
        assertEquals(ErrorPages.Kind.Proxy, kind(WebRequestError.ERROR_PROXY_CONNECTION_REFUSED))
        assertEquals(ErrorPages.Kind.Proxy, kind(WebRequestError.ERROR_UNKNOWN_PROXY_HOST))
        assertEquals(ErrorPages.Kind.BadContent, kind(WebRequestError.ERROR_CORRUPTED_CONTENT, WebRequestError.ERROR_CATEGORY_CONTENT))
        assertEquals(ErrorPages.Kind.BadContent, kind(WebRequestError.ERROR_UNSAFE_CONTENT_TYPE, WebRequestError.ERROR_CATEGORY_CONTENT))
        assertEquals(ErrorPages.Kind.BadContent, kind(WebRequestError.ERROR_INVALID_CONTENT_ENCODING, WebRequestError.ERROR_CATEGORY_CONTENT))
        assertEquals(ErrorPages.Kind.BadAddress, kind(WebRequestError.ERROR_MALFORMED_URI, WebRequestError.ERROR_CATEGORY_URI))
        assertEquals(ErrorPages.Kind.BadAddress, kind(WebRequestError.ERROR_DATA_URI_TOO_LONG, WebRequestError.ERROR_CATEGORY_URI))
        assertEquals(ErrorPages.Kind.NoFile, kind(WebRequestError.ERROR_FILE_NOT_FOUND, WebRequestError.ERROR_CATEGORY_URI))
        assertEquals(ErrorPages.Kind.NoFile, kind(WebRequestError.ERROR_FILE_ACCESS_DENIED, WebRequestError.ERROR_CATEGORY_URI))
        // These say nothing about the network, so they keep their words offline too.
        assertEquals(ErrorPages.Kind.NoFile, ErrorPages.kindOf(WebRequestError(WebRequestError.ERROR_FILE_NOT_FOUND, WebRequestError.ERROR_CATEGORY_URI), online = false))
        assertEquals(ErrorPages.Kind.BadAddress, ErrorPages.kindOf(WebRequestError(WebRequestError.ERROR_MALFORMED_URI, WebRequestError.ERROR_CATEGORY_URI), online = false))
        // A content crash reaches the Tab as its process ending, not as an error page.
        assertEquals(ErrorPages.Kind.Other, kind(WebRequestError.ERROR_CONTENT_CRASHED, WebRequestError.ERROR_CATEGORY_CONTENT))
        // Each kind has its own words.
        val titles = ErrorPages.Kind.entries.map { kind -> html(ErrorPages.page(context, "https://example.com/", kind, dark = false)).substringAfter("<h1>").substringBefore("</h1>") }
        assertEquals(titles.toString(), titles.size, titles.toSet().size)
    }

    @Test
    fun aSiteThatSendsADamagedPageIsToldSo() = app.jrny.browser.TestServer(mapOf("/" to "encoding:gzip:<title>not gzip</title>")).use { server ->
        val tab = app.jrny.browser.TestPages.onMain {
            Tab(context, app.jrny.browser.profile.WebProfile.of(app.jrny.browser.profile.ProfileId("test-error-encoding"))).also { it.load(server.url("/")) }
        }
        try {
            app.jrny.browser.TestPages.await("the error page", 30_000) { tab.loadError != null && !tab.isLoading }
            assertEquals(ErrorPages.Kind.BadContent, app.jrny.browser.TestPages.onMain { tab.loadError })
        } finally {
            app.jrny.browser.TestPages.onMain { tab.destroy() }
        }
    }

    @Test
    fun aSiteThatRedirectsInALoopOffersClearingItsCookies() {
        val page = html(ErrorPages.page(context, "https://loop.example/", ErrorPages.Kind.RedirectLoop, dark = false))
        assertTrue(page, "href=\"https://loop.example/\"" in page)
        assertTrue(page, "href=\"${ErrorPages.CLEAR_SITE_DATA}\"" in page)
        assertTrue(page, context.getString(app.jrny.browser.R.string.clear_site_data) in page)
    }

    @Test
    fun tryAgainAsksForTheFailedPageAgain() {
        val failed = "https://example.com/a?b=1&c=<2>"
        val page = html(ErrorPages.page(context, failed, ErrorPages.Kind.Offline, dark = false))
        assertTrue(page, "<h1>" + context.getString(app.jrny.browser.R.string.error_offline_title) in page)
        // Its own address, written so the page can't be broken by it.
        assertTrue(page, """href="https://example.com/a?b=1&amp;c=&lt;2&gt;"""" in page)
        assertTrue(page, context.getString(app.jrny.browser.R.string.error_try_again) in page)
        // It names the site, not the whole address.
        assertTrue(page, "<title>example.com</title>" in page)
    }

    @Test
    fun aDangerousSiteOffersGoingBackAndDetailsButNoLinkToTheSite() {
        val failed = "https://dangerous.example/"
        val page = html(ErrorPages.page(context, failed, ErrorPages.Kind.Dangerous, dark = false))
        assertTrue(page, context.getString(app.jrny.browser.R.string.error_go_back) in page)
        assertFalse(page, context.getString(app.jrny.browser.R.string.error_try_again) in page)
        assertFalse("no link to the site", "href=\"$failed\"" in page)
        // The Tab takes the button, so it works in a Tab with no page before (IncomingLinkTest).
        assertTrue(page, "href=\"${ErrorPages.GO_BACK}\"" in page)
        // The way past is two steps in the app, never a link on the page (TabTest#aDangerousSiteIsLetThroughForOneVisitOnly).
        assertTrue(page, "href=\"${ErrorPages.DANGER_DETAILS}\"" in page)
    }

    @Test
    fun aSiteWithoutASecureConnectionOffersGoingBackAndContinuingOverHttp() {
        val page = html(ErrorPages.page(context, "http://plain.example/", ErrorPages.Kind.HttpOnly, dark = false))
        assertTrue(page, "href=\"${ErrorPages.GO_BACK}\"" in page)
        assertTrue(page, "href=\"${ErrorPages.OPEN_INSECURE}\"" in page)
        assertTrue(page, context.getString(app.jrny.browser.R.string.error_open_insecure) in page)
        assertFalse("no plain link to the site", "href=\"http://plain.example/\"" in page)
    }

    @Test
    fun onlyOkapisOwnErrorPagesCountAsOne() {
        assertTrue(ErrorPages.isErrorPage(ErrorPages.page(context, "https://example.com/", ErrorPages.Kind.Other, dark = true)))
        // A data: page written the way they look can't pass for one.
        val lookalike = "data:text/html;charset=utf-8;base64," + Base64.encodeToString("<p>hi</p>".toByteArray(), Base64.NO_WRAP)
        assertFalse(ErrorPages.isErrorPage(lookalike))
        assertFalse(ErrorPages.isErrorPage("data:text/html;charset=utf-8;okapi-error=guess;base64,PHA+"))
        assertFalse(ErrorPages.isErrorPage(null))
    }

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    /** The CSS color the page's style gives [property] in the rule for [selector]. */
    private fun cssColor(page: String, selector: String, property: String): Color {
        val rule = Regex("(?m)^" + Regex.escape(selector) + "\\{([^}]*)\\}").find(page)?.groupValues?.get(1) ?: error("no $selector in $page")
        val hex = Regex("(?:^|;)" + property + ":#([0-9a-f]{6})").find(rule)?.groupValues?.get(1) ?: error("no $property in $rule")
        return Color(0xFF000000 or hex.toLong(16))
    }

    @Test
    fun theButtonAndLinkTakeTheProfilesAccentAndEveryColorReadsOnTheAppsBackground() {
        for (dark in listOf(false, true)) {
            val app = appColors(context, dark)
            for (color in ProfileColor.entries.map { it as ProfileColor? } + null) {
                val page = html(ErrorPages.page(context, "http://plain.example/", ErrorPages.Kind.HttpOnly, dark, color))
                val background = cssColor(page, "html,body", "background")
                val button = cssColor(page, ".button", "background")
                val link = cssColor(page, ".other", "color")
                val accent = color?.let { accentOn(Color(it.argb), dark, app.accentSurfaces()) } ?: app.primary
                // The app's own background, and the accent the browser gives this Profile.
                assertEquals("$color dark=$dark", app.surface.toArgb(), background.toArgb())
                assertEquals("$color dark=$dark", accent.toArgb(), button.toArgb())
                assertEquals("$color dark=$dark", accent.toArgb(), link.toArgb())
                // The button's words are the background's color, on the accent.
                assertEquals(background.toArgb(), cssColor(page, ".button", "color").toArgb())
                for ((what, ink) in listOf("text" to cssColor(page, "html,body", "color"), "words" to cssColor(page, "p", "color"), "accent" to accent)) {
                    val ratio = contrast(ink, background)
                    assertTrue("$what of $color dark=$dark: $ratio", ratio >= 4.5f)
                }
            }
        }
    }

    /**
     * A dangerous site's page is in the app's error colors with a warning sign, as Chrome's and
     * Firefox's are red, so it doesn't pass for a page that only failed to load. Every color on it
     * reads.
     */
    @Test
    fun aDangerousSitesPageIsInWarningColorsThatRead() {
        for (dark in listOf(false, true)) {
            val app = appColors(context, dark)
            val page = html(ErrorPages.page(context, "https://dangerous.example/", ErrorPages.Kind.Dangerous, dark, ProfileColor.entries.first()))
            val background = cssColor(page, "html,body", "background")
            assertEquals("dark=$dark", app.errorContainer.toArgb(), background.toArgb())
            assertTrue(page, "<svg class=\"warning\"" in page && "aria-hidden=\"true\"" in page)
            val button = cssColor(page, ".button", "background")
            for ((what, ink, on) in listOf(
                Triple("text", cssColor(page, "html,body", "color"), background),
                Triple("words", cssColor(page, "p", "color"), background),
                Triple("link", cssColor(page, ".other", "color"), background),
                Triple("button", cssColor(page, ".button", "color"), button),
            )) {
                val ratio = contrast(ink, on)
                assertTrue("$what dark=$dark: $ratio", ratio >= 4.5f)
            }
            // A page that only failed to load keeps the app's own colors.
            val plain = html(ErrorPages.page(context, "https://gone.example/", ErrorPages.Kind.Refused, dark))
            assertEquals(app.surface.toArgb(), cssColor(plain, "html,body", "background").toArgb())
            assertFalse(plain, "<svg" in plain)
        }
    }

    @Test
    fun anErrorPageTakesTheAppsNewThemeWithoutAskingTheSiteAgain() {
        val server = app.jrny.browser.TestServer(mapOf("/" to "<title>gone</title>"))
        val address = server.url("/")
        server.close()
        val shown = mutableListOf<String>()
        val tab = app.jrny.browser.TestPages.onMain {
            Tab(context, app.jrny.browser.profile.WebProfile.of(app.jrny.browser.profile.ProfileId("test-error-theme")), dark = app.jrny.browser.engine.Darkness(theme = true)).also { tab ->
                val pages = tab.session.navigationDelegate!!
                // A proxy passes every call on, and keeps each error page the Tab shows.
                tab.session.navigationDelegate = java.lang.reflect.Proxy.newProxyInstance(
                    org.mozilla.geckoview.GeckoSession.NavigationDelegate::class.java.classLoader,
                    arrayOf(org.mozilla.geckoview.GeckoSession.NavigationDelegate::class.java),
                ) { _, method, args ->
                    // The engine's error page is what the Tab answers a failed load; a page the Tab loads itself asks to load.
                    if (method.name == "onLoadRequest") (args!![1] as org.mozilla.geckoview.GeckoSession.NavigationDelegate.LoadRequest).uri.takeIf(ErrorPages::isErrorPage)?.let { shown += it }
                    val result = method.invoke(pages, *(args ?: emptyArray()))
                    if (method.name == "onLoadError") (result as org.mozilla.geckoview.GeckoResult<*>?)?.poll(0)?.let { shown += it as String }
                    result
                } as org.mozilla.geckoview.GeckoSession.NavigationDelegate
                tab.load(address)
            }
        }
        try {
            app.jrny.browser.TestPages.await("the error page", 30_000) { shown.isNotEmpty() }
            fun background() = cssColor(html(shown.last()), "html,body", "background").toArgb()
            assertEquals(appColors(context, true).surface.toArgb(), app.jrny.browser.TestPages.onMain { background() })
            val errors = app.jrny.browser.TestPages.onMain { shown.size }

            app.jrny.browser.TestPages.onMain { tab.dark = app.jrny.browser.engine.Darkness(theme = false) }
            app.jrny.browser.TestPages.await("the page in the light theme", 15_000) { shown.size > errors && background() == appColors(context, false).surface.toArgb() }
            // It still stands for the failed page, which Reload asks for again.
            assertEquals(address, app.jrny.browser.TestPages.onMain { tab.url })
            assertEquals(ErrorPages.Kind.Refused, app.jrny.browser.TestPages.onMain { tab.loadError })
        } finally {
            app.jrny.browser.TestPages.onMain { tab.destroy() }
        }
    }

    /** Back from an error page shows the page before with its title, though the engine brings it from its cache without telling it again. */
    @Test
    fun backFromAnErrorPageShowsThePageBeforeWithItsTitle() = app.jrny.browser.TestServer(mapOf("/before" to "<title>before</title>")).use { server ->
        val gone = app.jrny.browser.TestServer(mapOf("/" to "<title>gone</title>"))
        val failed = gone.url("/")
        gone.close()
        val tab = app.jrny.browser.TestPages.onMain {
            Tab(context, app.jrny.browser.profile.WebProfile.of(app.jrny.browser.profile.ProfileId("test-error-back"))).also { it.load(server.url("/before")) }
        }
        try {
            app.jrny.browser.TestPages.await("the page before", 30_000) { !tab.isLoading && tab.title == "before" }
            app.jrny.browser.TestPages.onMain { tab.load(failed) }
            app.jrny.browser.TestPages.await("the error page", 30_000) { tab.loadError != null && !tab.isLoading }
            assertEquals("", app.jrny.browser.TestPages.onMain { tab.title })
            app.jrny.browser.TestPages.onMain { tab.goBack() }
            app.jrny.browser.TestPages.await("back at the page before", 30_000) { tab.url == server.url("/before") && !tab.isLoading }
            app.jrny.browser.TestPages.await("its title", 10_000) { tab.title == "before" }
        } finally {
            app.jrny.browser.TestPages.onMain { tab.destroy() }
        }
    }

    /**
     * Back from a dangerous site's page shows the page before with its title and ends the
     * failure: the page is a page again, and a new app theme loads no error page over it. The
     * engine brings the page before from a cache. GeckoView 162 reported a load start for it in
     * every run so far, so this also passed without the Tab's own check for an address that isn't
     * the failed one.
     */
    /**
     * The engine names a kept page with no load start before it, as it may for a page from the
     * back-forward cache: the failure ends there and then, while the failed address itself keeps it.
     */
    @Test
    fun anotherAddressWithoutALoadEndsTheFailureAndTheFailedOneKeepsIt() = app.jrny.browser.TestServer(
        mapOf("/before" to "<title>before</title>"),
    ).use { server ->
        val before = server.url("/before")
        val refused = "http://127.0.0.1:9/refused"
        val tab = app.jrny.browser.TestPages.onMain {
            Tab(context, app.jrny.browser.profile.WebProfile.of(app.jrny.browser.profile.ProfileId("test-error-location"))).also { it.load(before) }
        }
        try {
            app.jrny.browser.TestPages.await("the page before", 30_000) { !tab.isLoading && tab.title == "before" }
            app.jrny.browser.TestPages.onMain { tab.load(refused) }
            app.jrny.browser.TestPages.await("the error page", 30_000) { tab.loadError != null && !tab.isLoading }
            val pages = app.jrny.browser.TestPages.onMain { tab.session.navigationDelegate!! }
            app.jrny.browser.TestPages.onMain { pages.onLocationChange(tab.session, refused, mutableListOf(), false) }
            assertTrue(app.jrny.browser.TestPages.onMain { tab.loadError != null })
            app.jrny.browser.TestPages.onMain { pages.onLocationChange(tab.session, before, mutableListOf(), false) }
            assertEquals(null, app.jrny.browser.TestPages.onMain { tab.loadError })
            assertEquals(before, app.jrny.browser.TestPages.onMain { tab.url })
        } finally {
            app.jrny.browser.TestPages.onMain { tab.destroy() }
        }
    }

    @Test
    fun backFromADangerousSiteToAKeptPageEndsTheFailure() = app.jrny.browser.TestServer(
        mapOf("/before" to "<title>before</title>"),
    ).use { server ->
        val before = server.url("/before")
        val shown = java.util.Collections.synchronizedList(mutableListOf<String>())
        // The order in which the engine reports addresses and load starts.
        val starts = java.util.Collections.synchronizedList(mutableListOf<String>())
        var page: ShownPage? = null
        val tab = app.jrny.browser.TestPages.onMain {
            Tab(context, app.jrny.browser.profile.WebProfile.of(app.jrny.browser.profile.ProfileId("test-error-back-kept"))).also { tab ->
                val pages = tab.session.navigationDelegate!!
                page = pages as ShownPage
                // Every error page the Tab shows, as an answer to a failed load or as a load of its own.
                tab.session.navigationDelegate = java.lang.reflect.Proxy.newProxyInstance(
                    org.mozilla.geckoview.GeckoSession.NavigationDelegate::class.java.classLoader,
                    arrayOf(org.mozilla.geckoview.GeckoSession.NavigationDelegate::class.java),
                ) { _, method, args ->
                    if (method.name == "onLoadRequest") (args!![1] as org.mozilla.geckoview.GeckoSession.NavigationDelegate.LoadRequest).uri.takeIf(ErrorPages::isErrorPage)?.let { shown += it }
                    if (method.name == "onLocationChange") starts += "location ${args!![1]}"
                    method.invoke(pages, *(args ?: emptyArray()))
                } as org.mozilla.geckoview.GeckoSession.NavigationDelegate
                val progress = tab.session.progressDelegate!!
                tab.session.progressDelegate = java.lang.reflect.Proxy.newProxyInstance(
                    org.mozilla.geckoview.GeckoSession.ProgressDelegate::class.java.classLoader,
                    arrayOf(org.mozilla.geckoview.GeckoSession.ProgressDelegate::class.java),
                ) { _, method, args ->
                    if (method.name == "onPageStart") starts += "start ${args!![1]}"
                    method.invoke(progress, *(args ?: emptyArray()))
                } as org.mozilla.geckoview.GeckoSession.ProgressDelegate
                tab.load(before)
            }
        }
        try {
            app.jrny.browser.TestPages.await("the page before", 30_000) { !tab.isLoading && tab.title == "before" }
            app.jrny.browser.TestPages.onMain { tab.load("https://itisatrap.org/firefox/its-a-trap.html") }
            app.jrny.browser.TestPages.await("the dangerous site page", 30_000) { tab.loadError == ErrorPages.Kind.Dangerous && !tab.isLoading }
            app.jrny.browser.TestPages.await("a page to go back to", 10_000) { tab.canGoBack }
            val startsBeforeBack = starts.size
            app.jrny.browser.TestPages.onMain { tab.goBack() }
            try {
                app.jrny.browser.TestPages.await("back at the page before", 30_000) { tab.url == before && !tab.isLoading && tab.title == "before" }
                // The page is the shown page again, which Copy link to highlight, Reader view and Save page need.
                assertEquals("after Back: ${starts.drop(startsBeforeBack)}", before, app.jrny.browser.TestPages.onMain { page!!.shownAddress() })
            } catch (e: AssertionError) {
                throw AssertionError(e.message + ", but the Tab has " + app.jrny.browser.TestPages.onMain { "url=${tab.url} title=${tab.title} loading=${tab.isLoading} back=${tab.canGoBack} error=${tab.loadError}" })
            }
            assertEquals(null, app.jrny.browser.TestPages.onMain { tab.loadError })
            assertEquals(null, app.jrny.browser.TestPages.onMain { tab.dangerAsk })
            val errors = shown.size
            app.jrny.browser.TestPages.onMain { tab.dark = app.jrny.browser.engine.Darkness(theme = !tab.dark.theme) }
            Thread.sleep(1_500)
            assertEquals(errors, shown.size)
            assertEquals(before, app.jrny.browser.TestPages.onMain { tab.url })
            assertEquals("before", app.jrny.browser.TestPages.onMain { tab.title })
        } finally {
            app.jrny.browser.TestPages.onMain { tab.destroy() }
        }
    }

    /**
     * Each button and link on an error page is at least 48dp tall, as Android asks of a touch
     * target, at normal and at double text size, with at least 16dp between them. The page is
     * served as a site's, so the test can measure it in a Tab.
     */
    @Test
    fun errorPageButtonsAreTouchTargetsWithRoomBetween() {
        val certificate = html(ErrorPages.page(context, "https://bad.example/", ErrorPages.Kind.Insecure, dark = false, certificateDetails = true))
        app.jrny.browser.TestServer(mapOf("/error" to certificate)).use { server ->
            val tab = app.jrny.browser.TestPages.onMain {
                Tab(context, app.jrny.browser.profile.WebProfile.of(app.jrny.browser.profile.ProfileId("test-error-targets"))).also { it.load(server.url("/error")) }
            }
            val measure = "(function(){var a=document.querySelector('.button').getBoundingClientRect(),b=document.querySelector('.other').getBoundingClientRect();" +
                "var apart=Math.max(b.left-a.right,a.left-b.right,b.top-a.bottom);return Math.floor(a.height)+','+Math.floor(b.height)+','+Math.floor(apart)})()"
            try {
                app.jrny.browser.TestPages.await("the page", 30_000) { !tab.isLoading && tab.url == server.url("/error") }
                for (zoom in listOf(100, 200)) {
                    app.jrny.browser.TestPages.onMain { app.jrny.browser.engine.Engine.applyPageSettings(context, app.jrny.browser.engine.PageSettings(textZoom = zoom, safeBrowsing = true, dark = false)) }
                    Thread.sleep(500)
                    // Okapi's part of the page answers a moment after the page has loaded.
                    val measured = generateSequence { app.jrny.browser.TestPages.runInPage(tab, measure) ?: "".also { Thread.sleep(250) } }.take(100).first { it.isNotEmpty() }
                    val (button, other, apart) = measured.trim('"').split(',').map(String::toInt)
                    assertTrue("button $button at $zoom%", button >= 48)
                    assertTrue("other $other at $zoom%", other >= 48)
                    assertTrue("apart $apart at $zoom%", apart >= 16)
                }
            } finally {
                app.jrny.browser.TestPages.onMain {
                    app.jrny.browser.engine.Engine.applyPageSettings(context, app.jrny.browser.engine.PageSettings(textZoom = 100, safeBrowsing = true, dark = false))
                    tab.destroy()
                }
            }
        }
    }
}
